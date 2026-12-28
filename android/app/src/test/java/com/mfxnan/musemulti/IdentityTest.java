package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.mfxnan.musemulti.identity.AvatarCache;
import com.mfxnan.musemulti.identity.DetectedIdentity;
import com.mfxnan.musemulti.identity.IdentityDetector;
import com.mfxnan.musemulti.model.Account;
import com.mfxnan.musemulti.model.AccountOrder;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Deteksi identitas akun, prioritas nama, cache avatar, urutan sidebar. */
public class IdentityTest {

    @Test
    public void parseValidIdentity() {
        DetectedIdentity id = DetectedIdentity.parse(
                "{\"name\":\"Fattah Alghazi\","
                        + "\"avatar\":\"https://scontent.xx.fbcdn.net/v/pic.jpg\","
                        + "\"email\":\"Fattah@Example.COM\"}");
        assertEquals("Fattah Alghazi", id.name);
        assertEquals("https://scontent.xx.fbcdn.net/v/pic.jpg", id.avatarUrl);
        assertEquals("fattah@example.com", id.email);
        assertTrue(id.isComplete());
    }

    @Test
    public void parseRejectsTokenLikeAndGenericNames() {
        assertEquals("", DetectedIdentity.sanitizeName(
                "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9abcdef"));
        assertEquals("", DetectedIdentity.sanitizeName("Profile"));
        assertEquals("", DetectedIdentity.sanitizeName("Muse"));
        assertEquals("", DetectedIdentity.sanitizeName("nama@example.com"));
        assertEquals("", DetectedIdentity.sanitizeName("https://muse.ai/x"));
        assertEquals("", DetectedIdentity.sanitizeName("Baris\nBaru\u0001"));
        assertEquals("", DetectedIdentity.sanitizeName(
                "Nama Yang Sangat Panjang Sekali Melebihi Enam Puluh Karakter Pasti Ditolak"));
        assertEquals("Budi Santoso",
                DetectedIdentity.sanitizeName("  Budi   Santoso "));
    }

    @Test
    public void parseRejectsNonHttpsAvatar() {
        assertEquals("", DetectedIdentity.sanitizeAvatarUrl(
                "http://example.com/a.jpg"));
        assertEquals("", DetectedIdentity.sanitizeAvatarUrl(
                "data:image/png;base64,AAAA"));
        assertEquals("", DetectedIdentity.sanitizeAvatarUrl(
                "javascript:alert(1)"));
        assertEquals("", DetectedIdentity.sanitizeAvatarUrl(
                "https://user:pass@example.com/a.jpg"));
        assertEquals("https://example.com/a.jpg",
                DetectedIdentity.sanitizeAvatarUrl("https://example.com/a.jpg"));
    }

    @Test
    public void parseIgnoresUnknownAndSecretFields() {
        DetectedIdentity id = DetectedIdentity.parse(
                "{\"name\":\"Sari\",\"access_token\":\"rahasia\","
                        + "\"cookie\":\"session=abc\",\"avatar\":\"\"}");
        assertEquals("Sari", id.name);
        assertEquals("", id.avatarUrl);
        assertTrue(DetectedIdentity.parse("bukan json").isEmpty());
        assertTrue(DetectedIdentity.parse(null).isEmpty());
        StringBuilder big = new StringBuilder("{\"name\":\"");
        for (int i = 0; i < 5000; i++) big.append('a');
        big.append("\"}");
        assertTrue(DetectedIdentity.parse(big.toString()).isEmpty());
    }

    @Test
    public void allowedOriginOnlyMuseAndMeta() {
        assertTrue(DetectedIdentity.isAllowedOrigin("https://muse.ai/chat"));
        assertTrue(DetectedIdentity.isAllowedOrigin("https://auth.muse.ai/login"));
        assertTrue(DetectedIdentity.isAllowedOrigin("https://www.meta.com/"));
        assertTrue(DetectedIdentity.isAllowedOrigin("https://www.facebook.com/"));
        assertFalse(DetectedIdentity.isAllowedOrigin("https://evil.example.com/"));
        assertFalse(DetectedIdentity.isAllowedOrigin("https://muse.ai.evil.com/"));
        assertFalse(DetectedIdentity.isAllowedOrigin("http://muse.ai/"));
        assertFalse(DetectedIdentity.isAllowedOrigin(null));
    }

    @Test
    public void displayNamePriorityManualOverDetectedOverDefault() {
        Account a = new Account();
        a.name = "Akun 1";
        assertEquals("Akun 1", a.displayName());
        a.detectedName = "Nama Muse";
        assertEquals("Nama Muse", a.displayName());
        a.name = "Kerja";
        a.manualName = true;
        assertEquals("Kerja", a.displayName());
        // Kosongkan rename manual = kembali ke nama terdeteksi.
        a.manualName = false;
        assertEquals("Nama Muse", a.displayName());
        assertEquals("N", a.initial());
    }

    @Test
    public void accountJsonRoundTripIdentityFields() {
        Account a = new Account();
        a.name = "Akun 2";
        a.detectedName = "Dewi";
        a.detectedAvatarUrl = "https://example.com/d.jpg";
        a.detectedEmail = "dewi@example.com";
        a.manualName = true;
        Account back = Account.fromJson(a.toJson());
        assertEquals("Dewi", back.detectedName);
        assertEquals("https://example.com/d.jpg", back.detectedAvatarUrl);
        assertEquals("dewi@example.com", back.detectedEmail);
        assertTrue(back.manualName);
        // Data lama tanpa field identitas tetap terbaca.
        Account old = Account.fromJson(
                com.mfxnan.musemulti.proxy.Json.obj("id", "x", "name", "Akun 1"));
        assertEquals("", old.detectedName);
        assertFalse(old.manualName);
        assertEquals("Akun 1", old.displayName());
    }

    @Test
    public void avatarCacheMappingIsPerAccountAndSafe() {
        File filesDir = new File("/tmp/files");
        File f1 = AvatarCache.fileFor(filesDir, "abc-123");
        File f2 = AvatarCache.fileFor(filesDir, "xyz-789");
        assertFalse(f1.getPath().equals(f2.getPath()));
        assertTrue(f1.getPath().contains("avatars"));
        // Id jahat tidak bisa keluar folder cache.
        File evil = AvatarCache.fileFor(filesDir, "../../etc/passwd");
        assertEquals(AvatarCache.dir(filesDir).getPath(),
                evil.getParentFile().getPath());
        assertFalse(AvatarCache.delete(filesDir, "tidak-ada"));
    }

    @Test
    public void avatarMagicBytes() {
        assertTrue(AvatarCache.looksLikeImage(
                new byte[]{(byte) 0xFF, (byte) 0xD8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}));
        assertTrue(AvatarCache.looksLikeImage(
                new byte[]{(byte) 0x89, 'P', 'N', 'G', 0, 0, 0, 0, 0, 0, 0, 0}));
        assertFalse(AvatarCache.looksLikeImage(
                "<html>error</html>".getBytes()));
        assertFalse(AvatarCache.looksLikeImage(null));
    }

    @Test
    public void detectorScriptNeverReturnsSecrets() {
        String script = IdentityDetector.SCRIPT;
        assertTrue(script.contains("__NEXT_DATA__"));
        assertTrue(script.contains("localStorage"));
        // Skrip tidak membaca cookie dan melewati kunci token/secret.
        assertFalse(script.contains("document.cookie"));
        assertTrue(script.contains("token"));
        assertTrue(script.contains(IdentityDetector.BRIDGE_NAME));
    }

    @Test
    public void detectorScriptCoversSpaProfileButton() {
        String script = IdentityDetector.SCRIPT;
        // Nama di tombol profil sidebar SPA (alt avatar kosong):
        // teks tombol + avatar kecil persegi + host fbcdn.
        assertTrue(script.contains("closest('button,a,"));
        assertTrue(script.contains("smallSquare"));
        assertTrue(script.contains("fbcdn"));
        assertTrue(script.contains("data-testid"));
        // Storage JSON semua kunci non-rahasia, bukan hanya user/profile.
        assertTrue(script.contains("__INITIAL_STATE__"));
        assertFalse(script.contains("document.cookie"));
    }

    @Test
    public void accountOrderMoveUpDownAndEdges() {
        Account a = new Account(); a.name = "A";
        Account b = new Account(); b.name = "B";
        Account c = new Account(); c.name = "C";
        List<Account> list = new ArrayList<>(Arrays.asList(a, b, c));
        assertFalse(AccountOrder.move(list, a, -1));
        assertTrue(AccountOrder.move(list, b, -1));
        assertEquals(Arrays.asList(b, a, c), list);
        assertTrue(AccountOrder.move(list, b, 1));
        assertEquals(Arrays.asList(a, b, c), list);
        assertFalse(AccountOrder.move(list, c, 1));
        assertTrue(AccountOrder.moveToEdge(list, c, true));
        assertEquals(Arrays.asList(c, a, b), list);
        assertTrue(AccountOrder.moveToEdge(list, c, false));
        assertEquals(Arrays.asList(a, b, c), list);
        assertFalse(AccountOrder.moveToEdge(list, c, false));
    }
}
