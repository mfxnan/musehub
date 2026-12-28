package com.mfxnan.musemulti.identity;

import java.net.URI;
import java.util.Locale;

/**
 * Mendeteksi halaman login Muse dari URL, untuk menampilkan tombol
 * "Isi otomatis" (autofill resmi Android) hanya di halaman tempat
 * Muse meminta akun/email atau kata sandi. Logika murni tanpa
 * Android agar bisa diuji di JVM. Tidak membaca isi halaman/kredensial.
 */
public final class LoginPageDetector {

    private LoginPageDetector() {
    }

    public static boolean isLoginPage(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (Exception e) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) return false;
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase(Locale.US);

        // Domain auth Muse: seluruh halamannya adalah alur login,
        // termasuk langkah meminta kata sandi.
        if (host.equals("auth.muse.ai")) return true;

        if (!host.equals("muse.ai") && !host.equals("www.muse.ai")) {
            return false;
        }
        String path = uri.getPath();
        if (path == null) return false;
        path = path.toLowerCase(Locale.US);
        return containsSegment(path, "login")
                || containsSegment(path, "signin")
                || containsSegment(path, "sign-in")
                || containsSegment(path, "auth");
    }

    private static boolean containsSegment(String path, String segment) {
        for (String part : path.split("/")) {
            if (part.equals(segment)) return true;
        }
        return false;
    }
}
