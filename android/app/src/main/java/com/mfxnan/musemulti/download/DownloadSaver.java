package com.mfxnan.musemulti.download;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Menyimpan unduhan ke Galeri (album MuseHub) untuk gambar/video dan
 * folder Download/MuseHub untuk berkas lain, lewat MediaStore.
 */
public final class DownloadSaver {

    private DownloadSaver() {}

    public static boolean isImage(String mime) {
        return mime != null && mime.toLowerCase(Locale.US).startsWith("image/");
    }

    public static boolean isVideo(String mime) {
        return mime != null && mime.toLowerCase(Locale.US).startsWith("video/");
    }

    public static String guessMime(String fileName, String fallback) {
        if (fallback != null && !fallback.isEmpty()
                && !"application/octet-stream".equals(fallback)) {
            return fallback;
        }
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.US);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".mp4")) return "video/mp4";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".mov")) return "video/quicktime";
        if (lower.endsWith(".pdf")) return "application/pdf";
        return fallback == null || fallback.isEmpty() ? "application/octet-stream" : fallback;
    }

    public static String sanitizeFileName(String name) {
        String clean = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (clean.isEmpty() || ".".equals(clean) || "..".equals(clean)) {
            clean = "unduhan-" + System.currentTimeMillis();
        }
        return clean;
    }

    /**
     * Simpan stream ke MediaStore. Mengembalikan Uri hasil, atau null gagal.
     * Harus dipanggil dari thread latar.
     */
    public static Uri save(Context context, InputStream input, String fileName, String mime)
            throws IOException {
        String safeName = sanitizeFileName(fileName);
        String safeMime = guessMime(safeName, mime);

        if (Build.VERSION.SDK_INT >= 29) {
            Uri collection;
            String relativePath;
            if (isImage(safeMime)) {
                collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                relativePath = Environment.DIRECTORY_PICTURES + "/MuseHub";
            } else if (isVideo(safeMime)) {
                collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                relativePath = Environment.DIRECTORY_MOVIES + "/MuseHub";
            } else {
                collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                relativePath = Environment.DIRECTORY_DOWNLOADS + "/MuseHub";
            }
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, safeName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, safeMime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = context.getContentResolver().insert(collection, values);
            if (uri == null) throw new IOException("MediaStore menolak berkas");
            try (OutputStream out = context.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("Tidak bisa membuka tujuan simpan");
                copy(input, out);
            }
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            context.getContentResolver().update(uri, values, null, null);
            return uri;
        }

        // Android 8-9: folder khusus aplikasi (tanpa izin storage tambahan).
        File dir = new File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "MuseHub");
        if (!dir.exists()) dir.mkdirs();
        File file = new File(dir, safeName);
        try (OutputStream out = new FileOutputStream(file)) {
            copy(input, out);
        }
        return Uri.fromFile(file);
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[32 * 1024];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        out.flush();
    }
}
