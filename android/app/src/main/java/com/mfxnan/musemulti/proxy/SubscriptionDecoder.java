package com.mfxnan.musemulti.proxy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Dekode isi subscription proxy: format umum adalah seluruh isi berupa
 * base64 dari daftar tautan (satu per baris), sebagian penyedia memberi
 * teks biasa. Murni Java agar bisa diuji lokal tanpa jaringan.
 *
 * URL subscription sendiri tidak pernah ditangani di sini — pemanggil
 * mengunduhnya sekali, tidak menyimpannya, dan tidak menampilkannya lagi
 * karena URL itu biasanya mengandung token.
 */
public final class SubscriptionDecoder {

    private SubscriptionDecoder() {}

    /** Hanya URL https dengan host yang diterima untuk subscription. */
    public static boolean isHttpsUrl(String text) {
        if (text == null) return false;
        try {
            URI uri = new URI(text.trim());
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null && !uri.getHost().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Ambil tautan proxy dari isi subscription (teks biasa atau base64).
     * Baris yang tidak dikenali dilewati; hasil kosong berarti isi tidak
     * memuat tautan vmess/vless/http/socks5/empat-kolom yang dikenali.
     */
    public static List<String> extractLinks(String content) {
        if (content == null || content.trim().isEmpty()) return new ArrayList<>();
        List<String> direct = ProxyLinkParser.splitBulkLinks(content);
        if (!direct.isEmpty()) return direct;

        String decoded = tryDecodeBase64(content);
        if (decoded == null) return new ArrayList<>();
        List<String> fromBase64 = ProxyLinkParser.splitBulkLinks(decoded);
        if (!fromBase64.isEmpty()) return fromBase64;

        // Sebagian subscription membungkus base64 dua lapis.
        String decodedTwice = tryDecodeBase64(decoded);
        if (decodedTwice == null) return new ArrayList<>();
        return ProxyLinkParser.splitBulkLinks(decodedTwice);
    }

    /**
     * Dekode base64 (standar atau URL-safe, padding boleh hilang, boleh
     * terpotong per baris). Mengembalikan null bila isinya bukan base64
     * yang masuk akal.
     */
    static String tryDecodeBase64(String content) {
        String compact = content.replaceAll("\\s+", "");
        if (compact.length() < 8) return null;
        for (int i = 0; i < compact.length(); i++) {
            char c = compact.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '+' || c == '/'
                    || c == '-' || c == '_' || c == '=';
            if (!ok) return null;
        }
        String normalized = compact.replace('-', '+').replace('_', '/');
        int remainder = normalized.length() % 4;
        if (remainder == 1) return null; // panjang base64 tidak mungkin
        if (remainder > 0) {
            StringBuilder padded = new StringBuilder(normalized);
            for (int i = remainder; i < 4; i++) padded.append('=');
            normalized = padded.toString();
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(normalized);
            String text = new String(bytes, StandardCharsets.UTF_8);
            // Hasil dekode yang sah harus teks yang bisa dicetak.
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c < 0x09 || (c > 0x0D && c < 0x20)) return null;
            }
            return text;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
