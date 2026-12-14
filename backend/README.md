# TikTok-D backend (Firebase-free)

Python + Flask + SQLite backend for the TikTok-D Android app.

## Run locally
1. Install Python 3.10+.
2. Run `pip install -r requirements.txt`.
3. Run `python server.py`.
4. Check `http://127.0.0.1:8080/health`.

The SQLite database (`tiktokd.db`) is created automatically on first startup.
Uploaded videos are stored in `uploads/`.

## Hosting
Deploy this folder to a Python web host that supports persistent disk storage.
The included `Procfile` starts Gunicorn. Set `PORT` if your host requires it.
Set your Android app's API base URL to the HTTPS address provided by your host.
Do not use `10.0.2.2` in a published APK: that address only points to the Android emulator's host machine.

## API
- `POST /register` JSON: `username`, `email`, `password`
- `POST /login` JSON: `username` (or `email`), `password`
- `POST /logout` authenticated
- `GET /health`
- `GET /feed`
- `POST /videos` authenticated multipart fields: `video` and optional `caption`
- `GET /uploads/<filename>`
- `POST /likes/<video_id>` authenticated (toggles like)
- `GET /comments/<video_id>`
- `POST /comments/<video_id>` authenticated JSON: `comment`
- `GET /profile/<username>`
- `POST /follow/<user_id>` authenticated (toggles follow)
- `GET /me` authenticated

For authenticated requests send `Authorization: Bearer YOUR_TOKEN`.
Registration/login return a token. Store it securely in Android app storage.
This is a starter backend: before public launch, add rate limiting, moderation/reporting,
privacy controls, backups, persistent object storage/CDN for videos, and production monitoring.
