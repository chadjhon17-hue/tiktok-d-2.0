# tiktokD backend

This is an independent backend for tiktokD. It is **not TikTok's private source code or infrastructure**. It provides a similar set of app capabilities while retaining tiktokD's existing REST API contract.

## Architecture

- Flask + SQLAlchemy API
- PostgreSQL for durable account, video metadata, social graph, message, and notification records
- Redis for short-lived public-feed caching and Socket.IO message fan-out
- S3-compatible object storage for video files, with a public CDN URL
- Flask-SocketIO for authenticated real-time message events
- SQLite and local uploads are retained as a local-development fallback

The existing Android app can continue using its REST endpoints. Socket.IO support is available on the backend, but the Android app must add a Socket.IO client before it receives live push updates; until then, it can keep loading messages through the existing REST calls.

## Local run

\`\`\`bash
cd backend
python -m venv .venv
# Activate the virtual environment, then:
pip install -r requirements.txt
python server.py
\`\`\`

The local fallback database and video files are stored under \`backend/data\`. The API listens on port 8080 by default.

## Production environment variables

| Variable | Purpose |
|---|---|
| \`DATABASE_URL\` | PostgreSQL connection string. If omitted, the app uses local SQLite for development. |
| \`REDIS_URL\` | Optional Redis-compatible connection string for cache and Socket.IO message queue. |
| \`SECRET_KEY\` | Random secret used to sign Socket.IO session cookies. Set a long random value. |
| \`S3_BUCKET\` | S3-compatible bucket containing uploaded videos. |
| \`S3_ACCESS_KEY_ID\` | Storage access key. |
| \`S3_SECRET_ACCESS_KEY\` | Storage secret key. |
| \`S3_PUBLIC_BASE_URL\` | Public bucket or CDN base URL used in video links. |
| \`S3_ENDPOINT_URL\` | Optional S3-compatible endpoint, such as an R2 endpoint. |
| \`S3_REGION\` | Storage region; defaults to \`auto\`. |
| \`SOCKET_ALLOWED_ORIGINS\` | Optional comma-separated list of permitted browser origins. Leave unset for same-origin browser connections and native clients without an Origin header. |
| \`TIKTOKD_DATA_DIR\` | Local-only data directory used when PostgreSQL or object storage is not configured. |

To activate PostgreSQL, set \`DATABASE_URL\` to a managed PostgreSQL URL. The app converts the common \`postgres://\` and \`postgresql://\` formats to the psycopg 3 SQLAlchemy driver.

To activate Redis, set \`REDIS_URL\`. If Redis is not configured or temporarily unavailable at startup, the REST API can still run without caching. For a multi-instance Socket.IO deployment, use a shared Redis message queue and a load balancer configured for sticky sessions.

To activate persistent video storage, configure all four required values: \`S3_BUCKET\`, \`S3_ACCESS_KEY_ID\`, \`S3_SECRET_ACCESS_KEY\`, and \`S3_PUBLIC_BASE_URL\`. Set \`S3_ENDPOINT_URL\` for S3-compatible providers that require a custom endpoint. The public base URL should point to the bucket's public delivery domain or CDN. Do not commit storage credentials to GitHub.

## Render deployment

The repository's root \`render.yaml\` points Render at the \`backend\` folder on branch \`rebuild-tiktokD\`. The start command uses Gunicorn's single threaded worker with 100 threads, which is the supported Flask-SocketIO threading deployment pattern.

After syncing the Blueprint, set the production environment variables in the Render service's Environment page. In particular:

1. Set \`DATABASE_URL\` to a durable managed PostgreSQL database.
2. Set \`REDIS_URL\` to a Redis-compatible service if shared caching/message fan-out is needed.
3. Set the S3 variables before relying on uploaded videos.

**Important:** without \`DATABASE_URL\`, the backend uses SQLite in the Render service filesystem. Render Free web services have an ephemeral filesystem, so local database and video files are lost on restarts, deploys, and spin-down. Render Free Postgres databases also expire after 30 days. Use a durable database plan before storing accounts or other data that must be retained. See the official Render documentation: https://render.com/docs/free

## REST API

- \`POST /register\`, \`POST /login\`, \`POST /logout\`, \`GET /me\`
- \`GET /feed\`, \`GET /feed?following=1\`, \`GET /discover\`, \`GET /search?q=...\`
- \`POST /videos\`, \`GET /uploads/<filename>\`
- \`POST /likes/<video_id>\`, \`GET|POST /comments/<video_id>\`
- \`POST /follow/<user_id>\`, \`GET /profile/<username>\`
- \`GET /messages/conversations\`, \`GET|POST /messages/<username>\`
- \`GET /notifications\`, \`POST /notifications/read/<notification_id>\`
- \`GET /health\`

Authenticated routes accept \`Authorization: Bearer <token>\`.

## Socket.IO messaging

Connect to the backend's Socket.IO endpoint using the token returned by \`/login\` or \`/register\`:

- Connection auth: \`{ "token": "<session-token>" }\`
- Client event: \`send_message\` with \`{ "username": "recipient", "message": "Hello" }\`
- Server event: \`new_message\`
- Error event: \`socket_error\`

The REST messaging endpoints remain available for clients that do not yet use Socket.IO.


## Live video and gameplay broadcasting

The backend includes authenticated LiveKit room creation, host-only end controls, active broadcast discovery, host publishing tokens, and viewer subscribe-only tokens. Configure these Render environment variables before using LIVE:

- `LIVEKIT_URL`: LiveKit WebSocket URL (wss://...)
- `LIVEKIT_API_KEY`: LiveKit project API key
- `LIVEKIT_API_SECRET`: LiveKit project API secret (server only; never place it in Android or GitHub)

Without these three values, live start/join returns HTTP 503. LiveKit creates a room when the first participant connects. Host tokens can publish; viewer tokens cannot publish. The Android client uses the LiveKit Android SDK and Android's system screen-capture consent for gameplay broadcasting.
