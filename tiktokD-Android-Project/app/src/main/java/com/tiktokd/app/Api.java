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


    public static JSONObject uploadVideo(android.content.ContentResolver resolver, android.net.Uri uri,
                                         String caption, String filename) throws Exception {
        String boundary = "tiktokD-" + java.util.UUID.randomUUID().toString();
        HttpURLConnection c = (HttpURLConnection) new URL(API_BASE_URL + "/videos").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(20000);
        c.setReadTimeout(120000);
        c.setDoOutput(true);
        c.setChunkedStreamingMode(8192);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (!token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        try (OutputStream out = c.getOutputStream()) {
            writePart(out, boundary, "caption", null, caption == null ? "" : caption);
            String mimeType = resolver.getType(uri);
            if (mimeType == null || mimeType.trim().isEmpty()) mimeType = "video/mp4";
            writePart(out, boundary, "video", filename == null ? "video.mp4" : filename,
                    mimeType, resolver.openInputStream(uri));
            out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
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
        catch (Exception ex) { throw new Exception("Upload server returned an invalid response (HTTP " + code + ")."); }
        if (code < 200 || code >= 300) throw new Exception(result.optString("error", "HTTP " + code));
        return result;
    }

    private static void writePart(OutputStream out, String boundary, String name, String filename, String value)
            throws Exception {
        String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"";
        if (filename != null) header += "; filename=\"" + filename.replace("\"", "") + "\"";
        header += "\r\n";
        if (filename != null) header += "Content-Type: video/mp4\r\n";
        header += "\r\n";
        out.write(header.getBytes(StandardCharsets.UTF_8));
        if (value != null) out.write(value.getBytes(StandardCharsets.UTF_8));
        else out.write(new byte[0]);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private static void writePart(OutputStream out, String boundary, String name, String filename,
                                  String contentType, InputStream input) throws Exception {
        String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name
                + "\"; filename=\"" + (filename == null ? "video.mp4" : filename.replace("\"", "")) + "\""
                + "\r\nContent-Type: " + (contentType == null ? "video/mp4" : contentType)
                + "\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.UTF_8));
        if (input == null) throw new Exception("Unable to read the selected video.");
        try (InputStream stream = input) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) out.write(buffer, 0, count);
        }
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    public static void logout() throws Exception {
        request("POST", "/logout", new JSONObject());
        setToken("");
    }
}
