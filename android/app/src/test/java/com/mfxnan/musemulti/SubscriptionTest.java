package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.mfxnan.musemulti.proxy.ProxyConfig;
import com.mfxnan.musemulti.proxy.ProxyLinkParser;
import com.mfxnan.musemulti.proxy.SubscriptionDecoder;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Dekode subscription base64/teks biasa, data dummy lokal tanpa jaringan. */
public class SubscriptionTest {

    private static final String VLESS =
            "vless://12345678-1234-1234-1234-123456789abc@203.0.113.20:443"
                    + "?security=tls&type=tcp&sni=example.test#DummyVless";
    private static final String HTTP =
            "http://dummyuser:dummypass123@203.0.113.10:8080";
    private static final String SOCKS =
            "socks5://dummyuser:dummypass123@203.0.113.11:1080";
    private static final String FOUR_COLUMN =
            "203.0.113.12:8080:dummyuser:dummypass123";

    private static String mixedContent() {
        return VLESS + "\n" + HTTP + "\n" + SOCKS + "\n"
                + "baris sampah yang harus dilewati\n" + FOUR_COLUMN + "\n";
    }

    @Test
    public void plainTextSubscription() throws Exception {
        List<String> links = SubscriptionDecoder.extractLinks(mixedContent());
        assertEquals(4, links.size());
        assertEquals(VLESS, links.get(0));
        for (String link : links) {
            ProxyConfig parsed = ProxyLinkParser.parse(link);
            assertTrue(parsed.port > 0);
        }
    }

    @Test
    public void base64Subscription() throws Exception {
        String encoded = Base64.getEncoder().encodeToString(
                mixedContent().getBytes(StandardCharsets.UTF_8));
        List<String> links = SubscriptionDecoder.extractLinks(encoded);
        assertEquals(4, links.size());
        assertEquals("vless", ProxyLinkParser.parse(links.get(0)).protocol);
        assertEquals("http", ProxyLinkParser.parse(links.get(1)).protocol);
        assertEquals("socks", ProxyLinkParser.parse(links.get(2)).protocol);
    }

    @Test
    public void base64UrlSafeWrappedWithoutPadding() {
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(
                mixedContent().getBytes(StandardCharsets.UTF_8));
        // potong per 24 karakter seperti subscription yang ter-wrap
        StringBuilder wrapped = new StringBuilder();
        for (int i = 0; i < encoded.length(); i += 24) {
            wrapped.append(encoded, i, Math.min(i + 24, encoded.length()))
                    .append('\n');
        }
        List<String> links = SubscriptionDecoder.extractLinks(wrapped.toString());
        assertEquals(4, links.size());
    }

    @Test
    public void doubleBase64Subscription() {
        String once = Base64.getEncoder().encodeToString(
                mixedContent().getBytes(StandardCharsets.UTF_8));
        String twice = Base64.getEncoder().encodeToString(
                once.getBytes(StandardCharsets.UTF_8));
        assertEquals(4, SubscriptionDecoder.extractLinks(twice).size());
    }

    @Test
    public void garbageContentYieldsNoLinks() {
        assertTrue(SubscriptionDecoder.extractLinks("").isEmpty());
        assertTrue(SubscriptionDecoder.extractLinks(null).isEmpty());
        assertTrue(SubscriptionDecoder.extractLinks(
                "ini bukan subscription sama sekali!!!").isEmpty());
        String encodedGarbage = Base64.getEncoder().encodeToString(
                "halo dunia tanpa tautan".getBytes(StandardCharsets.UTF_8));
        assertTrue(SubscriptionDecoder.extractLinks(encodedGarbage).isEmpty());
    }

    @Test
    public void duplicatesCollapseByCanonicalLink() throws Exception {
        String content = HTTP + "\n" + HTTP + "\n"
                + "203.0.113.10:8080:dummyuser:dummypass123\n";
        String encoded = Base64.getEncoder().encodeToString(
                content.getBytes(StandardCharsets.UTF_8));
        List<String> links = SubscriptionDecoder.extractLinks(encoded);
        assertEquals(3, links.size());
        Set<String> canonical = new HashSet<>();
        for (String link : links) {
            canonical.add(ProxyLinkParser.canonicalLink(
                    ProxyLinkParser.parse(link), link));
        }
        // bentuk http:// dan empat-kolom yang sama = satu profil
        assertEquals(1, canonical.size());
    }

    @Test
    public void onlyHttpsSubscriptionUrlsAccepted() {
        assertTrue(SubscriptionDecoder.isHttpsUrl(
                "https://provider.example/sub?token=dummy"));
        assertFalse(SubscriptionDecoder.isHttpsUrl(
                "http://provider.example/sub?token=dummy"));
        assertFalse(SubscriptionDecoder.isHttpsUrl("bukan url"));
        assertFalse(SubscriptionDecoder.isHttpsUrl(""));
        assertFalse(SubscriptionDecoder.isHttpsUrl(null));
        assertFalse(SubscriptionDecoder.isHttpsUrl("https:///tanpa-host"));
    }
}
