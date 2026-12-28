package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.mfxnan.musemulti.proxy.ProxyConfig;
import com.mfxnan.musemulti.proxy.ProxyLinkParser;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

public class ProxyLinkParserTest {

    private static final String UUID = "11111111-2222-3333-4444-555555555555";

    private static String vmessLink(String json) {
        return "vmess://" + Base64.getEncoder()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void parseVmessWsTls() throws Exception {
        String link = vmessLink("{"
                + "\"v\":\"2\",\"ps\":\"Server SG\",\"add\":\"sg.example.com\","
                + "\"port\":\"443\",\"id\":\"" + UUID + "\",\"aid\":\"0\","
                + "\"scy\":\"auto\",\"net\":\"ws\",\"type\":\"none\","
                + "\"host\":\"cdn.example.com\",\"path\":\"/ws-path\","
                + "\"tls\":\"tls\",\"sni\":\"sg.example.com\",\"alpn\":\"h2,http/1.1\","
                + "\"fp\":\"chrome\"}");
        ProxyConfig c = ProxyLinkParser.parse(link);
        assertEquals("vmess", c.protocol);
        assertEquals("Server SG", c.name);
        assertEquals("sg.example.com", c.address);
        assertEquals(443, c.port);
        assertEquals(UUID, c.uuid);
        assertEquals("ws", c.transport);
        assertEquals("tls", c.security);
        assertEquals("cdn.example.com", c.host);
        assertEquals("/ws-path", c.path);
        assertEquals("sg.example.com", c.sni);
    }

    @Test
    public void parseVmessGrpcUsesPathAsServiceName() throws Exception {
        String link = vmessLink("{"
                + "\"ps\":\"grpc\",\"add\":\"a.example.com\",\"port\":8443,"
                + "\"id\":\"" + UUID + "\",\"net\":\"grpc\",\"path\":\"myservice\","
                + "\"tls\":\"tls\"}");
        ProxyConfig c = ProxyLinkParser.parse(link);
        assertEquals("grpc", c.transport);
        assertEquals("myservice", c.serviceName);
        assertEquals(8443, c.port);
    }

    @Test
    public void parseVlessReality() throws Exception {
        String link = "vless://" + UUID + "@id.example.com:443"
                + "?encryption=none&security=reality&sni=www.example.com"
                + "&fp=chrome&pbk=AbCdEfGhIjKlMnOpQrStUvWxYz0123456789abcd"
                + "&sid=0123abcd&spx=%2Fspider&type=tcp&flow=xtls-rprx-vision"
                + "#Server%20ID";
        ProxyConfig c = ProxyLinkParser.parse(link);
        assertEquals("vless", c.protocol);
        assertEquals("Server ID", c.name);
        assertEquals("id.example.com", c.address);
        assertEquals(443, c.port);
        assertEquals("reality", c.security);
        assertEquals("www.example.com", c.sni);
        assertEquals("AbCdEfGhIjKlMnOpQrStUvWxYz0123456789abcd", c.publicKey);
        assertEquals("0123abcd", c.shortId);
        assertEquals("/spider", c.spiderX);
        assertEquals("xtls-rprx-vision", c.flow);
    }

    @Test
    public void parseVlessWsTls() throws Exception {
        String link = "vless://" + UUID + "@ws.example.com:8443"
                + "?security=tls&sni=ws.example.com&type=ws"
                + "&host=cdn.example.com&path=%2Fabc&alpn=h2";
        ProxyConfig c = ProxyLinkParser.parse(link);
        assertEquals("ws", c.transport);
        assertEquals("tls", c.security);
        assertEquals("cdn.example.com", c.host);
        assertEquals("/abc", c.path);
        assertEquals("h2", c.alpn);
    }

    @Test
    public void parseVlessXhttpAndHttpupgradeAndKcp() throws Exception {
        ProxyConfig xhttp = ProxyLinkParser.parse("vless://" + UUID
                + "@x.example.com:443?security=tls&type=xhttp&path=%2Fx&host=h.example.com");
        assertEquals("xhttp", xhttp.transport);
        assertEquals("/x", xhttp.path);

        ProxyConfig upgrade = ProxyLinkParser.parse("vless://" + UUID
                + "@u.example.com:443?security=tls&type=httpupgrade&path=%2Fup");
        assertEquals("httpupgrade", upgrade.transport);

        ProxyConfig kcp = ProxyLinkParser.parse("vless://" + UUID
                + "@k.example.com:443?security=tls&type=kcp&headerType=srtp&path=seed123");
        assertEquals("kcp", kcp.transport);
        assertEquals("srtp", kcp.headerType);
        assertEquals("seed123", kcp.path);
    }

    @Test
    public void rejectVlessWithoutTls() {
        try {
            ProxyLinkParser.parse("vless://" + UUID
                    + "@plain.example.com:80?security=none&type=ws");
            fail("VLESS tanpa TLS harus ditolak");
        } catch (ProxyLinkParser.ParseException e) {
            assertTrue(e.getMessage().contains("tanpa TLS"));
        }
    }

    @Test
    public void rejectAllowInsecure() {
        try {
            ProxyLinkParser.parse("vless://" + UUID
                    + "@a.example.com:443?security=tls&allowInsecure=1");
            fail("allowInsecure harus ditolak");
        } catch (ProxyLinkParser.ParseException e) {
            assertTrue(e.getMessage().contains("allowInsecure"));
        }
    }

    @Test
    public void rejectRealityWithoutPublicKey() {
        try {
            ProxyLinkParser.parse("vless://" + UUID
                    + "@a.example.com:443?security=reality&sni=www.example.com");
            fail("REALITY tanpa pbk harus ditolak");
        } catch (ProxyLinkParser.ParseException e) {
            assertTrue(e.getMessage().contains("pbk"));
        }
    }

    @Test
    public void rejectBadUuidAndPort() {
        try {
            ProxyLinkParser.parse("vless://bukan-uuid@a.example.com:443?security=tls");
            fail("UUID invalid harus ditolak");
        } catch (ProxyLinkParser.ParseException e) {
            assertTrue(e.getMessage().contains("UUID"));
        }
        try {
            ProxyLinkParser.parse("vless://" + UUID + "@a.example.com:99999?security=tls");
            fail("Port invalid harus ditolak");
        } catch (ProxyLinkParser.ParseException e) {
            assertTrue(e.getMessage().contains("Port"));
        }
    }

    @Test
    public void rejectGarbage() {
        try {
            ProxyLinkParser.parse("https://example.com");
            fail("Tautan bukan proxy harus ditolak");
        } catch (ProxyLinkParser.ParseException expected) {
        }
        try {
            ProxyLinkParser.parse("vmess://!!!bukan-base64!!!");
            fail("VMess base64 rusak harus ditolak");
        } catch (ProxyLinkParser.ParseException expected) {
        }
    }

    @Test
    public void splitBulkLinks() {
        List<String> links = ProxyLinkParser.splitBulkLinks(
                "vless://" + UUID + "@a.example.com:443?security=tls#satu\n"
                        + "teks sampah\n"
                        + vmessLink("{\"add\":\"b.example.com\",\"port\":443,\"id\":\""
                        + UUID + "\"}") + "\n");
        assertEquals(2, links.size());
    }
}
