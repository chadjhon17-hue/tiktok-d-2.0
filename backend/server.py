import hashlib
import json
import logging
import os
import secrets
from datetime import datetime, timezone
from functools import wraps
from pathlib import Path
from urllib.parse import quote

import boto3
import redis
from botocore.exceptions import BotoCoreError, ClientError
from flask import Flask, g, jsonify, request, send_from_directory, session as flask_session
from flask_socketio import SocketIO, emit, join_room
from flask_sqlalchemy import SQLAlchemy
from sqlalchemy import and_, case, event, func, or_, text
from sqlalchemy.exc import IntegrityError
from werkzeug.security import check_password_hash, generate_password_hash
from werkzeug.utils import secure_filename

logging.basicConfig(level=os.environ.get("LOG_LEVEL", "INFO"))
log = logging.getLogger("tiktokd")

BASE_DIR = Path(__file__).resolve().parent
DATA_DIR = Path(os.environ.get("TIKTOKD_DATA_DIR", str(BASE_DIR / "data")))
DATA_DIR.mkdir(parents=True, exist_ok=True)
UPLOAD_DIR = DATA_DIR / "uploads"
UPLOAD_DIR.mkdir(parents=True, exist_ok=True)

app = Flask(__name__)
app.config["SECRET_KEY"] = os.environ.get("SECRET_KEY") or secrets.token_hex(32)
app.config["MAX_CONTENT_LENGTH"] = int(os.environ.get("MAX_VIDEO_UPLOAD_BYTES", str(150 * 1024 * 1024)))

database_url = os.environ.get("DATABASE_URL", "").strip()
if database_url.startswith("postgres://"):
    database_url = "postgresql+psycopg://" + database_url[len("postgres://"):]
elif database_url.startswith("postgresql://"):
    database_url = "postgresql+psycopg://" + database_url[len("postgresql://"):]
if not database_url:
    database_url = "sqlite:///" + str(DATA_DIR / "tiktokd.db")

app.config["SQLALCHEMY_DATABASE_URI"] = database_url
app.config["SQLALCHEMY_TRACK_MODIFICATIONS"] = False
app.config["SQLALCHEMY_ENGINE_OPTIONS"] = {"pool_pre_ping": True}
if database_url.startswith("postgresql"):
    app.config["SQLALCHEMY_ENGINE_OPTIONS"].update({"pool_recycle": 300, "pool_size": 5, "max_overflow": 5})

db = SQLAlchemy(app)

# SQLite remains available for local development. Production should set DATABASE_URL
# to a managed PostgreSQL connection string.
if database_url.startswith("sqlite"):
    with app.app_context():
        @event.listens_for(db.engine, "connect")
        def enable_sqlite_foreign_keys(connection, _record):
            cursor = connection.cursor()
            cursor.execute("PRAGMA foreign_keys=ON")
            cursor.close()


def now():
    return datetime.now(timezone.utc).isoformat()


class User(db.Model):
    __tablename__ = "users"
    id = db.Column(db.Integer, primary_key=True)
    username = db.Column(db.String(24), nullable=False, unique=True, index=True)
    email = db.Column(db.String(254), nullable=False, unique=True, index=True)
    password_hash = db.Column(db.String(255), nullable=False)
    bio = db.Column(db.Text, nullable=False, default="")
    created_at = db.Column(db.String(40), nullable=False)


class UserSession(db.Model):
    __tablename__ = "sessions"
    token = db.Column(db.String(128), primary_key=True)
    user_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    created_at = db.Column(db.String(40), nullable=False)


class Video(db.Model):
    __tablename__ = "videos"
    id = db.Column(db.Integer, primary_key=True)
    user_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    caption = db.Column(db.String(500), nullable=False, default="")
    filename = db.Column(db.String(255), nullable=False)
    created_at = db.Column(db.String(40), nullable=False, index=True)


class Like(db.Model):
    __tablename__ = "likes"
    user_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    video_id = db.Column(db.Integer, db.ForeignKey("videos.id", ondelete="CASCADE"), primary_key=True)
    created_at = db.Column(db.String(40), nullable=False)


class Comment(db.Model):
    __tablename__ = "comments"
    id = db.Column(db.Integer, primary_key=True)
    user_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    video_id = db.Column(db.Integer, db.ForeignKey("videos.id", ondelete="CASCADE"), nullable=False, index=True)
    body = db.Column(db.String(1000), nullable=False)
    created_at = db.Column(db.String(40), nullable=False)


class Follow(db.Model):
    __tablename__ = "follows"
    follower_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    followed_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    created_at = db.Column(db.String(40), nullable=False)


class Message(db.Model):
    __tablename__ = "messages"
    id = db.Column(db.Integer, primary_key=True)
    sender_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    recipient_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    body = db.Column(db.String(2000), nullable=False)
    created_at = db.Column(db.String(40), nullable=False, index=True)


class MessageRead(db.Model):
    __tablename__ = "message_reads"
    message_id = db.Column(db.Integer, db.ForeignKey("messages.id", ondelete="CASCADE"), primary_key=True)
    reader_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    read_at = db.Column(db.String(40), nullable=False)


class LiveSession(db.Model):
    __tablename__ = "live_sessions"
    room_id = db.Column(db.String(64), primary_key=True)
    host_user_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    title = db.Column(db.String(100), nullable=False)
    created_at = db.Column(db.String(40), nullable=False, index=True)
    is_live = db.Column(db.Boolean, nullable=False, default=True, index=True)


class Notification(db.Model):
    __tablename__ = "notifications"
    id = db.Column(db.Integer, primary_key=True)
    user_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    actor_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    kind = db.Column(db.String(30), nullable=False)
    entity_id = db.Column(db.Integer)
    body = db.Column(db.String(300), nullable=False, default="")
    is_read = db.Column(db.Boolean, nullable=False, default=False)
    created_at = db.Column(db.String(40), nullable=False, index=True)


with app.app_context():
    db.create_all()

# Redis is optional for local development. When configured, it provides a shared
# cache and the Socket.IO message queue for multi-instance deployments.
REDIS_URL = os.environ.get("REDIS_URL", "").strip()
redis_client = None
if REDIS_URL:
    try:
        redis_client = redis.Redis.from_url(REDIS_URL, socket_connect_timeout=2, socket_timeout=2, decode_responses=True)
        redis_client.ping()
    except redis.RedisError:
        log.exception("Redis unavailable; continuing without cache/message queue.")
        redis_client = None

# Object storage is optional for development. Set all S3_* variables in production
# and point S3_PUBLIC_BASE_URL at the public bucket/CDN URL.
S3_BUCKET = os.environ.get("S3_BUCKET", "").strip()
S3_ACCESS_KEY_ID = os.environ.get("S3_ACCESS_KEY_ID", "").strip()
S3_SECRET_ACCESS_KEY = os.environ.get("S3_SECRET_ACCESS_KEY", "").strip()
S3_PUBLIC_BASE_URL = os.environ.get("S3_PUBLIC_BASE_URL", "").rstrip("/")
S3_ENDPOINT_URL = os.environ.get("S3_ENDPOINT_URL", "").strip() or None
S3_REGION = os.environ.get("S3_REGION", "auto").strip()
USE_OBJECT_STORAGE = bool(S3_BUCKET and S3_ACCESS_KEY_ID and S3_SECRET_ACCESS_KEY and S3_PUBLIC_BASE_URL)
s3_client = None
if USE_OBJECT_STORAGE:
    s3_client = boto3.client(
        "s3",
        endpoint_url=S3_ENDPOINT_URL,
        region_name=S3_REGION,
        aws_access_key_id=S3_ACCESS_KEY_ID,
        aws_secret_access_key=S3_SECRET_ACCESS_KEY,
    )

socket_origins_env = os.environ.get("SOCKET_ALLOWED_ORIGINS", "").strip()
socket_origins = [v.strip() for v in socket_origins_env.split(",") if v.strip()] if socket_origins_env else None
socketio = SocketIO(
    app,
    cors_allowed_origins=socket_origins,
    async_mode="threading",
    message_queue=REDIS_URL or None,
    logger=False,
    engineio_logger=False,
)


def cache_get(key):
    if redis_client is None:
        return None
    try:
        raw = redis_client.get(key)
        return json.loads(raw) if raw else None
    except (redis.RedisError, ValueError):
        log.exception("Redis cache read failed.")
        return None


def cache_set(key, value, ttl=15):
    if redis_client is None:
        return
    try:
        redis_client.setex(key, ttl, json.dumps(value, separators=(",", ":")))
    except redis.RedisError:
        log.exception("Redis cache write failed.")


def invalidate_feed_cache():
    if redis_client is not None:
        try:
            redis_client.delete("feed:public")
        except redis.RedisError:
            log.exception("Redis cache invalidation failed.")


def api_error(message, status=400):
    return jsonify({"success": False, "error": message}), status


def supplied_data():
    return request.get_json(silent=True) or request.form


def token_from_request():
    authorization = request.headers.get("Authorization", "")
    if authorization.lower().startswith("bearer "):
        return authorization[7:].strip()
    return request.headers.get("X-Auth-Token", "").strip()


def current_user():
    token = token_from_request()
    if not token:
        return None
    session_row = db.session.get(UserSession, token)
    if session_row is None:
        return None
    return db.session.get(User, session_row.user_id)


def login_required(fn):
    @wraps(fn)
    def wrapped(*args, **kwargs):
        user = current_user()
        if user is None:
            return api_error("Sign in required. Send Authorization: Bearer <token>.", 401)
        g.user = user
        return fn(*args, **kwargs)
    return wrapped


def user_json(user, include_email=False):
    result = {
        "id": user.id,
        "username": user.username,
        "bio": user.bio,
        "created_at": user.created_at,
    }
    if include_email:
        result["email"] = user.email
    return result


def video_url(video):
    if USE_OBJECT_STORAGE:
        return S3_PUBLIC_BASE_URL + "/" + quote(video.filename)
    return "/uploads/" + quote(video.filename)


def video_json(video, username=None, viewer_id=None):
    creator = username or db.session.get(User, video.user_id)
    if isinstance(creator, User):
        creator_name = creator.username
    else:
        creator_name = str(creator or "")
    likes = db.session.query(func.count(Like.user_id)).filter(Like.video_id == video.id).scalar() or 0
    comments = db.session.query(func.count(Comment.id)).filter(Comment.video_id == video.id).scalar() or 0
    liked = False
    if viewer_id:
        liked = db.session.query(Like.user_id).filter(
            Like.video_id == video.id, Like.user_id == viewer_id
        ).first() is not None
    return {
        "id": video.id,
        "user_id": video.user_id,
        "username": creator_name,
        "caption": video.caption,
        "video_url": video_url(video),
        "likes": likes,
        "comments": comments,
        "liked": liked,
        "created_at": video.created_at,
    }


def add_notification(recipient_id, actor_id, kind, entity_id=None, body=""):
    if recipient_id == actor_id:
        return
    db.session.add(Notification(
        user_id=recipient_id,
        actor_id=actor_id,
        kind=kind,
        entity_id=entity_id,
        body=body[:300],
        is_read=False,
        created_at=now(),
    ))


@app.get("/")
def index():
    return jsonify({
        "app": "tiktokD",
        "backend": "online",
        "firebase": False,
        "database": "postgresql" if database_url.startswith("postgresql") else "sqlite_development",
        "object_storage": USE_OBJECT_STORAGE,
        "redis": redis_client is not None,
        "realtime_messaging": True,
        "endpoints": [
            "/health", "/register", "/login", "/feed", "/discover", "/search",
            "/videos", "/likes/<video_id>", "/comments/<video_id>",
            "/profile/<username>", "/follow/<user_id>",
            "/messages/conversations", "/messages/<username>", "/notifications",
        ],
    })


@app.get("/health")
def health():
    try:
        db.session.execute(text("SELECT 1"))
        database_ok = True
    except Exception:
        db.session.rollback()
        database_ok = False
    return jsonify({
        "success": database_ok,
        "status": "ok" if database_ok else "degraded",
        "database": "ok" if database_ok else "unavailable",
        "redis": "ok" if redis_client is not None else "not_configured_or_unavailable",
        "object_storage": "s3_compatible" if USE_OBJECT_STORAGE else "local_fallback",
        "firebase": False,
    }), (200 if database_ok else 503)


@app.post("/register")
def register():
    data = supplied_data()
    username = str(data.get("username", "")).strip().lower()
    email = str(data.get("email", "")).strip().lower()
    password = str(data.get("password", ""))
    if len(username) < 3 or len(username) > 24:
        return api_error("Username must be 3–24 characters.")
    if not username.replace("_", "").replace(".", "").isalnum():
        return api_error("Username can use letters, numbers, underscores, and periods.")
    if "@" not in email or len(email) > 254:
        return api_error("Enter a valid email address.")
    if len(password) < 8:
        return api_error("Password must be at least 8 characters.")
    user = User(
        username=username,
        email=email,
        password_hash=generate_password_hash(password),
        bio="",
        created_at=now(),
    )
    try:
        db.session.add(user)
        db.session.flush()
        token = secrets.token_urlsafe(40)
        db.session.add(UserSession(token=token, user_id=user.id, created_at=now()))
        db.session.commit()
        return jsonify({"success": True, "token": token, "user": user_json(user, include_email=True)}), 201
    except IntegrityError:
        db.session.rollback()
        return api_error("Username or email is already registered.", 409)


@app.post("/login")
def login():
    data = supplied_data()
    identity = str(data.get("username") or data.get("email") or "").strip().lower()
    password = str(data.get("password", ""))
    user = User.query.filter(
        or_(func.lower(User.username) == identity, func.lower(User.email) == identity)
    ).first()
    if user is None or not check_password_hash(user.password_hash, password):
        return api_error("Incorrect username/email or password.", 401)
    token = secrets.token_urlsafe(40)
    db.session.add(UserSession(token=token, user_id=user.id, created_at=now()))
    db.session.commit()
    return jsonify({"success": True, "token": token, "user": user_json(user, include_email=True)})


@app.post("/logout")
@login_required
def logout():
    token = token_from_request()
    session_row = db.session.get(UserSession, token)
    if session_row is not None:
        db.session.delete(session_row)
        db.session.commit()
    return jsonify({"success": True})


@app.get("/feed")
def feed():
    viewer = current_user()
    following_only = request.args.get("following") == "1"
    if following_only and viewer is None:
        return api_error("Sign in required to view your Following feed.", 401)

    if viewer is None and not following_only:
        cached = cache_get("feed:public")
        if cached is not None:
            return jsonify(cached)

    query = Video.query.join(User, User.id == Video.user_id)
    if following_only:
        followed_ids = db.session.query(Follow.followed_id).filter(Follow.follower_id == viewer.id)
        query = query.filter(Video.user_id.in_(followed_ids))
    rows = query.order_by(Video.id.desc()).limit(100).all()
    videos = [video_json(video, viewer_id=viewer.id if viewer else None) for video in rows]
    result = {"success": True, "videos": videos}
    if viewer is None and not following_only:
        cache_set("feed:public", result, ttl=15)
    return jsonify(result)


@app.get("/discover")
def discover():
    like_totals = db.session.query(
        Like.video_id.label("video_id"),
        func.count(Like.user_id).label("like_total"),
    ).group_by(Like.video_id).subquery()
    rows = (
        db.session.query(Video, User.username)
        .join(User, User.id == Video.user_id)
        .outerjoin(like_totals, like_totals.c.video_id == Video.id)
        .order_by(func.coalesce(like_totals.c.like_total, 0).desc(), Video.id.desc())
        .limit(100)
        .all()
    )
    return jsonify({
        "success": True,
        "videos": [video_json(video, username=username, viewer_id=(current_user().id if current_user() else None))
                   for video, username in rows],
    })


@app.get("/search")
def search():
    query_text = str(request.args.get("q", "")).strip()[:80]
    if len(query_text) < 2:
        return jsonify({"success": True, "users": [], "videos": []})
    pattern = "%" + query_text.lower() + "%"
    users = User.query.filter(func.lower(User.username).like(pattern)).order_by(User.username.asc()).limit(30).all()
    videos = (
        db.session.query(Video, User.username)
        .join(User, User.id == Video.user_id)
        .filter(func.lower(Video.caption).like(pattern))
        .order_by(Video.id.desc())
        .limit(30)
        .all()
    )
    viewer = current_user()
    return jsonify({
        "success": True,
        "users": [user_json(user) for user in users],
        "videos": [video_json(video, username=username, viewer_id=viewer.id if viewer else None)
                   for video, username in videos],
    })


@app.post("/videos")
@login_required
def upload_video():
    file = request.files.get("video") or request.files.get("file")
    if file is None or not file.filename:
        return api_error("Attach a video using multipart field 'video'.")
    extension = Path(secure_filename(file.filename)).suffix.lower()
    if extension not in {".mp4", ".mov", ".webm", ".m4v"}:
        return api_error("Supported video formats: MP4, MOV, WEBM, M4V.")
    filename = secrets.token_hex(20) + extension
    caption = str(request.form.get("caption", "")).strip()[:500]

    try:
        if USE_OBJECT_STORAGE:
            s3_client.upload_fileobj(
                file.stream,
                S3_BUCKET,
                filename,
                ExtraArgs={"ContentType": file.mimetype or "video/mp4"},
            )
        else:
            file.save(UPLOAD_DIR / filename)

        video = Video(user_id=g.user.id, caption=caption, filename=filename, created_at=now())
        db.session.add(video)
        db.session.commit()
        invalidate_feed_cache()
        return jsonify({
            "success": True,
            "video": video_json(video, username=g.user.username, viewer_id=g.user.id),
        }), 201
    except (BotoCoreError, ClientError):
        db.session.rollback()
        log.exception("Video object storage upload failed.")
        return api_error("Video storage is temporarily unavailable.", 502)
    except Exception:
        db.session.rollback()
        log.exception("Video upload failed.")
        return api_error("Video upload failed. Please try again.", 500)


@app.get("/uploads/<path:filename>")
def uploaded_file(filename):
    if USE_OBJECT_STORAGE:
        return api_error("This video is served directly from object storage.", 404)
    return send_from_directory(UPLOAD_DIR, filename, as_attachment=False)


@app.post("/likes/<int:video_id>")
@login_required
def toggle_like(video_id):
    video = db.session.get(Video, video_id)
    if video is None:
        return api_error("Video not found.", 404)
    like = db.session.get(Like, (g.user.id, video_id))
    if like is not None:
        db.session.delete(like)
        liked = False
    else:
        db.session.add(Like(user_id=g.user.id, video_id=video_id, created_at=now()))
        add_notification(video.user_id, g.user.id, "like", video_id, "liked your video")
        liked = True
    db.session.commit()
    invalidate_feed_cache()
    count = db.session.query(func.count(Like.user_id)).filter(Like.video_id == video_id).scalar() or 0
    return jsonify({"success": True, "liked": liked, "likes": count})


@app.route("/comments/<int:video_id>", methods=["GET", "POST"])
def comments(video_id):
    video = db.session.get(Video, video_id)
    if video is None:
        return api_error("Video not found.", 404)
    if request.method == "POST":
        user = current_user()
        if user is None:
            return api_error("Sign in required.", 401)
        data = supplied_data()
        body = str(data.get("comment") or data.get("body") or "").strip()
        if not body or len(body) > 1000:
            return api_error("Comment must be 1–1000 characters.")
        comment = Comment(user_id=user.id, video_id=video_id, body=body, created_at=now())
        db.session.add(comment)
        add_notification(video.user_id, user.id, "comment", video_id, "commented on your video")
        db.session.commit()
        invalidate_feed_cache()

    rows = (
        db.session.query(Comment, User.username)
        .join(User, User.id == Comment.user_id)
        .filter(Comment.video_id == video_id)
        .order_by(Comment.id.desc())
        .limit(200)
        .all()
    )
    return jsonify({
        "success": True,
        "comments": [
            {"id": row.id, "user_id": row.user_id, "username": username,
             "comment": row.body, "created_at": row.created_at}
            for row, username in rows
        ],
    })


@app.post("/follow/<int:user_id>")
@login_required
def toggle_follow(user_id):
    if user_id == g.user.id:
        return api_error("You cannot follow yourself.")
    followed_user = db.session.get(User, user_id)
    if followed_user is None:
        return api_error("User not found.", 404)
    follow = db.session.get(Follow, (g.user.id, user_id))
    if follow is not None:
        db.session.delete(follow)
        following = False
    else:
        db.session.add(Follow(follower_id=g.user.id, followed_id=user_id, created_at=now()))
        add_notification(user_id, g.user.id, "follow", None, "started following you")
        following = True
    db.session.commit()
    invalidate_feed_cache()
    return jsonify({"success": True, "following": following})


@app.get("/profile/<username>")
def profile(username):
    user = User.query.filter(func.lower(User.username) == username.lower()).first()
    if user is None:
        return api_error("User not found.", 404)
    stats = {
        "videos": Video.query.filter_by(user_id=user.id).count(),
        "followers": Follow.query.filter_by(followed_id=user.id).count(),
        "following": Follow.query.filter_by(follower_id=user.id).count(),
    }
    rows = (
        db.session.query(Video, User.username)
        .join(User, User.id == Video.user_id)
        .filter(Video.user_id == user.id)
        .order_by(Video.id.desc())
        .limit(100)
        .all()
    )
    viewer = current_user()
    return jsonify({
        "success": True,
        "user": user_json(user),
        "stats": stats,
        "videos": [video_json(video, username=name, viewer_id=viewer.id if viewer else None)
                   for video, name in rows],
    })


@app.get("/me")
@login_required
def me():
    return jsonify({"success": True, "user": user_json(g.user, include_email=True)})


@app.get("/messages/conversations")
@login_required
def message_conversations():
    user_id = g.user.id
    partner_id = case(
        (Message.sender_id == user_id, Message.recipient_id),
        else_=Message.sender_id,
    ).label("partner_id")
    latest = (
        db.session.query(partner_id, func.max(Message.id).label("last_message_id"))
        .filter(or_(Message.sender_id == user_id, Message.recipient_id == user_id))
        .group_by(partner_id)
        .subquery()
    )
    rows = (
        db.session.query(User, Message)
        .join(latest, User.id == latest.c.partner_id)
        .join(Message, Message.id == latest.c.last_message_id)
        .order_by(Message.id.desc())
        .all()
    )

    conversations = []
    for other_user, last_message in rows:
        unread_count = (
            db.session.query(Message.id)
            .outerjoin(
                MessageRead,
                and_(MessageRead.message_id == Message.id, MessageRead.reader_id == user_id),
            )
            .filter(
                Message.sender_id == other_user.id,
                Message.recipient_id == user_id,
                MessageRead.message_id.is_(None),
            )
            .count()
        )
        conversations.append({
            "user_id": other_user.id,
            "username": other_user.username,
            "last_message": last_message.body,
            "created_at": last_message.created_at,
            "sent_by_me": last_message.sender_id == user_id,
            "unread_count": unread_count,
        })
    return jsonify({"success": True, "conversations": conversations})


@app.route("/messages/<username>", methods=["GET", "POST"])
@login_required
def message_thread(username):
    other = User.query.filter(func.lower(User.username) == username.lower()).first()
    if other is None:
        return api_error("That user was not found.", 404)
    if other.id == g.user.id:
        return api_error("You cannot message your own account.")

    if request.method == "POST":
        data = supplied_data()
        body = str(data.get("message") or data.get("body") or "").strip()
        if not body or len(body) > 2000:
            return api_error("Message must be 1–2000 characters.")
        message = Message(
            sender_id=g.user.id,
            recipient_id=other.id,
            body=body,
            created_at=now(),
        )
        db.session.add(message)
        db.session.flush()
        add_notification(other.id, g.user.id, "message", message.id, "sent you a message")
        db.session.commit()
        payload = {
            "id": message.id,
            "sender_id": message.sender_id,
            "recipient_id": message.recipient_id,
            "body": message.body,
            "created_at": message.created_at,
            "sent_by_me": True,
        }
        socketio.emit("new_message", payload, room="user:" + str(other.id))
        socketio.emit("new_message", payload, room="user:" + str(g.user.id))
        return jsonify({"success": True, "message": payload}), 201

    rows = (
        Message.query.filter(or_(
            and_(Message.sender_id == g.user.id, Message.recipient_id == other.id),
            and_(Message.sender_id == other.id, Message.recipient_id == g.user.id),
        ))
        .order_by(Message.id.asc())
        .limit(500)
        .all()
    )
    already_read = {
        row[0] for row in db.session.query(MessageRead.message_id).filter(
            MessageRead.reader_id == g.user.id
        ).all()
    }
    for message in rows:
        if message.recipient_id == g.user.id and message.id not in already_read:
            db.session.add(MessageRead(message_id=message.id, reader_id=g.user.id, read_at=now()))
    db.session.commit()

    return jsonify({
        "success": True,
        "user": {"id": other.id, "username": other.username},
        "messages": [
            {"id": message.id, "sender_id": message.sender_id,
             "recipient_id": message.recipient_id, "body": message.body,
             "created_at": message.created_at, "sent_by_me": message.sender_id == g.user.id}
            for message in rows
        ],
    })


def livekit_configured():
    return all(os.environ.get(key, "").strip() for key in
               ("LIVEKIT_URL", "LIVEKIT_API_KEY", "LIVEKIT_API_SECRET"))


def livekit_join_token(room_id, user, can_publish):
    from livekit import api as livekit_api
    token = livekit_api.AccessToken(
        os.environ["LIVEKIT_API_KEY"], os.environ["LIVEKIT_API_SECRET"]
    ).with_identity("user-" + str(user.id)).with_name(user.username).with_grants(
        livekit_api.VideoGrants(room_join=True, room=room_id, can_publish=can_publish,
                                can_subscribe=True, can_publish_data=can_publish)
    )
    return token.to_jwt()


@app.post("/live/start")
@login_required
def start_live():
    if not livekit_configured():
        return api_error("Live streaming is not configured on the server yet.", 503)
    title = str(supplied_data().get("title", "")).strip()[:100]
    if len(title) < 3:
        return api_error("Live title must be at least 3 characters.")
    if LiveSession.query.filter_by(host_user_id=g.user.id, is_live=True).first():
        return api_error("You already have an active live session.", 409)
    room_id = secrets.token_urlsafe(18)
    session = LiveSession(room_id=room_id, host_user_id=g.user.id, title=title, created_at=now(), is_live=True)
    db.session.add(session)
    db.session.commit()
    return jsonify({"success": True, "room_id": room_id, "title": title,
                    "server_url": os.environ["LIVEKIT_URL"],
                    "token": livekit_join_token(room_id, g.user, True),
                    "username": g.user.username}), 201


@app.get("/live")
def list_live():
    rows = (db.session.query(LiveSession, User.username)
            .join(User, User.id == LiveSession.host_user_id)
            .filter(LiveSession.is_live.is_(True))
            .order_by(LiveSession.created_at.desc()).limit(50).all())
    return jsonify({"success": True, "live": [
        {"room_id": row.room_id, "title": row.title, "username": username, "created_at": row.created_at}
        for row, username in rows
    ]})


@app.get("/live/<room_id>/token")
@login_required
def live_join_token(room_id):
    if not livekit_configured():
        return api_error("Live streaming is not configured on the server yet.", 503)
    session = db.session.get(LiveSession, room_id)
    if session is None or not session.is_live:
        return api_error("This live session has ended.", 404)
    return jsonify({"success": True, "room_id": room_id, "title": session.title,
                    "server_url": os.environ["LIVEKIT_URL"],
                    "token": livekit_join_token(room_id, g.user, False),
                    "username": g.user.username})


@app.post("/live/<room_id>/end")
@login_required
def end_live(room_id):
    session = db.session.get(LiveSession, room_id)
    if session is None:
        return api_error("Live session not found.", 404)
    if session.host_user_id != g.user.id:
        return api_error("Only the host can end this live session.", 403)
    session.is_live = False
    db.session.commit()
    return jsonify({"success": True})


@app.get("/notifications")
@login_required
def notifications():
    rows = (
        db.session.query(Notification, User.username)
        .join(User, User.id == Notification.actor_id)
        .filter(Notification.user_id == g.user.id)
        .order_by(Notification.id.desc())
        .limit(100)
        .all()
    )
    return jsonify({
        "success": True,
        "notifications": [
            {"id": row.id, "type": row.kind, "actor": username,
             "entity_id": row.entity_id, "text": row.body,
             "read": row.is_read, "created_at": row.created_at}
            for row, username in rows
        ],
    })


@app.post("/notifications/read/<int:notification_id>")
@login_required
def mark_notification_read(notification_id):
    row = Notification.query.filter_by(id=notification_id, user_id=g.user.id).first()
    if row is None:
        return api_error("Notification not found.", 404)
    row.is_read = True
    db.session.commit()
    return jsonify({"success": True})


@app.errorhandler(413)
def too_large(_error):
    limit_mb = app.config["MAX_CONTENT_LENGTH"] // (1024 * 1024)
    return api_error("Video exceeds the " + str(limit_mb) + " MB upload limit.", 413)


# Socket.IO is an optional real-time channel. The Android app can continue using
# the existing REST endpoints until its Socket.IO client is enabled.
@socketio.on("connect")
def socket_connect(auth=None):
    auth = auth or {}
    token = str(auth.get("token") or request.args.get("token") or "").strip()
    session_row = db.session.get(UserSession, token) if token else None
    if session_row is None:
        return False
    user = db.session.get(User, session_row.user_id)
    if user is None:
        return False
    flask_session["tiktokd_user_id"] = user.id
    join_room("user:" + str(user.id))


@socketio.on("send_message")
def socket_send_message(data):
    user_id = flask_session.get("tiktokd_user_id")
    if not user_id:
        emit("socket_error", {"error": "Sign in required."})
        return
    data = data or {}
    username = str(data.get("username", "")).strip()
    body = str(data.get("message", "")).strip()
    if not username or not body or len(body) > 2000:
        emit("socket_error", {"error": "Provide a username and a message of 1–2000 characters."})
        return
    sender = db.session.get(User, int(user_id))
    recipient = User.query.filter(func.lower(User.username) == username.lower()).first()
    if sender is None or recipient is None or recipient.id == sender.id:
        emit("socket_error", {"error": "Recipient not found."})
        return
    message = Message(sender_id=sender.id, recipient_id=recipient.id, body=body, created_at=now())
    db.session.add(message)
    db.session.flush()
    add_notification(recipient.id, sender.id, "message", message.id, "sent you a message")
    db.session.commit()
    payload = {
        "id": message.id,
        "sender_id": sender.id,
        "recipient_id": recipient.id,
        "username": sender.username,
        "body": message.body,
        "created_at": message.created_at,
    }
    socketio.emit("new_message", payload, room="user:" + str(recipient.id))
    emit("new_message", payload)


if __name__ == "__main__":
    socketio.run(
        app,
        host=os.environ.get("HOST", "0.0.0.0"),
        port=int(os.environ.get("PORT", "8080")),
        debug=False,
        allow_unsafe_werkzeug=True,
    )
