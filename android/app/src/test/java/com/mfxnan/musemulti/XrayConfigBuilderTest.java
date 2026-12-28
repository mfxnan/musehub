package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.mfxnan.musemulti.proxy.Json;
import com.mfxnan.musemulti.proxy.ProxyConfig;
import com.mfxnan.musemulti.proxy.ProxyLinkParser;
import com.mfxnan.musemulti.proxy.XrayConfigBuilder;
import com.mfxnan.musemulti.security.BackupCrypto;

import org.junit.Test;

import java.util.List;
import java.util.Map;

public class XrayConfigBuilderTest {

    private static final String UUID = "11111111-2222-3333-4444-555555555555";

    @SuppressWarnings("unchecked")
    private static Map<String, Object> outbound(String configJson) {
        Map<String, Object> root = Json.parseObject(configJson);
        List<Object> outbounds = (List<Object>) root.get("outbounds");
        return (Map<String, Object>) outbounds.get(0);
    }

    @Test
    public void vlessRealityConfig() throws Exception {
        ProxyConfig c = ProxyLinkParser.parse("vless://" + UUID
                + "@id.example.com:443?encryption=none&security=reality"
                + "&sni=www.example.com&fp=chrome&pbk=PUBKEY&sid=ab12"
                + "&type=tcp&flow=xtls-rprx-vision#ID");
        String json = XrayConfigBuilder.build(c, 10808);
        Map<String, Object> root = Json.parseObject(json);

        @SuppressWarnings("unchecked")
        List<Object> inbounds = (List<Object>) root.get("inbounds");
        @SuppressWarnings("unchecked")
        Map<String, Object> inbound = (Map<String, Object>) inbounds.get(0);
        assertEquals("socks", inbound.get("protocol"));
        assertEquals("127.0.0.1", inbound.get("listen"));
        assertEquals(10808, ((Number) inbound.get("port")).intValue());

        Map<String, Object> out = outbound(json);
        assertEquals("vless", out.get("protocol"));
        @SuppressWarnings("unchecked")
        Map<String, Object> stream = (Map<String, Object>) out.get("streamSettings");
        assertEquals("reality", stream.get("security"));
        @SuppressWarnings("unchecked")
        Map<String, Object> reality = (Map<String, Object>) stream.get("realitySettings");
        assertEquals("PUBKEY", reality.get("publicKey"));
        assertEquals("ab12", reality.get("shortId"));
        assertEquals("www.example.com", reality.get("serverName"));
        assertFalse(json.contains("allowInsecure\":true"));
    }

    @Test
    public void vmessWsTlsConfig() throws Exception {
        ProxyConfig c = new ProxyConfig();
        c.protocol = "vmess";
        c.address = "sg.example.com";
        c.port = 443;
        c.uuid = UUID;
        c.cipher = "auto";
        c.transport = "ws";
        c.host = "cdn.example.com";
        c.path = "/ws";
        c.security = "tls";
        c.sni = "sg.example.com";
        c.alpn = "h2,http/1.1";
        String json = XrayConfigBuilder.build(c, 10809);
        Map<String, Object> out = outbound(json);
        assertEquals("vmess", out.get("protocol"));
        @SuppressWarnings("unchecked")
        Map<String, Object> stream = (Map<String, Object>) out.get("streamSettings");
        @SuppressWarnings("unchecked")
        Map<String, Object> ws = (Map<String, Object>) stream.get("wsSettings");
        assertEquals("/ws", ws.get("path"));
        @SuppressWarnings("unchecked")
        Map<String, Object> tls = (Map<String, Object>) stream.get("tlsSettings");
        assertEquals("sg.example.com", tls.get("serverName"));
        assertEquals(Boolean.FALSE, tls.get("allowInsecure"));
        @SuppressWarnings("unchecked")
        List<Object> alpn = (List<Object>) tls.get("alpn");
        assertEquals(2, alpn.size());
    }

    @Test
    public void grpcAndXhttpSettings() throws Exception {
        ProxyConfig grpc = ProxyLinkParser.parse("vless://" + UUID
                + "@g.example.com:443?security=tls&type=grpc&serviceName=svc");
        String grpcJson = XrayConfigBuilder.build(grpc, 10810);
        assertTrue(grpcJson.contains("\"grpcSettings\""));
        assertTrue(grpcJson.contains("\"serviceName\":\"svc\""));

        ProxyConfig xhttp = ProxyLinkParser.parse("vless://" + UUID
                + "@x.example.com:443?security=tls&type=xhttp&path=%2Fx&host=h.example.com");
        String xhttpJson = XrayConfigBuilder.build(xhttp, 10811);
        assertTrue(xhttpJson.contains("\"xhttpSettings\""));
    }

    @Test
    public void backupCryptoRoundTrip() throws Exception {
        String plain = "{\"accounts\":[{\"name\":\"Kerja\"}]}";
        String encrypted = BackupCrypto.encrypt(plain, "kata-sandi-kuat".toCharArray());
        assertFalse(encrypted.contains("Kerja"));
        assertEquals(plain, BackupCrypto.decrypt(encrypted, "kata-sandi-kuat".toCharArray()));
        try {
            BackupCrypto.decrypt(encrypted, "salah".toCharArray());
            throw new AssertionError("kata sandi salah harus gagal");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Kata sandi salah"));
        }
    }

    @Test
    public void pinHashVerify() {
        String hash = BackupCrypto.hashPin("123456");
        assertTrue(BackupCrypto.verifyPin("123456", hash));
        assertFalse(BackupCrypto.verifyPin("000000", hash));
        assertFalse(BackupCrypto.verifyPin("123456", "rusak"));
    }
}
