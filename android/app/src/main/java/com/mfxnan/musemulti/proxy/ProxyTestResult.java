package com.mfxnan.musemulti.proxy;

/**
 * Hasil terstruktur uji satu profil proxy: sukses + latensi, atau alasan
 * gagal yang spesifik dan aman ditampilkan (tidak pernah memuat kata sandi).
 */
public final class ProxyTestResult {
    public final boolean success;
    public final long latencyMs;   // hanya bermakna bila success
    public final String reason;    // kosong bila success

    private ProxyTestResult(boolean success, long latencyMs, String reason) {
        this.success = success;
        this.latencyMs = latencyMs;
        this.reason = reason == null ? "" : reason;
    }

    public static ProxyTestResult ok(long latencyMs) {
        return new ProxyTestResult(true, Math.max(0, latencyMs), "");
    }

    public static ProxyTestResult fail(String reason) {
        return new ProxyTestResult(false, -1,
                reason == null || reason.isEmpty() ? "gagal tersambung" : reason);
    }

    /** Satu baris untuk UI, mis. "1234 ms" atau "gagal — HTTP CONNECT 407 …". */
    public String describe() {
        return success ? latencyMs + " ms" : "gagal — " + reason;
    }
}
