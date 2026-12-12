# tiktokD Android project

This is the normal Android source project ZIP, not an APK.

## Build from GitHub on Android
1. Extract this ZIP.
2. Upload its contents to your GitHub repository, preserving the folder structure.
3. Open the repository's Actions tab.
4. Run **Build tiktokD APK**.
5. Download the `tiktokD-debug-apk` artifact from the successful run.
6. Extract the artifact ZIP to get `app-debug.apk`.

## Backend connection
Open `app/src/main/java/com/tiktokd/app/Api.java` and replace `API_BASE_URL` with your deployed backend's HTTPS address. The placeholder will not connect until replaced.

## Firebase
No Firebase SDK or Firebase services are included. The app uses your own REST API.
