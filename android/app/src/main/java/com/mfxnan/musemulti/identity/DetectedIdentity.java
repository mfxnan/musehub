package com.mfxnan.musemulti.identity;

import com.mfxnan.musemulti.proxy.Json;

import java.net.URI;
import java.util.Locale;
import java.util.Map;

/**
 * Hasil deteksi identitas akun Muse yang sedang login di satu profil
 * WebView: hanya nama tampilan, URL avatar https, dan (opsional) email
 * profil. Parser ini adalah garis pertahanan sisi Java: apa pun yang
 * dikirim JavaScript halaman divalidasi ketat di sini sebelum disimpan.
 * Token, cookie, kata sandi, dan isi percakapan tidak pernah diterima.
 */
public final class DetectedIdentity {

    public static final int MAX_NAME_LENGTH = 60;
    public static final int MAX_AVATAR_LENGTH = 500;
    public static final int MAX_EMAIL_LENGTH = 120;
    /** Payload bridge yang lebih besar dari ini ditolak mentah-mentah. */
    public static final int MAX_PAYLOAD_LENGTH = 4096;

    public final String name;
    public final String avatarUrl;
    public final String email;

    public DetectedIdentity(String name, String avatarUrl, String email) {
        this.name = name == null ? "" : name;
        this.avatarUrl = avatarUrl == null ? "" : avatarUrl;
        this.email = email == null ? "" : email;
    }

    public boolean isEmpty() {
        return name.isEmpty() && avatarUrl.isEmpty() && email.isEmpty();
    }

    public boolean isComplete() {
        return !name.isEmpty() && !avatarUrl.isEmpty();
    }

    /**
     * Parse payload JSON dari bridge JS. Field tak dikenal diabaikan;
     * field yang tidak lolos validasi dibuang satu per satu (bukan
     * menggagalkan semuanya). Mengembalikan identitas kosong bila
     * payload tidak masuk akal.
     */
    public static DetectedIdentity parse(String json) {
        if (json == null || json.isEmpty() || json.length() > MAX_PAYLOAD_LENGTH) {
            return new DetectedIdentity("", "", "");
        }
        Map<String, Object> map;
        try {
            map = Json.parseObject(json);
        } catch (Exception e) {
            return new DetectedIdentity("", "", "");
        }
        return new DetectedIdentity(
                sanitizeName(Json.str(map, "name")),
                sanitizeAvatarUrl(Json.str(map, "avatar")),
                sanitizeEmail(Json.str(map, "email")));
    }

    /** Nama tampilan yang masuk akal, atau "" bila ditolak. */
    public static String sanitizeName(String raw) {
        if (raw == null) return "";
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r') {
                return "";
            }
        }
        String name = raw.replaceAll("\\s+", " ").trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) return "";
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isISOControl(c)) return "";
        }
        String lower = name.toLowerCase(Locale.US);
        // Label UI generik bukan nama orang.
        switch (lower) {
            case "muse":
            case "meta":
            case "profile":
            case "profil":
            case "account":
            case "akun":
            case "settings":
            case "pengaturan":
            case "log in":
            case "login":
            case "log out":
            case "logout":
            case "sign in":
            case "sign up":
            case "menu":
            case "home":
            case "beranda":
                return "";
            default:
                break;
        }
        // Nama tidak mengandung URL/email/penanda markup.
        if (lower.contains("://") || name.contains("@")
                || name.contains("<") || name.contains(">")) {
            return "";
        }
        // String panjang tanpa spasi berkarakter token (hex/base64)
        // hampir pasti token/id, bukan nama tampilan.
        if (name.length() > 32 && name.indexOf(' ') < 0
                && name.matches("[A-Za-z0-9+/=_\\-.]+")) {
            return "";
        }
        // Harus mengandung minimal satu huruf.
        boolean hasLetter = false;
        for (int i = 0; i < name.length(); i++) {
            if (Character.isLetter(name.charAt(i))) { hasLetter = true; break; }
        }
        return hasLetter ? name : "";
    }

    /** Hanya URL avatar https absolut yang diterima. */
    public static String sanitizeAvatarUrl(String raw) {
        if (raw == null) return "";
        String url = raw.trim();
        if (url.isEmpty() || url.length() > MAX_AVATAR_LENGTH) return "";
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (Character.isISOControl(c) || c == ' ' || c == '"' || c == '\'') {
                return "";
            }
        }
        try {
            URI uri = new URI(url);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return "";
            String host = uri.getHost();
            if (host == null || host.isEmpty() || !host.contains(".")) return "";
            if (uri.getUserInfo() != null) return "";
            return url;
        } catch (Exception e) {
            return "";
        }
    }

    /** Email profil sederhana untuk fallback tampilan, atau "". */
    public static String sanitizeEmail(String raw) {
        if (raw == null) return "";
        String email = raw.trim().toLowerCase(Locale.US);
        if (email.isEmpty() || email.length() > MAX_EMAIL_LENGTH) return "";
        if (!email.matches("[a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,}")) {
            return "";
        }
        return email;
    }

    /** Host halaman yang boleh melaporkan identitas akun. */
    public static boolean isAllowedOrigin(String pageUrl) {
        if (pageUrl == null) return false;
        try {
            URI uri = new URI(pageUrl);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.US);
            return host.equals("muse.ai") || host.endsWith(".muse.ai")
                    || host.equals("meta.com") || host.endsWith(".meta.com")
                    || host.equals("meta.ai") || host.endsWith(".meta.ai")
                    || host.equals("facebook.com") || host.endsWith(".facebook.com");
        } catch (Exception e) {
            return false;
        }
    }
}
