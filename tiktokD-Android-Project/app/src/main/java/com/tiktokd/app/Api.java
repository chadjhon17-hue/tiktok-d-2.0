package com.tiktokd.app;

import org.json.JSONObject;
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


    public static JSONObject uploadVideo(android.content.ContentResolver resolver, android.net.Uri uri, String caption) throws Exception {
        String boundary = "----tiktokD" + java.util.UUID.randomUUID().toString().replace("-", "");
        HttpURLConnection c = (HttpURLConnection) new URL(API_BASE_URL + "/videos").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(20000);
        c.setReadTimeout(120000);
        c.setDoOutput(true);
        c.setChunkedStreamingMode(65536);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        try (OutputStream out = c.getOutputStream()) {
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Disposition: form-data; name=\"caption\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write((caption == null ? "" : caption).getBytes(StandardCharsets.UTF_8));
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
            String mime = resolver.getType(uri);
            if (mime == null || !mime.startsWith("video/")) mime = "video/mp4";
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Disposition: form-data; name=\"video\"; filename=\"upload.mp4\"\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            try (InputStream in = resolver.openInputStream(uri)) {
                if (in == null) throw new IOException("The selected video could not be opened.");
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            }
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            c.disconnect();
            throw e;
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
        try { result = new JSONObject(response.length() == 0 ? "{}" : response.toString()); }
        catch (Exception e) { throw new Exception("The server returned an invalid upload response (HTTP " + code + ")."); }
        if (code < 200 || code >= 300) throw new Exception(result.optString("error", "Upload failed (HTTP " + code + ")."));
        return result;
    }

    public static JSONObject startLive(String title) throws Exception {
        JSONObject body = new JSONObject();
        body.put("title", title);
        return request("POST", "/live/start", body);
    }

    public static JSONObject liveList() throws Exception {
        return request("GET", "/live", null);
    }

    public static JSONObject liveToken(String roomId) throws Exception {
        return request("GET", "/live/" + java.net.URLEncoder.encode(roomId, "UTF-8") + "/token", null);
    }

    public static JSONObject endLive(String roomId) throws Exception {
        return request("POST", "/live/" + java.net.URLEncoder.encode(roomId, "UTF-8") + "/end", new JSONObject());
    }

    public static void logout() throws Exception {
        request("POST", "/logout", new JSONObject());
        setToken("");
    }
}
