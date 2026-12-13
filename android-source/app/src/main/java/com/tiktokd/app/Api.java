package com.tiktokd.app;

import org.json.JSONObject;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class Api {
    public static final String API_BASE_URL = "https://tiktokd-backend-chadjhon17.onrender.com";
    private static String token = "";

    private Api() {}
    public static void setToken(String value) { token = value == null ? "" : value; }
    public static String getToken() { return token; }

    public static JSONObject request(String method, String path, JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(API_BASE_URL + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Accept", "application/json");
        if (!token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 400 ? c.getInputStream() : c.getErrorStream();
        StringBuilder response = new StringBuilder();
        if (in != null) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) response.append(line);
            }
        }
        c.disconnect();
        JSONObject result;
        try {
            result = new JSONObject(response.length() == 0 ? "{}" : response.toString());
        } catch (Exception ex) {
            throw new Exception("Server returned an invalid response (HTTP " + code + ").");
        }
        if (code < 200 || code >= 300) {
            throw new Exception(result.optString("error", "HTTP " + code));
        }
        return result;
    }

    public static JSONObject login(String username, String password) throws Exception {
        JSONObject b = new JSONObject();
        b.put("username", username);
        b.put("password", password);
        JSONObject r = request("POST", "/login", b);
        setToken(r.optString("token", ""));
        return r;
    }

    public static JSONObject register(String username, String email, String password) throws Exception {
        JSONObject b = new JSONObject();
        b.put("username", username);
        b.put("email", email);
        b.put("password", password);
        JSONObject r = request("POST", "/register", b);
        setToken(r.optString("token", ""));
        return r;
    }

    public static JSONObject feed() throws Exception {
        return feed(false);
    }

    public static JSONObject feed(boolean following) throws Exception {
        return request("GET", following ? "/feed?following=1" : "/feed", null);
    }

    public static JSONObject me() throws Exception {
        return request("GET", "/me", null);
    }

    public static JSONObject conversations() throws Exception {
        return request("GET", "/messages/conversations", null);
    }

    public static JSONObject messages(String username) throws Exception {
        return request("GET", "/messages/" + java.net.URLEncoder.encode(username, "UTF-8"), null);
    }

    public static JSONObject sendMessage(String username, String message) throws Exception {
        JSONObject body = new JSONObject();
        body.put("message", message);
        return request("POST", "/messages/" + java.net.URLEncoder.encode(username, "UTF-8"), body);
    }

    public static JSONObject like(int videoId) throws Exception {
        return request("POST", "/likes/" + videoId, new JSONObject());
    }


    public static JSONObject uploadVideo(Context context, Uri videoUri, String caption) throws Exception {
        if (videoUri == null) throw new IllegalArgumentException("Choose a video first.");

        String boundary = "tiktokD-" + java.util.UUID.randomUUID().toString();
        String filename = "video.mp4";
        ContentResolver resolver = context.getContentResolver();
        try (Cursor cursor = resolver.query(videoUri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameIndex >= 0) {
                    String suppliedName = cursor.getString(nameIndex);
                    if (suppliedName != null && !suppliedName.trim().isEmpty()) filename = suppliedName;
                }
            }
        }
        filename = filename.replaceAll("[^A-Za-z0-9._-]", "_");
        String mime = resolver.getType(videoUri);
        if (mime == null || !mime.startsWith("video/")) mime = "video/mp4";

        HttpURLConnection c = (HttpURLConnection) new URL(API_BASE_URL + "/videos").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(20000);
        c.setReadTimeout(120000);
        c.setDoOutput(true);
        c.setChunkedStreamingMode(64 * 1024);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

        try {
            try (OutputStream out = c.getOutputStream()) {
                String captionPart = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\\"caption\\"\r\n"
                        + "Content-Type: text/plain; charset=UTF-8\r\n\r\n"
                        + (caption == null ? "" : caption) + "\r\n";
                out.write(captionPart.getBytes(StandardCharsets.UTF_8));

                String filePart = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\\"video\\"; filename=\\""
                        + filename + "\\"\r\n"
                        + "Content-Type: " + mime + "\r\n\r\n";
                out.write(filePart.getBytes(StandardCharsets.UTF_8));
                try (InputStream input = resolver.openInputStream(videoUri)) {
                    if (input == null) throw new IOException("Android couldn't open the selected video.");
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = input.read(buffer)) != -1) out.write(buffer, 0, count);
                }
                out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }

            int code = c.getResponseCode();
            InputStream responseStream = code >= 200 && code < 400
                    ? c.getInputStream() : c.getErrorStream();
            StringBuilder response = new StringBuilder();
            if (responseStream != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(responseStream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) response.append(line);
                }
            }

            JSONObject result;
            try {
                result = new JSONObject(response.length() == 0 ? "{}" : response.toString());
            } catch (Exception ex) {
                throw new Exception("Server returned an invalid upload response (HTTP " + code + ").");
            }
            if (code < 200 || code >= 300) {
                throw new Exception(result.optString("error", "Upload failed (HTTP " + code + ")."));
            }
            return result;
        } finally {
            c.disconnect();
        }
    }

    public static void logout() throws Exception {
        request("POST", "/logout", new JSONObject());
        setToken("");
    }
}
