package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.mfxnan.musemulti.model.ProxyProfile;
import com.mfxnan.musemulti.proxy.ProxyStatus;

import org.junit.Test;

/** Indikator hijau/merah/kuning daftar proxy. */
public class ProxyStatusTest {

    private static ProxyProfile profile(long latencyMs, String reason) {
        ProxyProfile p = new ProxyProfile();
        p.name = "dummy";
        p.lastLatencyMs = latencyMs;
        p.lastTestReason = reason;
        return p;
    }

    @Test
    public void successIsGreenWithLatency() {
        ProxyStatus status = ProxyStatus.of(profile(1234, ""), false);
        assertEquals(ProxyStatus.Level.GREEN, status.level);
        assertEquals("1234 ms", status.text);
        assertEquals("🟢", status.dot());
    }

    @Test
    public void failureIsRedWithShortReason() {
        ProxyStatus status = ProxyStatus.of(
                profile(-2, "HTTP CONNECT ditolak proxy (status 407): "
                        + "autentikasi ditolak\nbaris kedua tidak ikut"), false);
        assertEquals(ProxyStatus.Level.RED, status.level);
        assertTrue(status.text, status.text.startsWith("gagal — HTTP CONNECT"));
        assertTrue(status.text, !status.text.contains("baris kedua"));
        assertEquals("🔴", status.dot());
    }

    @Test
    public void failureWithoutReasonIsRedGagal() {
        // data lama sebelum v1.2: gagal tanpa alasan tersimpan
        ProxyStatus status = ProxyStatus.of(profile(-2, ""), false);
        assertEquals(ProxyStatus.Level.RED, status.level);
        assertEquals("gagal", status.text);
    }

    @Test
    public void untestedIsYellow() {
        ProxyStatus status = ProxyStatus.of(profile(-1, ""), false);
        assertEquals(ProxyStatus.Level.YELLOW, status.level);
        assertEquals("belum dites", status.text);
        assertEquals("🟡", status.dot());
    }

    @Test
    public void testingIsYellowRegardlessOfLastResult() {
        assertEquals(ProxyStatus.Level.YELLOW,
                ProxyStatus.of(profile(100, ""), true).level);
        assertEquals("mengetes…", ProxyStatus.of(profile(-2, "x"), true).text);
    }

    @Test
    public void longReasonIsTruncated() {
        StringBuilder reason = new StringBuilder();
        for (int i = 0; i < 200; i++) reason.append('a');
        ProxyStatus status = ProxyStatus.of(profile(-2, reason.toString()), false);
        assertTrue(status.text.length() <= 80);
        assertTrue(status.text.endsWith("…"));
    }
}
