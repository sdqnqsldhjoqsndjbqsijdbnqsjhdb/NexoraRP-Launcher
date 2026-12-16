package net.kdt.pojavlaunch.nexora;

import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Synchronisation automatique des mods et des données DynamX depuis l'API NexoraRP. */
public final class NexoraMods {
    private static final String TAG = "NexoraMods";
    /**
     * Lien de partage Dropbox du fichier mods.zip.
     * Exemple : https://www.dropbox.com/s/xxxx/mods.zip?dl=0
     * Le code convertit automatiquement le lien en téléchargement direct (dl=1).
     */
    private static final String DROPBOX_MODS_URL = "";
    private static final long MAX_ARCHIVE_BYTES = 512L * 1024 * 1024;
    private static final long MAX_MOD_BYTES = 256L * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 1024L * 1024 * 1024;
    private static final int MAX_ENTRIES = 10000;
    private static final int MAX_MODS = 512;
    private static final int MAX_ATTEMPTS = 3;
    private static final String MANIFEST = ".nexorarp-managed.json";

    private NexoraMods() {}

    public static final class Result {
        public final boolean unchanged;
        public final int count;
        public final int dynamxCount;

        Result(boolean unchanged, int count, int dynamxCount) {
            this.unchanged = unchanged;
            this.count = count;
            this.dynamxCount = dynamxCount;
        }
    }

    private static final class ModsException extends IOException {
        ModsException(String message) {
            super(message);
        }
    }

    private static final class Manifest {
        String etag;
        List<String> files = new ArrayList<>();
        Map<String, String> hashes = new LinkedHashMap<>();
    }

    private static final class DownloadResult {
        final boolean unchanged;
        final String etag;

        DownloadResult(boolean unchanged, String etag) {
            this.unchanged = unchanged;
            this.etag = etag;
        }
    }

    private static final class ExtractResult {
        final List<String> jars = new ArrayList<>();
        final List<String> dynamx = new ArrayList<>();
    }

    public static Result sync(File gameDir) throws IOException {
        if (gameDir == null) throw new ModsException("Dossier de jeu invalide.");
        if (!gameDir.exists() && !gameDir.mkdirs()) {
            throw new ModsException("Impossible de créer le dossier de jeu.");
        }
        File modsDir = new File(gameDir, "mods");
        if (!modsDir.exists() && !modsDir.mkdirs()) {
            throw new ModsException("Impossible de créer le dossier des mods.");
        }
        if (!modsDir.isDirectory()) {
            throw new ModsException("Le chemin .minecraft/mods doit être un dossier normal.");
        }

        Manifest previous = readManifest(modsDir);
        File stage = new File(gameDir, ".nexorarp-mods-" + randomHex(8));
        if (!stage.mkdirs()) throw new ModsException("Impossible de créer le dossier temporaire de synchronisation.");
        File archive = new File(stage, "mods.zip");
        File extractDir = new File(stage, "extract");
        if (!extractDir.mkdirs()) {
            deleteRecursively(stage);
            throw new ModsException("Impossible de préparer le dossier temporaire de synchronisation.");
        }

        try {
            Log.i(TAG, "Vérification et téléchargement des mods depuis Dropbox…");
            DownloadResult download = downloadArchive(archive, previous != null ? previous.etag : null);
            boolean dynamxReady = new File(gameDir, "DynamX").isDirectory();
            if (download.unchanged && dynamxReady && previous != null && manifestMatches(modsDir, previous)) {
                Log.i(TAG, "Mods déjà à jour.");
                return new Result(true, previous.files.size(), 0);
            }
            if (download.unchanged) {
                if (archive.exists() && !archive.delete()) {
                    throw new ModsException("Impossible de remplacer l'archive temporaire des mods.");
                }
                download = downloadArchive(archive, null);
            }

            ExtractResult extracted = extractArchive(archive, extractDir);
            Map<String, String> hashes = new LinkedHashMap<>();
            for (String jar : extracted.jars) {
                hashes.put(jar, sha256(new File(extractDir, jar)));
            }

            Set<String> nextSet = new HashSet<>();
            for (String jar : extracted.jars) nextSet.add(jar.toLowerCase(Locale.US));
            if (previous != null) {
                for (String oldFile : previous.files) {
                    if (!nextSet.contains(oldFile.toLowerCase(Locale.US))) {
                        File target = new File(modsDir, oldFile);
                        if (target.exists() && !target.delete()) {
                            Log.w(TAG, "Impossible de supprimer l'ancien mod " + oldFile);
                        }
                    }
                }
            }

            for (String jar : extracted.jars) {
                installFile(new File(extractDir, jar), modsDir, jar);
            }

            if (!extracted.dynamx.isEmpty()) {
                File dynamxDir = new File(gameDir, "DynamX");
                if (!dynamxDir.exists() && !dynamxDir.mkdirs()) {
                    throw new ModsException("Impossible de créer le dossier DynamX.");
                }
                if (!dynamxDir.isDirectory()) {
                    throw new ModsException("Le chemin .minecraft/DynamX doit être un dossier normal.");
                }
                File extractDynamx = new File(extractDir, "DynamX");
                for (String relativePath : extracted.dynamx) {
                    File source = new File(extractDynamx, relativePath);
                    File target = new File(dynamxDir, relativePath);
                    String rootPath = dynamxDir.getCanonicalPath() + File.separator;
                    if (!target.getCanonicalPath().startsWith(rootPath)) {
                        throw new ModsException("Chemin DynamX invalide : " + relativePath);
                    }
                    File parent = target.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw new ModsException("Impossible de créer le dossier DynamX : " + relativePath);
                    }
                    copyFile(source, target);
                }
            }

            writeManifest(modsDir, download.etag, extracted.jars, hashes);
            Log.i(TAG, extracted.jars.size() + " mod(s) et " + extracted.dynamx.size()
                    + " fichier(s) DynamX synchronisé(s).");
            return new Result(false, extracted.jars.size(), extracted.dynamx.size());
        } finally {
            deleteRecursively(stage);
        }
    }

    private static Manifest readManifest(File modsDir) {
        File file = new File(modsDir, MANIFEST);
        if (!file.isFile()) return null;
        try {
            String content = readFileText(file, 4 * 1024 * 1024);
            JSONObject data = new JSONObject(content);
            if (data.optInt("version", 0) != 1) return null;
            JSONArray filesArray = data.optJSONArray("files");
            if (filesArray == null) return null;
            Manifest manifest = new Manifest();
            manifest.etag = data.isNull("etag") ? null : data.optString("etag", null);
            if (manifest.etag != null && manifest.etag.isEmpty()) manifest.etag = null;
            JSONObject hashes = data.optJSONObject("hashes");
            for (int i = 0; i < filesArray.length(); i++) {
                String name = filesArray.optString(i, "");
                if (!isSafeModName(name)) continue;
                manifest.files.add(name);
                if (hashes != null) manifest.hashes.put(name, hashes.optString(name, ""));
            }
            return manifest;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean manifestMatches(File modsDir, Manifest manifest) {
        if (manifest.files.isEmpty()) return false;
        for (String file : manifest.files) {
            String expected = manifest.hashes.get(file);
            if (expected == null || !expected.matches("^[a-fA-F0-9]{64}$")) return false;
            try {
                if (!sha256(new File(modsDir, file)).equalsIgnoreCase(expected)) return false;
            } catch (Exception e) {
                return false;
            }
        }
        return true;
    }

    private static void writeManifest(File modsDir, String etag, List<String> files, Map<String, String> hashes) throws IOException {
        try {
            JSONObject manifest = new JSONObject();
            manifest.put("version", 1);
            manifest.put("etag", etag == null ? JSONObject.NULL : etag);
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            manifest.put("installedAt", format.format(new Date()));
            JSONArray filesArray = new JSONArray();
            for (String file : files) filesArray.put(file);
            manifest.put("files", filesArray);
            JSONObject hashesObject = new JSONObject();
            for (Map.Entry<String, String> entry : hashes.entrySet()) hashesObject.put(entry.getKey(), entry.getValue());
            manifest.put("hashes", hashesObject);

            File target = new File(modsDir, MANIFEST);
            File temp = new File(modsDir, "." + MANIFEST + "." + randomHex(6) + ".tmp");
            byte[] bytes = manifest.toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(bytes);
            }
            if (target.exists() && !target.delete()) {
                temp.delete();
                throw new IOException("Impossible de remplacer le manifeste des mods.");
            }
            if (!temp.renameTo(target)) {
                temp.delete();
                throw new IOException("Impossible d'écrire le manifeste des mods.");
            }
        } catch (JSONException e) {
            throw new IOException("Impossible de construire le manifeste des mods.");
        }
    }

    private static DownloadResult downloadArchive(File archive, String etag) throws IOException {
        IOException lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            HttpURLConnection connection = null;
            try {
                if (archive.exists() && !archive.delete()) {
                    throw new ModsException("Impossible de remplacer l'archive temporaire des mods.");
                }
                URL url = new URL(normalizeDropboxUrl(DROPBOX_MODS_URL));
                connection = openFollowingRedirects(url, etag);
                int status = connection.getResponseCode();
                if (status == 304) return new DownloadResult(true, etag);
                if (status == 404) {
                    throw new ModsException("mods.zip est introuvable sur Dropbox (HTTP 404). Vérifie le lien de partage et que le fichier est public.");
                }
                if (status < 200 || status >= 300) {
                    throw new ModsException("Téléchargement de mods.zip refusé par Dropbox (HTTP " + status + ").");
                }
                String lengthHeader = connection.getHeaderField("Content-Length");
                if (lengthHeader != null) {
                    try {
                        long announced = Long.parseLong(lengthHeader.trim());
                        if (announced > MAX_ARCHIVE_BYTES) {
                            throw new ModsException("mods.zip dépasse la taille maximale autorisée (512 Mio).");
                        }
                    } catch (NumberFormatException ignored) {}
                }
                long received = 0;
                byte[] buffer = new byte[16384];
                try (InputStream in = connection.getInputStream();
                     FileOutputStream out = new FileOutputStream(archive)) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        received += read;
                        if (received > MAX_ARCHIVE_BYTES) {
                            throw new ModsException("mods.zip dépasse la taille maximale autorisée (512 Mio).");
                        }
                        out.write(buffer, 0, read);
                    }
                }
                if (received < 4) {
                    throw new ModsException("Le fichier mods.zip est trop petit ou invalide.");
                }
                if (!isZipFile(archive)) {
                    throw new ModsException("Le fichier reçu depuis Dropbox n'est pas une archive ZIP valide.");
                }
                String newEtag = connection.getHeaderField("ETag");
                return new DownloadResult(false, newEtag);
            } catch (ModsException e) {
                if (archive.exists()) archive.delete();
                throw e;
            } catch (IOException e) {
                if (archive.exists()) archive.delete();
                lastError = e;
                Log.w(TAG, "Téléchargement de mods.zip échoué (tentative " + attempt + "/" + MAX_ATTEMPTS + ")", e);
                if (attempt < MAX_ATTEMPTS) {
                    try {
                        Thread.sleep(1000L * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new ModsException("Téléchargement de mods.zip interrompu.");
                    }
                }
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        throw new ModsException("Impossible de télécharger mods.zip depuis Dropbox : "
                + (lastError != null && lastError.getMessage() != null ? lastError.getMessage() : "connexion impossible"));
    }

    private static String normalizeDropboxUrl(String raw) throws IOException {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            throw new ModsException("Lien Dropbox des mods non configuré. Renseigne DROPBOX_MODS_URL dans NexoraMods.java puis reconstruis l'APK.");
        }
        Uri uri = Uri.parse(trimmed);
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new ModsException("Le lien Dropbox des mods doit utiliser HTTPS.");
        }
        String host = uri.getHost();
        if (host == null) throw new ModsException("Lien Dropbox des mods invalide.");
        host = host.toLowerCase(Locale.US);
        if (!(host.equals("www.dropbox.com") || host.equals("dropbox.com")
                || host.equals("dl.dropboxusercontent.com") || host.equals("dl.dropbox.com"))) {
            throw new ModsException("Le lien des mods doit être un lien de partage Dropbox.");
        }
        if (host.equals("www.dropbox.com") || host.equals("dropbox.com")) {
            String query = uri.getEncodedQuery();
            StringBuilder rebuilt = new StringBuilder();
            boolean hasDl = false;
            if (query != null && !query.isEmpty()) {
                String[] parts = query.split("&", -1);
                for (String part : parts) {
                    if (part.isEmpty()) continue;
                    String key = part;
                    int eq = part.indexOf('=');
                    if (eq >= 0) key = part.substring(0, eq);
                    if ("dl".equals(key)) {
                        if (!hasDl) {
                            if (rebuilt.length() > 0) rebuilt.append('&');
                            rebuilt.append("dl=1");
                            hasDl = true;
                        }
                    } else {
                        if (rebuilt.length() > 0) rebuilt.append('&');
                        rebuilt.append(part);
                    }
                }
            }
            if (!hasDl) {
                if (rebuilt.length() > 0) rebuilt.append('&');
                rebuilt.append("dl=1");
            }
            return uri.buildUpon().encodedQuery(rebuilt.toString()).build().toString();
        }
        return trimmed;
    }

    private static HttpURLConnection openFollowingRedirects(URL initialUrl, String etag) throws IOException {
        URL url = initialUrl;
        for (int hop = 0; hop <= 5; hop++) {
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            try {
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(300000);
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("Accept", "application/zip, application/octet-stream");
                connection.setRequestProperty("Accept-Encoding", "identity");
                connection.setRequestProperty("User-Agent", "NexoraRP-Android/1.0");
                if (etag != null && !etag.isEmpty()) {
                    connection.setRequestProperty("If-None-Match", etag);
                }
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    connection.disconnect();
                    if (location == null || location.isEmpty()) {
                        throw new ModsException("Redirection Dropbox invalide (adresse absente).");
                    }
                    URL next = new URL(url, location);
                    if (!"https".equalsIgnoreCase(next.getProtocol())) {
                        throw new ModsException("Redirection Dropbox non sécurisée.");
                    }
                    url = next;
                    continue;
                }
                return connection;
            } catch (IOException e) {
                connection.disconnect();
                throw e;
            }
        }
        throw new ModsException("Trop de redirections lors du téléchargement Dropbox.");
    }

    private static boolean isZipFile(File file) {
        try (InputStream in = new FileInputStream(file)) {
            int first = in.read();
            int second = in.read();
            return first == 0x50 && second == 0x4b;
        } catch (IOException e) {
            return false;
        }
    }

    private static ExtractResult extractArchive(File archive, File extractDir) throws IOException {
        ExtractResult result = new ExtractResult();
        Set<String> seenJars = new HashSet<>();
        Set<String> seenDynamx = new HashSet<>();
        int entries = 0;
        long totalBytes = 0;
        File extractDynamxRoot = new File(extractDir, "DynamX");

        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(new FileInputStream(archive)))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ENTRIES) {
                    throw new ModsException("mods.zip contient trop de fichiers.");
                }
                String rawName = entry.getName() == null ? "" : entry.getName();
                String name = rawName.replace('\\', '/');
                boolean isDirectory = name.endsWith("/");
                String safeName = isDirectory ? name.substring(0, name.length() - 1) : name;
                if (safeName.isEmpty() || safeName.startsWith("/") || safeName.matches("^[A-Za-z]:.*")) {
                    throw new ModsException("Chemin dangereux dans mods.zip : " + rawName);
                }
                String[] segments = safeName.split("/", -1);
                for (String segment : segments) {
                    if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                        throw new ModsException("Chemin dangereux dans mods.zip : " + rawName);
                    }
                }
                if (isDirectory) {
                    zip.closeEntry();
                    continue;
                }

                boolean isDynamx = segments[0].equalsIgnoreCase("dynamx");
                boolean isModsPrefix = segments[0].equalsIgnoreCase("mods");
                int start = (isDynamx || isModsPrefix) ? 1 : 0;
                if (segments.length <= start) {
                    throw new ModsException("Chemin invalide dans mods.zip : " + rawName);
                }
                String[] normalized = Arrays.copyOfRange(segments, start, segments.length);

                if (isDynamx) {
                    for (String segment : normalized) {
                        if (hasInvalidSegmentChars(segment)) {
                            throw new ModsException("Chemin invalide dans le dossier DynamX : " + safeName);
                        }
                    }
                    String relativePath = joinSegments(normalized);
                    String key = relativePath.toLowerCase(Locale.US);
                    if (!seenDynamx.add(key)) {
                        throw new ModsException("Chemin dupliqué dans le dossier DynamX : " + relativePath);
                    }
                    String rootPath = extractDynamxRoot.getCanonicalPath() + File.separator;
                    File target = new File(extractDynamxRoot, relativePath);
                    if (!target.getCanonicalPath().startsWith(rootPath)) {
                        throw new ModsException("Chemin dangereux dans mods.zip : " + rawName);
                    }
                    File parent = target.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw new ModsException("Impossible de préparer le dossier DynamX.");
                    }
                    long allowed = Math.min(MAX_MOD_BYTES, MAX_TOTAL_BYTES - totalBytes);
                    if (allowed <= 0) throw new ModsException("Le pack mods.zip dépasse les limites autorisées.");
                    String limitMessage = MAX_TOTAL_BYTES - totalBytes <= MAX_MOD_BYTES
                            ? "Le pack mods.zip dépasse les limites autorisées."
                            : "Le fichier DynamX " + relativePath + " dépasse la taille autorisée.";
                    totalBytes += copyLimited(zip, target, allowed, limitMessage);
                    result.dynamx.add(relativePath);
                    zip.closeEntry();
                    continue;
                }

                String last = normalized[normalized.length - 1];
                if (!last.toLowerCase(Locale.US).endsWith(".jar")) {
                    zip.closeEntry();
                    continue;
                }
                if (normalized.length != 1) {
                    throw new ModsException("Les fichiers .jar doivent être à la racine du dossier mods dans mods.zip.");
                }
                String filename = normalized[0];
                String key = filename.toLowerCase(Locale.US);
                if (!isSafeModName(filename) || !seenJars.add(key)) {
                    throw new ModsException("Nom de mod invalide ou dupliqué dans mods.zip : " + filename);
                }
                if (result.jars.size() >= MAX_MODS) {
                    throw new ModsException("Le pack mods.zip dépasse les limites autorisées.");
                }
                long allowed = Math.min(MAX_MOD_BYTES, MAX_TOTAL_BYTES - totalBytes);
                if (allowed <= 0) throw new ModsException("Le pack mods.zip dépasse les limites autorisées.");
                String limitMessage = MAX_TOTAL_BYTES - totalBytes <= MAX_MOD_BYTES
                        ? "Le pack mods.zip dépasse les limites autorisées."
                        : "Le mod " + filename + " dépasse la taille autorisée.";
                totalBytes += copyLimited(zip, new File(extractDir, filename), allowed, limitMessage);
                result.jars.add(filename);
                zip.closeEntry();
            }
        }

        if (result.jars.isEmpty()) {
            throw new ModsException("mods.zip ne contient aucun fichier .jar.");
        }
        return result;
    }

    private static long copyLimited(InputStream in, File target, long limit, String tooBigMessage) throws IOException {
        long total = 0;
        byte[] buffer = new byte[16384];
        try (FileOutputStream out = new FileOutputStream(target)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > limit) throw new ModsException(tooBigMessage);
                out.write(buffer, 0, read);
            }
        }
        return total;
    }

    private static void installFile(File source, File modsDir, String filename) throws IOException {
        File target = new File(modsDir, filename);
        File temp = new File(modsDir, "." + filename + "." + randomHex(6) + ".tmp");
        try {
            copyFile(source, temp);
            if (target.exists() && !target.delete()) {
                throw new IOException("Impossible de remplacer le mod " + filename + ".");
            }
            if (!temp.renameTo(target)) {
                throw new IOException("Impossible d'installer le mod " + filename + ".");
            }
        } finally {
            if (temp.exists()) temp.delete();
        }
    }

    private static void copyFile(File source, File target) throws IOException {
        byte[] buffer = new byte[16384];
        try (InputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(target)) {
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
    }

    private static String sha256(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[16384];
            try (InputStream in = new FileInputStream(file)) {
                int read;
                while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
            }
            return toHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 indisponible.");
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(Character.forDigit((value >> 4) & 0xf, 16));
            builder.append(Character.forDigit(value & 0xf, 16));
        }
        return builder.toString();
    }

    private static String readFileText(File file, int maxBytes) throws IOException {
        try (InputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) throw new IOException("Fichier trop grand.");
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static boolean isSafeModName(String name) {
        if (name == null || name.length() <= 4) return false;
        if (!name.toLowerCase(Locale.US).endsWith(".jar")) return false;
        if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) return false;
        if (name.equals(".") || name.equals("..")) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c <= 0x1f || c == '<' || c == '>' || c == ':' || c == '"' || c == '|' || c == '?' || c == '*') {
                return false;
            }
        }
        return true;
    }

    private static boolean hasInvalidSegmentChars(String segment) {
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (c <= 0x1f || c == '<' || c == '>' || c == ':' || c == '"' || c == '|' || c == '?' || c == '*') {
                return true;
            }
        }
        return false;
    }

    private static String joinSegments(String[] segments) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) builder.append('/');
            builder.append(segments[i]);
        }
        return builder.toString();
    }

    private static String randomHex(int bytes) {
        return UUID.randomUUID().toString().replace("-", "").substring(0, bytes * 2);
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursively(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
