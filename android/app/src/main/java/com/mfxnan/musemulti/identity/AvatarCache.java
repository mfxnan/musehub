package com.mfxnan.musemulti.identity;

import java.io.File;

/**
 * Pemetaan berkas cache avatar per akun di penyimpanan internal.
 * Satu berkas per id akun; id disanitasi agar tidak bisa keluar folder.
 */
public final class AvatarCache {

    public static final String DIR_NAME = "avatars";
    /** Batas ukuran unduhan avatar; di atas ini dianggap bukan avatar. */
    public static final int MAX_AVATAR_BYTES = 512 * 1024;

    private AvatarCache() {}

    public static File dir(File filesDir) {
        return new File(filesDir, DIR_NAME);
    }

    public static File fileFor(File filesDir, String accountId) {
        return new File(dir(filesDir), safeName(accountId) + ".img");
    }

    public static String safeName(String accountId) {
        if (accountId == null) return "unknown";
        String safe = accountId.replaceAll("[^A-Za-z0-9_-]", "_");
        return safe.isEmpty() ? "unknown" : safe;
    }

    /** Hapus cache avatar satu akun; true bila berkas memang ada. */
    public static boolean delete(File filesDir, String accountId) {
        File file = fileFor(filesDir, accountId);
        return file.isFile() && file.delete();
    }

    /** Cek magic bytes gambar umum (JPEG/PNG/WebP/GIF). */
    public static boolean looksLikeImage(byte[] data) {
        if (data == null || data.length < 12) return false;
        // JPEG
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) return true;
        // PNG
        if ((data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N'
                && data[3] == 'G') return true;
        // GIF
        if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F') return true;
        // WebP: RIFF....WEBP
        return data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B'
                && data[11] == 'P';
    }
}
