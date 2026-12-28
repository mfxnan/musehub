package com.mfxnan.musemulti.security;

import com.mfxnan.musemulti.proxy.Json;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Enkripsi file backup dengan kata sandi user: PBKDF2-HMAC-SHA256
 * (120.000 iterasi) + AES-256-GCM. Format file adalah JSON berisi
 * salt/iv/ciphertext base64. Murni Java, bisa diuji di JVM.
 */
public final class BackupCrypto {

    private static final int ITERATIONS = 120_000;
    private static final String FORMAT = "musemulti-backup-v1";

    private BackupCrypto() {}

    public static String encrypt(String plaintext, char[] password) throws Exception {
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        SecureRandom random = new SecureRandom();
        random.nextBytes(salt);
        random.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), new GCMParameterSpec(128, iv));
        byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return Json.write(Json.obj(
                "format", FORMAT,
                "kdf", "PBKDF2WithHmacSHA256",
                "iterations", ITERATIONS,
                "salt", Base64.getEncoder().encodeToString(salt),
                "iv", Base64.getEncoder().encodeToString(iv),
                "data", Base64.getEncoder().encodeToString(ct)));
    }

    public static String decrypt(String fileText, char[] password) throws Exception {
        Map<String, Object> m;
        try {
            m = Json.parseObject(fileText);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("File bukan backup MuseHub yang valid.");
        }
        if (!FORMAT.equals(Json.str(m, "format"))) {
            throw new IllegalArgumentException("File bukan backup MuseHub yang valid.");
        }
        byte[] salt = Base64.getDecoder().decode(Json.str(m, "salt"));
        byte[] iv = Base64.getDecoder().decode(Json.str(m, "iv"));
        byte[] ct = Base64.getDecoder().decode(Json.str(m, "data"));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), new GCMParameterSpec(128, iv));
        try {
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalArgumentException("Kata sandi salah atau file backup rusak.");
        }
    }

    private static SecretKeySpec deriveKey(char[] password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 256);
        byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded();
        return new SecretKeySpec(key, "AES");
    }

    // ---------- hash PIN (PBKDF2 + salt, disimpan sebagai teks) ----------

    public static String hashPin(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] hash = pbkdf2(pin.toCharArray(), salt, ITERATIONS);
        return "pbkdf2$" + ITERATIONS + "$"
                + Base64.getEncoder().encodeToString(salt) + "$"
                + Base64.getEncoder().encodeToString(hash);
    }

    public static boolean verifyPin(String pin, String stored) {
        if (pin == null || stored == null) return false;
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !"pbkdf2".equals(parts[0])) return false;
        try {
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            byte[] actual = pbkdf2(pin.toCharArray(), salt, iterations);
            int diff = expected.length ^ actual.length;
            for (int i = 0; i < Math.min(expected.length, actual.length); i++) {
                diff |= expected[i] ^ actual[i];
            }
            return diff == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] pbkdf2(char[] password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 tidak tersedia", e);
        }
    }
}
