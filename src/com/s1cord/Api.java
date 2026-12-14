package com.s1cord;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;

import javax.net.ssl.HttpsURLConnection;

/** Minimal Discord REST v10 client. */
public class Api {
    public static final String BASE = "https://discord.com/api/v10";
    public static final String UA = "Mozilla/5.0 (Linux; Android 4.4.4; GT-I9000) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/30.0.0.0 Mobile Safari/537.36";
    public static String token;
    public static String myUserId;

    public static class ApiException extends IOException {
        public final int code;

        public ApiException(int code, String body) {
            super("HTTP " + code + (body == null ? "" : ": " + body));
            this.code = code;
        }
    }

    public static String authHeader() {
        return token;
    }

    static byte[] readAll(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toByteArray();
    }

    public static HttpsURLConnection open(String url) throws Exception {
        HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
        c.setSSLSocketFactory(Tls.factory());
        c.setHostnameVerifier(Tls.verifier());
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent", UA);
        return c;
    }

    public static String req(String method, String path, String body) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpsURLConnection c = open(BASE + path);
            c.setRequestMethod(method);
            if (token != null) c.setRequestProperty("Authorization", token);
            c.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] data = body.getBytes("UTF-8");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(data.length);
                OutputStream os = c.getOutputStream();
                os.write(data);
                os.close();
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String s = new String(readAll(in), "UTF-8");
            if (code == 429 && attempt < 2) {
                double wait = 1.0;
                try {
                    wait = new JSONObject(s).optDouble("retry_after", 1.0);
                } catch (Exception ignored) {
                }
                Thread.sleep((long) (wait * 1000) + 100);
                continue;
            }
            if (code >= 400) throw new ApiException(code, s);
            return s;
        }
        throw new IOException("rate limited");
    }

    public static JSONObject login(String email, String password) throws Exception {
        JSONObject o = new JSONObject();
        o.put("login", email);
        o.put("password", password);
        o.put("undelete", false);
        return new JSONObject(req("POST", "/auth/login", o.toString()));
    }

    public static JSONObject mfaTotp(String ticket, String code) throws Exception {
        JSONObject o = new JSONObject();
        o.put("code", code);
        o.put("ticket", ticket);
        return new JSONObject(req("POST", "/auth/mfa/totp", o.toString()));
    }

    public static JSONObject me() throws Exception {
        JSONObject o = new JSONObject(req("GET", "/users/@me", null));
        myUserId = o.optString("id", myUserId);
        return o;
    }

    public static JSONObject userProfile(String userId, String guildId) throws Exception {
        String q = "?with_mutual_guilds=true&with_mutual_friends_count=true";
        if (guildId != null && !"@me".equals(guildId)) q += "&guild_id=" + guildId;
        return new JSONObject(req("GET", "/users/" + userId + "/profile" + q, null));
    }

    public static JSONArray relationships() throws Exception {
        return new JSONArray(req("GET", "/users/@me/relationships", null));
    }

    public static void addFriend(String userId) throws Exception {
        req("PUT", "/users/@me/relationships/" + userId, "{}");
    }

    public static void blockUser(String userId) throws Exception {
        JSONObject o = new JSONObject();
        o.put("type", 2);
        req("PUT", "/users/@me/relationships/" + userId, o.toString());
    }

    public static void removeRelationship(String userId) throws Exception {
        req("DELETE", "/users/@me/relationships/" + userId, null);
    }

    public static JSONObject openDm(String userId) throws Exception {
        JSONObject o = new JSONObject();
        o.put("recipient_id", userId);
        return new JSONObject(req("POST", "/users/@me/channels", o.toString()));
    }

    public static void ringCall(String channelId) throws Exception {
        req("POST", "/channels/" + channelId + "/call/ring", "{\"recipients\":null}");
    }

    public static void stopRinging(String channelId) throws Exception {
        req("POST", "/channels/" + channelId + "/call/stop-ringing", "{}");
    }

    public static JSONObject updateProfile(String globalName, String bio, String pronouns, Integer accentColor)
            throws Exception {
        JSONObject o = new JSONObject();
        if (globalName != null) o.put("global_name", globalName);
        if (bio != null) o.put("bio", bio);
        if (pronouns != null) o.put("pronouns", pronouns);
        if (accentColor != null) o.put("accent_color", accentColor.intValue());
        return new JSONObject(req("PATCH", "/users/@me", o.toString()));
    }

    public static void updateStatus(String status, String customText) throws Exception {
        JSONObject o = new JSONObject();
        if (status != null) o.put("status", status);
        if (customText != null) {
            if (customText.length() == 0) {
                o.put("custom_status", JSONObject.NULL);
            } else {
                JSONObject cs = new JSONObject();
                cs.put("text", customText);
                o.put("custom_status", cs);
            }
        }
        req("PATCH", "/users/@me/settings", o.toString());
    }

    public static JSONArray guilds() throws Exception {
        return new JSONArray(req("GET", "/users/@me/guilds", null));
    }

    public static JSONArray dms() throws Exception {
        return new JSONArray(req("GET", "/users/@me/channels", null));
    }

    public static JSONArray channels(String guildId) throws Exception {
        return new JSONArray(req("GET", "/guilds/" + guildId + "/channels", null));
    }

    public static JSONArray messages(String channelId, String query) throws Exception {
        return new JSONArray(req("GET", "/channels/" + channelId + "/messages?limit=50" + query, null));
    }

    public static void send(String channelId, String text) throws Exception {
        JSONObject o = new JSONObject();
        o.put("content", text);
        o.put("nonce", String.valueOf(System.currentTimeMillis()));
        req("POST", "/channels/" + channelId + "/messages", o.toString());
    }

    public static void sendFile(String channelId, String text, String filename, String mime, byte[] data)
            throws Exception {
        String boundary = "----s1cord" + System.currentTimeMillis();
        HttpsURLConnection c = open(BASE + "/channels/" + channelId + "/messages");
        c.setRequestMethod("POST");
        if (token != null) c.setRequestProperty("Authorization", token);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        c.setDoOutput(true);

        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        JSONObject payload = new JSONObject();
        if (text != null && text.length() > 0) payload.put("content", text);
        payload.put("nonce", String.valueOf(System.currentTimeMillis()));

        bo.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"payload_json\"\r\n"
                + "Content-Type: application/json\r\n\r\n"
                + payload.toString() + "\r\n").getBytes("UTF-8"));
        bo.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"files[0]\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: " + mime + "\r\n\r\n").getBytes("UTF-8"));
        bo.write(data);
        bo.write(("\r\n--" + boundary + "--\r\n").getBytes("UTF-8"));

        byte[] body = bo.toByteArray();
        c.setFixedLengthStreamingMode(body.length);
        OutputStream os = c.getOutputStream();
        os.write(body);
        os.close();

        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String s = new String(readAll(in), "UTF-8");
        if (code >= 400) throw new ApiException(code, s);
    }

    public static String describe(Exception e) {
        if (e instanceof ApiException) {
            int c = ((ApiException) e).code;
            if (c == 401) return "Invalid token (401)";
            if (c == 403) return "No access to this (403)";
            if (c == 429) return "Rate limited, try again";
            return "Discord error " + c;
        }
        return String.valueOf(e.getMessage() != null ? e.getMessage() : e);
    }
}
