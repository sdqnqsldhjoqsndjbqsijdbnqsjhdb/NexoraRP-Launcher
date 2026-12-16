package net.kdt.pojavlaunch.nexora;

import android.content.Context;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import javax.net.ssl.SSLException;

/** Compte NexoraRP : appels à l'API et stockage local de la session. */
public final class NexoraAccount {
    public static final String API_BASE = "https://api.nexora-rp.eu";
    private static final String SESSION_FILE = "nexora-account.json";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_EXPIRES_AT = "expiresAt";
    private static final String KEY_USERNAME = "username";
    private static final String KEY_EMAIL = "email";
    private static final String KEY_ROLE = "role";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 15000;

    private NexoraAccount() {}

    public static final class Session {
        public final String token;
        public final String expiresAt;
        public final String username;
        public final String email;
        public final String role;

        public Session(String token, String expiresAt, String username, String email, String role) {
            this.token = token;
            this.expiresAt = expiresAt;
            this.username = username;
            this.email = email;
            this.role = role;
        }

        public boolean isExpired() {
            long expiry = parseExpiry(expiresAt);
            return expiry > 0 && expiry < System.currentTimeMillis() + 15000L;
        }
    }

    public static final class ApiException extends Exception {
        public final String code;
        public final int status;

        public ApiException(String message, String code, int status) {
            super(message);
            this.code = code;
            this.status = status;
        }
    }

    private static File sessionFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), SESSION_FILE);
    }

    public static Session getStoredSession(Context context) {
        File file = sessionFile(context);
        if (!file.isFile()) return null;
        try {
            String text = readSmallFile(file);
            JSONObject data = new JSONObject(text);
            String token = data.optString(KEY_TOKEN, "");
            String username = data.optString(KEY_USERNAME, "");
            if (token.isEmpty() || username.isEmpty()) return null;
            return new Session(
                    token,
                    data.optString(KEY_EXPIRES_AT, ""),
                    username,
                    data.optString(KEY_EMAIL, ""),
                    data.optString(KEY_ROLE, "")
            );
        } catch (Exception e) {
            return null;
        }
    }

    /** Retourne la session locale, ou null si absente ou expirée (et la supprime alors). */
    public static Session getValidSession(Context context) {
        Session session = getStoredSession(context);
        if (session != null && session.isExpired()) {
            clearSession(context);
            return null;
        }
        return session;
    }

    public static void saveSession(Context context, Session session) {
        try {
            JSONObject data = new JSONObject();
            data.put(KEY_TOKEN, session.token);
            data.put(KEY_EXPIRES_AT, session.expiresAt == null ? "" : session.expiresAt);
            data.put(KEY_USERNAME, session.username);
            data.put(KEY_EMAIL, session.email == null ? "" : session.email);
            data.put(KEY_ROLE, session.role == null ? "" : session.role);
            File target = sessionFile(context);
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            File temp = new File(parent, target.getName() + ".tmp");
            byte[] bytes = data.toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(bytes);
            }
            if (target.exists()) target.delete();
            if (!temp.renameTo(target)) temp.delete();
        } catch (Exception ignored) {}
    }

    public static void clearSession(Context context) {
        File file = sessionFile(context);
        if (file.exists()) file.delete();
        File temp = new File(file.getParentFile(), file.getName() + ".tmp");
        if (temp.exists()) temp.delete();
    }

    private static String readSmallFile(File file) throws IOException {
        try (InputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > 64 * 1024) throw new IOException("Fichier de session trop grand.");
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public static Session login(Context context, String identifier, String password) throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("identifier", identifier);
            body.put("password", password);
        } catch (JSONException e) {
            throw new ApiException("Requête invalide.", "INVALID_REQUEST", 0);
        }
        JSONObject data = request("POST", "/api/v1/auth/login", body, null, READ_TIMEOUT_MS);
        return sessionFromAuth(context, data);
    }

    public static Session register(Context context, String username, String email, String password) throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("username", username);
            body.put("email", email);
            body.put("password", password);
        } catch (JSONException e) {
            throw new ApiException("Requête invalide.", "INVALID_REQUEST", 0);
        }
        JSONObject data = request("POST", "/api/v1/auth/register", body, null, READ_TIMEOUT_MS);
        return sessionFromAuth(context, data);
    }

    /** Vérifie la session auprès de l'API et met à jour le profil local. */
    public static Session refresh(Context context) throws ApiException {
        Session current = getStoredSession(context);
        if (current == null) throw new ApiException("Aucun compte NexoraRP connecté.", "AUTH_REQUIRED", 401);
        try {
            JSONObject data = request("GET", "/api/v1/auth/me", null, current.token, 10000);
            JSONObject user = data.optJSONObject("user");
            String username = user != null ? user.optString("username", "") : "";
            if (username.isEmpty()) throw new ApiException("Profil invalide.", "INVALID_RESPONSE", 0);
            Session updated = new Session(
                    current.token,
                    current.expiresAt,
                    username,
                    user.optString("email", ""),
                    user.optString("role", "")
            );
            saveSession(context, updated);
            return updated;
        } catch (ApiException e) {
            if (e.status == 401 || e.status == 403) clearSession(context);
            throw e;
        }
    }

    public static void logout(Context context) {
        clearSession(context);
    }

    private static Session sessionFromAuth(Context context, JSONObject data) throws ApiException {
        String token = data.optString("token", "");
        JSONObject user = data.optJSONObject("user");
        String username = user != null ? user.optString("username", "") : "";
        if (token.isEmpty() || username.isEmpty()) {
            throw new ApiException("Réponse d'authentification invalide.", "INVALID_RESPONSE", 0);
        }
        String expiresAt = data.optString("expiresAt", "");
        if (expiresAt.isEmpty()) {
            expiresAt = formatIso(System.currentTimeMillis() + 30L * 24 * 3600 * 1000);
        }
        Session session = new Session(
                token,
                expiresAt,
                username,
                user.optString("email", ""),
                user.optString("role", "")
        );
        saveSession(context, session);
        return session;
    }

    private static JSONObject request(String method, String path, JSONObject body, String token, int readTimeoutMs) throws ApiException {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(API_BASE + path);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(readTimeoutMs);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "NexoraRP-Android/1.0");
            connection.setRequestProperty("Accept-Encoding", "identity");
            if (token != null && !token.isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(payload);
                }
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
            String text = stream == null ? "" : readText(stream);
            JSONObject payload;
            try {
                payload = text.isEmpty() ? new JSONObject() : new JSONObject(text);
            } catch (JSONException e) {
                throw new ApiException("Réponse invalide du serveur NexoraRP.", "INVALID_RESPONSE", status);
            }
            if (status < 200 || status >= 300) {
                JSONObject error = payload.optJSONObject("error");
                String message = error != null ? error.optString("message", "") : "";
                String code = error != null ? error.optString("code", "") : "";
                if (message.isEmpty()) message = "Erreur serveur (" + status + ").";
                if (code.isEmpty()) code = "HTTP_" + status;
                throw new ApiException(message, code, status);
            }
            if (!payload.optBoolean("ok", false)) {
                throw new ApiException("Réponse invalide du serveur NexoraRP.", "INVALID_RESPONSE", status);
            }
            JSONObject data = payload.optJSONObject("data");
            if (data == null) {
                throw new ApiException("Réponse invalide du serveur NexoraRP.", "INVALID_RESPONSE", status);
            }
            return data;
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ApiException("Le serveur NexoraRP met trop de temps à répondre.", "TIMEOUT", 0);
        } catch (UnknownHostException e) {
            throw new ApiException("Le nom du serveur API est introuvable. Vérifie ta connexion.", "NETWORK_ERROR", 0);
        } catch (SSLException e) {
            throw new ApiException("Le certificat HTTPS de l'API est invalide ou expiré.", "NETWORK_ERROR", 0);
        } catch (ConnectException e) {
            throw new ApiException("Le serveur API refuse la connexion ou est indisponible.", "NETWORK_ERROR", 0);
        } catch (IOException e) {
            throw new ApiException("Impossible de joindre le serveur NexoraRP. Vérifie ta connexion.", "NETWORK_ERROR", 0);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readText(InputStream stream) throws IOException {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total <= 256 * 1024) out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static long parseExpiry(String value) {
        if (value == null || value.isEmpty()) return 0;
        try {
            long numeric = Long.parseLong(value.trim());
            if (numeric < 100000000000L) numeric *= 1000L;
            return numeric;
        } catch (NumberFormatException ignored) {}
        String[] patterns = {"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'"};
        for (String pattern : patterns) {
            try {
                SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
                format.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date date = format.parse(value);
                if (date != null) return date.getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }

    private static String formatIso(long timeMs) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(timeMs));
    }
}
