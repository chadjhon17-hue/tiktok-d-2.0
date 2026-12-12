import os
import sqlite3
import secrets
from datetime import datetime, timezone
from functools import wraps
from pathlib import Path

from flask import Flask, request, jsonify, send_from_directory, g
from werkzeug.security import generate_password_hash, check_password_hash
from werkzeug.utils import secure_filename

BASE_DIR = Path(__file__).resolve().parent
DATA_DIR = Path(os.environ.get("TIKTOKD_DATA_DIR", str(BASE_DIR)))
DATA_DIR.mkdir(parents=True, exist_ok=True)
DB_PATH = DATA_DIR / "tiktokd.db"
UPLOAD_DIR = DATA_DIR / "uploads"
UPLOAD_DIR.mkdir(parents=True, exist_ok=True)

app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = 150 * 1024 * 1024  # 150 MB per upload
app.config["UPLOAD_FOLDER"] = str(UPLOAD_DIR)

def db():
    if "db" not in g:
        g.db = sqlite3.connect(DB_PATH)
        g.db.row_factory = sqlite3.Row
        g.db.execute("PRAGMA foreign_keys = ON")
    return g.db

@app.teardown_appcontext
def close_db(_error=None):
    conn = g.pop("db", None)
    if conn is not None:
        conn.close()

def init_db():
    conn = sqlite3.connect(DB_PATH)
    conn.executescript("""
    PRAGMA foreign_keys = ON;
    CREATE TABLE IF NOT EXISTS users (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      username TEXT NOT NULL UNIQUE,
      email TEXT NOT NULL UNIQUE,
      password_hash TEXT NOT NULL,
      bio TEXT NOT NULL DEFAULT '',
      created_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS sessions (
      token TEXT PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      created_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS videos (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      caption TEXT NOT NULL DEFAULT '',
      filename TEXT NOT NULL,
      created_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS likes (
      user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      video_id INTEGER NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
      created_at TEXT NOT NULL,
      PRIMARY KEY(user_id, video_id)
    );
    CREATE TABLE IF NOT EXISTS comments (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      video_id INTEGER NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
      body TEXT NOT NULL,
      created_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS follows (
      follower_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      followed_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      created_at TEXT NOT NULL,
      PRIMARY KEY(follower_id, followed_id),
      CHECK(follower_id != followed_id)
    );
    CREATE TABLE IF NOT EXISTS messages (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      sender_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      recipient_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      body TEXT NOT NULL,
      created_at TEXT NOT NULL,
      CHECK(sender_id != recipient_id)
    );
    CREATE INDEX IF NOT EXISTS idx_messages_pair
      ON messages(sender_id, recipient_id, id);
    """)
    conn.commit()
    conn.close()

# Gunicorn imports this module instead of running it as __main__.
# Initialize the SQLite schema during import so API routes can use it.
init_db()

def now():
    return datetime.now(timezone.utc).isoformat()

def error(message, status=400):
    return jsonify({"success": False, "error": message}), status

def current_user():
    auth = request.headers.get("Authorization", "")
    token = auth[7:].strip() if auth.lower().startswith("bearer ") else request.headers.get("X-Auth-Token")
    if not token:
        return None
    row = db().execute(
        "SELECT users.* FROM sessions JOIN users ON users.id=sessions.user_id WHERE sessions.token=?",
        (token,)
    ).fetchone()
    return row

def login_required(fn):
    @wraps(fn)
    def wrapped(*args, **kwargs):
        user = current_user()
        if user is None:
            return error("Sign in required. Send Authorization: Bearer <token>.", 401)
        g.user = user
        return fn(*args, **kwargs)
    return wrapped

def user_json(row):
    return {"id": row["id"], "username": row["username"], "email": row["email"],
            "bio": row["bio"], "created_at": row["created_at"]}

def video_json(row, viewer_id=None):
    likes = db().execute("SELECT COUNT(*) n FROM likes WHERE video_id=?", (row["id"],)).fetchone()["n"]
    comments = db().execute("SELECT COUNT(*) n FROM comments WHERE video_id=?", (row["id"],)).fetchone()["n"]
    liked = False
    if viewer_id:
        liked = db().execute("SELECT 1 FROM likes WHERE video_id=? AND user_id=?",
                             (row["id"], viewer_id)).fetchone() is not None
    return {"id": row["id"], "user_id": row["user_id"], "username": row["username"],
            "caption": row["caption"], "video_url": f"/uploads/{row['filename']}",
            "likes": likes, "comments": comments, "liked": liked, "created_at": row["created_at"]}

@app.get("/")
def index():
    return jsonify({"app": "tiktokD", "backend": "online", "firebase": False,
                    "endpoints": ["/health", "/register", "/login", "/feed", "/videos",
                                  "/likes/<video_id>", "/comments/<video_id>", "/profile/<username>"]})

@app.get("/health")
def health():
    return jsonify({"success": True, "status": "ok", "firebase": False})

@app.post("/register")
def register():
    data = request.get_json(silent=True) or request.form
    username = str(data.get("username", "")).strip()
    email = str(data.get("email", "")).strip().lower()
    password = str(data.get("password", ""))
    if len(username) < 3 or len(username) > 24:
        return error("Username must be 3–24 characters.")
    if "@" not in email or len(email) > 254:
        return error("Enter a valid email address.")
    if len(password) < 8:
        return error("Password must be at least 8 characters.")
    try:
        cur = db().execute(
            "INSERT INTO users(username,email,password_hash,created_at) VALUES(?,?,?,?)",
            (username, email, generate_password_hash(password), now())
        )
        db().commit()
        token = secrets.token_urlsafe(32)
        db().execute("INSERT INTO sessions(token,user_id,created_at) VALUES(?,?,?)",
                     (token, cur.lastrowid, now()))
        db().commit()
        user = db().execute("SELECT * FROM users WHERE id=?", (cur.lastrowid,)).fetchone()
        return jsonify({"success": True, "token": token, "user": user_json(user)}), 201
    except sqlite3.IntegrityError:
        return error("Username or email is already registered.", 409)

@app.post("/login")
def login():
    data = request.get_json(silent=True) or request.form
    identity = str(data.get("username") or data.get("email") or "").strip().lower()
    password = str(data.get("password", ""))
    user = db().execute("SELECT * FROM users WHERE lower(username)=? OR email=?",
                        (identity, identity)).fetchone()
    if user is None or not check_password_hash(user["password_hash"], password):
        return error("Incorrect username/email or password.", 401)
    token = secrets.token_urlsafe(32)
    db().execute("INSERT INTO sessions(token,user_id,created_at) VALUES(?,?,?)",
                 (token, user["id"], now()))
    db().commit()
    return jsonify({"success": True, "token": token, "user": user_json(user)})

@app.post("/logout")
@login_required
def logout():
    token = request.headers.get("Authorization", "")
    token = token[7:].strip() if token.lower().startswith("bearer ") else request.headers.get("X-Auth-Token")
    db().execute("DELETE FROM sessions WHERE token=?", (token,))
    db().commit()
    return jsonify({"success": True})

@app.get("/feed")
def feed():
    viewer = current_user()
    if request.args.get("following") == "1":
        if viewer is None:
            return error("Sign in required to view your Following feed.", 401)
        rows = db().execute("""
          SELECT videos.*, users.username FROM videos
          JOIN users ON users.id=videos.user_id
          WHERE videos.user_id IN (
            SELECT followed_id FROM follows WHERE follower_id=?
          )
          ORDER BY videos.id DESC LIMIT 100
        """, (viewer["id"],)).fetchall()
    else:
        rows = db().execute("""
          SELECT videos.*, users.username FROM videos
          JOIN users ON users.id=videos.user_id
          ORDER BY videos.id DESC LIMIT 100
        """).fetchall()
    return jsonify({"success": True, "videos": [video_json(r, viewer["id"] if viewer else None) for r in rows]})

@app.post("/videos")
@login_required
def upload_video():
    file = request.files.get("video") or request.files.get("file")
    if file is None or not file.filename:
        return error("Attach a video using multipart field 'video'.")
    ext = Path(secure_filename(file.filename)).suffix.lower()
    if ext not in {".mp4", ".mov", ".webm", ".m4v"}:
        return error("Supported video formats: MP4, MOV, WEBM, M4V.")
    filename = f"{secrets.token_hex(16)}{ext}"
    file.save(UPLOAD_DIR / filename)
    caption = str(request.form.get("caption", "")).strip()[:500]
    cur = db().execute("INSERT INTO videos(user_id,caption,filename,created_at) VALUES(?,?,?,?)",
                       (g.user["id"], caption, filename, now()))
    db().commit()
    row = db().execute("""SELECT videos.*, users.username FROM videos
                          JOIN users ON users.id=videos.user_id WHERE videos.id=?""",
                       (cur.lastrowid,)).fetchone()
    return jsonify({"success": True, "video": video_json(row, g.user["id"])}), 201

@app.get("/uploads/<path:filename>")
def uploaded_file(filename):
    return send_from_directory(UPLOAD_DIR, filename)

@app.post("/likes/<int:video_id>")
@login_required
def toggle_like(video_id):
    exists = db().execute("SELECT 1 FROM videos WHERE id=?", (video_id,)).fetchone()
    if not exists:
        return error("Video not found.", 404)
    like = db().execute("SELECT 1 FROM likes WHERE user_id=? AND video_id=?",
                        (g.user["id"], video_id)).fetchone()
    if like:
        db().execute("DELETE FROM likes WHERE user_id=? AND video_id=?", (g.user["id"], video_id))
        liked = False
    else:
        db().execute("INSERT INTO likes(user_id,video_id,created_at) VALUES(?,?,?)",
                     (g.user["id"], video_id, now()))
        liked = True
    db().commit()
    count = db().execute("SELECT COUNT(*) n FROM likes WHERE video_id=?", (video_id,)).fetchone()["n"]
    return jsonify({"success": True, "liked": liked, "likes": count})

@app.route("/comments/<int:video_id>", methods=["GET", "POST"])
def comments(video_id):
    if request.method == "POST":
        user = current_user()
        if user is None:
            return error("Sign in required.", 401)
        data = request.get_json(silent=True) or request.form
        body = str(data.get("comment") or data.get("body") or "").strip()
        if not body or len(body) > 1000:
            return error("Comment must be 1–1000 characters.")
        if not db().execute("SELECT 1 FROM videos WHERE id=?", (video_id,)).fetchone():
            return error("Video not found.", 404)
        db().execute("INSERT INTO comments(user_id,video_id,body,created_at) VALUES(?,?,?,?)",
                     (user["id"], video_id, body, now()))
        db().commit()
    rows = db().execute("""SELECT comments.*, users.username FROM comments
                           JOIN users ON users.id=comments.user_id
                           WHERE video_id=? ORDER BY comments.id DESC LIMIT 200""",
                        (video_id,)).fetchall()
    return jsonify({"success": True, "comments": [
        {"id": r["id"], "user_id": r["user_id"], "username": r["username"],
         "comment": r["body"], "created_at": r["created_at"]} for r in rows]})

@app.get("/messages/conversations")
@login_required
def message_conversations():
    rows = db().execute("""
      SELECT u.id AS user_id, u.username,
        m.body AS last_message, m.created_at,
        m.sender_id,
        (SELECT COUNT(*) FROM messages unread
         WHERE unread.sender_id=u.id AND unread.recipient_id=? ) AS unread_count
      FROM users u
      JOIN messages m ON m.id = (
        SELECT MAX(m2.id) FROM messages m2
        WHERE (m2.sender_id=? AND m2.recipient_id=u.id)
           OR (m2.sender_id=u.id AND m2.recipient_id=?)
      )
      WHERE u.id != ?
      ORDER BY m.id DESC
    """, (g.user["id"], g.user["id"], g.user["id"], g.user["id"])).fetchall()
    return jsonify({"success": True, "conversations": [
      {"user_id": r["user_id"], "username": r["username"],
       "last_message": r["last_message"], "created_at": r["created_at"],
       "sent_by_me": r["sender_id"] == g.user["id"],
       "unread_count": r["unread_count"]} for r in rows
    ]})

@app.route("/messages/<username>", methods=["GET", "POST"])
@login_required
def message_thread(username):
    other = db().execute("SELECT id, username FROM users WHERE lower(username)=lower(?)",
                         (username,)).fetchone()
    if other is None:
        return error("That user was not found.", 404)
    if other["id"] == g.user["id"]:
        return error("You cannot message your own account.")
    if request.method == "POST":
        data = request.get_json(silent=True) or request.form
        body = str(data.get("message") or data.get("body") or "").strip()
        if not body or len(body) > 2000:
            return error("Message must be 1–2000 characters.")
        cur = db().execute(
          "INSERT INTO messages(sender_id,recipient_id,body,created_at) VALUES(?,?,?,?)",
          (g.user["id"], other["id"], body, now()))
        db().commit()
        row = db().execute("SELECT * FROM messages WHERE id=?", (cur.lastrowid,)).fetchone()
        return jsonify({"success": True, "message": {
          "id": row["id"], "sender_id": row["sender_id"],
          "recipient_id": row["recipient_id"], "body": row["body"],
          "created_at": row["created_at"], "sent_by_me": True
        }}), 201
    rows = db().execute("""
      SELECT * FROM messages
      WHERE (sender_id=? AND recipient_id=?) OR (sender_id=? AND recipient_id=?)
      ORDER BY id ASC LIMIT 500
    """, (g.user["id"], other["id"], other["id"], g.user["id"])).fetchall()
    return jsonify({"success": True, "user": {"id": other["id"], "username": other["username"]},
      "messages": [{"id": r["id"], "sender_id": r["sender_id"],
        "recipient_id": r["recipient_id"], "body": r["body"],
        "created_at": r["created_at"], "sent_by_me": r["sender_id"] == g.user["id"]}
        for r in rows]})

@app.get("/profile/<username>")
def profile(username):
    user = db().execute("SELECT * FROM users WHERE lower(username)=lower(?)", (username,)).fetchone()
    if user is None:
        return error("User not found.", 404)
    counts = db().execute("""
      SELECT (SELECT COUNT(*) FROM videos WHERE user_id=?) videos,
             (SELECT COUNT(*) FROM follows WHERE followed_id=?) followers,
             (SELECT COUNT(*) FROM follows WHERE follower_id=?) following
    """, (user["id"], user["id"], user["id"])).fetchone()
    rows = db().execute("""SELECT videos.*, users.username FROM videos
                           JOIN users ON users.id=videos.user_id
                           WHERE user_id=? ORDER BY videos.id DESC""", (user["id"],)).fetchall()
    return jsonify({"success": True, "user": user_json(user), "stats": dict(counts),
                    "videos": [video_json(r) for r in rows]})

@app.post("/follow/<int:user_id>")
@login_required
def toggle_follow(user_id):
    if user_id == g.user["id"]:
        return error("You cannot follow yourself.")
    if not db().execute("SELECT 1 FROM users WHERE id=?", (user_id,)).fetchone():
        return error("User not found.", 404)
    exists = db().execute("SELECT 1 FROM follows WHERE follower_id=? AND followed_id=?",
                          (g.user["id"], user_id)).fetchone()
    if exists:
        db().execute("DELETE FROM follows WHERE follower_id=? AND followed_id=?",
                     (g.user["id"], user_id))
        following = False
    else:
        db().execute("INSERT INTO follows(follower_id,followed_id,created_at) VALUES(?,?,?)",
                     (g.user["id"], user_id, now()))
        following = True
    db().commit()
    return jsonify({"success": True, "following": following})

@app.get("/me")
@login_required
def me():
    return jsonify({"success": True, "user": user_json(g.user)})

@app.errorhandler(413)
def too_large(_):
    return error("Video exceeds the 150 MB upload limit.", 413)

if __name__ == "__main__":
    init_db()
    # Set HOST=0.0.0.0 and PORT as needed on your hosting provider.
    app.run(host=os.environ.get("HOST", "0.0.0.0"),
            port=int(os.environ.get("PORT", "8080")), debug=False)
