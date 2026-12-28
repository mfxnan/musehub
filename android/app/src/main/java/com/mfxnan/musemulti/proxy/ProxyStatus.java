package com.mfxnan.musemulti.proxy;

import com.mfxnan.musemulti.model.ProxyProfile;

/**
 * Pemetaan hasil tes terakhir profil ke indikator status berwarna.
 * Selalu disertai teks (bukan warna saja) untuk aksesibilitas:
 * hijau = tes terakhir sukses (+latensi), merah = gagal (+alasan
 * singkat), kuning = belum dites atau sedang dites.
 */
public final class ProxyStatus {

    public enum Level { GREEN, RED, YELLOW }

    public final Level level;
    public final String text;

    private ProxyStatus(Level level, String text) {
        this.level = level;
        this.text = text;
    }

    public static ProxyStatus of(ProxyProfile profile, boolean testing) {
        if (testing) return new ProxyStatus(Level.YELLOW, "mengetes…");
        if (profile.lastLatencyMs > 0) {
            return new ProxyStatus(Level.GREEN, profile.lastLatencyMs + " ms");
        }
        if (profile.lastLatencyMs == -2) {
            String reason = shortReason(profile.lastTestReason);
            return new ProxyStatus(Level.RED,
                    reason.isEmpty() ? "gagal" : "gagal — " + reason);
        }
        return new ProxyStatus(Level.YELLOW, "belum dites");
    }

    /** Lingkaran berwarna untuk daftar teks polos (pemilih proxy akun). */
    public String dot() {
        switch (level) {
            case GREEN: return "🟢";
            case RED: return "🔴";
            case YELLOW:
            default: return "🟡";
        }
    }

    /** Warna ARGB titik indikator di daftar proxy. */
    public int colorArgb() {
        switch (level) {
            case GREEN: return 0xFF2E9E4F;
            case RED: return 0xFFD32F2F;
            case YELLOW:
            default: return 0xFFE0A800;
        }
    }

    /** Alasan satu baris pendek untuk daftar; detail penuh ada di hasil tes. */
    static String shortReason(String reason) {
        if (reason == null) return "";
        String first = reason.trim();
        int newline = first.indexOf('\n');
        if (newline >= 0) first = first.substring(0, newline).trim();
        if (first.length() > 70) first = first.substring(0, 67).trim() + "…";
        return first;
    }
}
