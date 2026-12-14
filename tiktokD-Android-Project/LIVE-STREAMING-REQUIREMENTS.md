# tiktokD LIVE streaming requirements

The Android Create page now includes a LIVE entry point, but this repository does not yet contain a streaming server or token issuer. A button alone cannot broadcast a phone screen to viewers.

## Required production components

- Android screen capture using MediaProjection with Android's system consent dialog for every broadcast.
- A real-time media SDK in the Android app to publish screen video and microphone audio.
- A server-side room/token endpoint. The app must never contain a streaming provider API secret.
- A viewer screen that subscribes to the room and displays live chat.
- Server-side authorization so only the authenticated host can publish and viewers can only subscribe/chat.
- Explicit start/stop lifecycle handling and a persistent foreground notification while screen capture is active.

## Configuration contract

The Android app should request a short-lived publish token from an authenticated backend endpoint such as `POST /live/rooms`. The backend returns a room name, websocket URL, and short-lived token. Viewers obtain subscribe-only tokens from a separate endpoint. Provider secrets belong in Render environment variables, never in the APK or Git repository.

## Privacy and safety

Before screen sharing, explain that the entire display may be visible. The host must be able to stop broadcasting immediately. Do not start capture silently. Encourage closing private apps and enabling notification privacy before streaming.

## Current status

The Create page and authenticated multipart video upload client are implemented on the feature branch. The existing backend source is stored in a ZIP in this repository and has not yet been inspected or migrated, so the `/videos` upload contract must be verified against the deployed API. LIVE is a UI entry point only until the streaming backend, token endpoints, and Android media SDK are added and tested end-to-end.
