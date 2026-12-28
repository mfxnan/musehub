package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.mfxnan.musemulti.proxy.Json;
import com.mfxnan.musemulti.proxy.ProxyConfig;
import com.mfxnan.musemulti.proxy.ProxyLinkParser;
import com.mfxnan.musemulti.proxy.XrayConfigBuilder;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Parser + outbound HTTP/SOCKS5 dan format empat kolom (dummy saja). */
public class HttpSocksProxyTest {

    private static final String UUID = "11111111-2222-3333-4444-555555555555";
    private static final String DUMMY_PASS = "dummy-pass-123";

    @SuppressWarnings("unchecked")
    private static Map<String, Object> outbound(String configJson) {
        Map<String, Object> root = Json.parseObject(configJson);
        List<Object> outbounds = (List<Object>) root.get("outbounds");
        return (Map<String, Object>) outbounds.get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstServer(Map<String, Object> outbound) {
        Map<String, Object> settings = (Map<String, Object>) outbound.get("settings");
        List<Object> servers = (List<Object>) settings.get("servers");
        return (Map<String, Object>) servers.get(0);
    }

    @Test
    public void parseFourColumnDefaultsToHttp() throws Exception {
        ProxyConfig c = ProxyLinkParser.parse(
                "203.0.113.10:8080:dummyuser:" + DUMMY_PASS);
        assertEquals("http", c.protocol);
        assertEquals("203.0.113.10", c.address);
        assertEquals(8080, c.port);
        assertEquals("dummyuser", c.username);
        assertEquals(DUMMY_PASS, c.password);
        assertEquals("HTTP 203.0.113.10:8080", c.name);
    }

    @Test
    public void parseFourColumnSocksChoiceAndHostname() throws Exception {
        ProxyConfig c = ProxyLinkParser.parse(
                "proxy.example.com:1080:dummyuser:" + DUMMY_PASS, "socks5");
        assertEquals("socks", c.protocol);
        assertEquals("proxy.example.com", c.address);
        assertEquals(1080, c.port);
        assertEquals("SOCKS proxy.example.com:1080", c.name);
    }

    @Test
    public void parseHttpAndSocksUrls() throws Exception {
        ProxyConfig http = ProxyLinkParser.parse(
                "http://dummyuser:" + DUMMY_PASS + "@198.51.100.7:3128#Webshare%20satu");
        assertEquals("http", http.protocol);
        assertEquals("198.51.100.7", http.address);
        assertEquals(3128, http.port);
        assertEquals("Webshare satu", http.name);

        ProxyConfig socks = ProxyLinkParser.parse(
                "socks5://dummyuser:" + DUMMY_PASS + "@socks.example.com:1080");
        assertEquals("socks", socks.protocol);
        assertEquals("socks.example.com", socks.address);

        ProxyConfig socksh = ProxyLinkParser.parse(
                "socks5h://dummyuser:" + DUMMY_PASS + "@socks.example.com:1081");
        assertEquals("socks", socksh.protocol);
        assertEquals(1081, socksh.port);
    }

    @Test
    public void parsePercentEncodedCredentials() throws Exception {
        ProxyConfig c = ProxyLinkParser.parse(
                "http://user%40dummy:p%40ss%3Aw%2Brd@proxy.example.com:8080");
        assertEquals("user@dummy", c.username);
        assertEquals("p@ss:w+rd", c.password);
        // Bentuk baku mengkode ulang sehingga parse ulang menghasilkan sama.
        ProxyConfig again = ProxyLinkParser.parse(
                ProxyLinkParser.canonicalLink(c, ""));
        assertEquals(c.username, again.username);
        assertEquals(c.password, again.password);
    }

    @Test
    public void canonicalFourColumnEqualsUrlFormForDedupe() throws Exception {
        ProxyConfig four = ProxyLinkParser.parse(
                "203.0.113.10:8080:dummyuser:" + DUMMY_PASS, "http");
        ProxyConfig url = ProxyLinkParser.parse(
                "http://dummyuser:" + DUMMY_PASS + "@203.0.113.10:8080");
        assertEquals(ProxyLinkParser.canonicalLink(url, ""),
                ProxyLinkParser.canonicalLink(four, ""));
        ProxyConfig fourSocks = ProxyLinkParser.parse(
                "203.0.113.10:8080:dummyuser:" + DUMMY_PASS, "socks5");
        assertFalse(ProxyLinkParser.canonicalLink(fourSocks, "")
                .equals(ProxyLinkParser.canonicalLink(four, "")));
    }

    @Test
    public void summaryMasksPassword() throws Exception {
        ProxyConfig c = ProxyLinkParser.parse(
                "203.0.113.10:8080:dummyuser:" + DUMMY_PASS);
        assertFalse(c.summary().contains(DUMMY_PASS));
        assertTrue(c.summary().contains("••••"));
        assertFalse(c.name.contains(DUMMY_PASS));
    }

    @Test
    public void rejectInvalidHttpSocks() {
        String[] bad = {
                "203.0.113.10:99999:dummyuser:" + DUMMY_PASS,   // port
                "203.0.113.10:bukanport:dummyuser:" + DUMMY_PASS,
                ":8080:dummyuser:" + DUMMY_PASS,                // host kosong
                "203.0.113.10:8080::" + DUMMY_PASS,             // user kosong
                "203.0.113.10:8080:dummyuser:",                 // pass kosong
                "http://dummyuser@proxy.example.com:8080",      // tanpa password
                "http://dummyuser:" + DUMMY_PASS + "@proxy.example.com", // tanpa port
                "socks5://dummyuser:" + DUMMY_PASS + "@bad host:1080",
                "ftp://dummyuser:" + DUMMY_PASS + "@proxy.example.com:21",
                "hanya-teks-biasa",
        };
        for (String link : bad) {
            try {
                ProxyLinkParser.parse(link);
                fail("Harus ditolak: " + link.replace(DUMMY_PASS, "***"));
            } catch (ProxyLinkParser.ParseException e) {
                assertFalse("Pesan error tidak boleh memuat kata sandi",
                        e.getMessage().contains(DUMMY_PASS));
            }
        }
    }

    @Test
    public void splitBulkMixedFormats() {
        String vmess = "vmess://" + Base64.getEncoder().encodeToString(
                ("{\"add\":\"b.example.com\",\"port\":443,\"id\":\"" + UUID + "\"}")
                        .getBytes(StandardCharsets.UTF_8));
        List<String> links = ProxyLinkParser.splitBulkLinks(
                "# daftar dummy\n"
                        + "203.0.113.10:8080:dummyuser:" + DUMMY_PASS + "\n"
                        + "http://dummyuser:" + DUMMY_PASS + "@198.51.100.7:3128\n"
                        + "socks5://dummyuser:" + DUMMY_PASS + "@socks.example.com:1080\n"
                        + "vless://" + UUID + "@a.example.com:443?security=tls#satu\n"
                        + vmess + "\n"
                        + "baris sampah tanpa format\n"
                        + "\n");
        assertEquals(5, links.size());
    }

    @Test
    public void httpOutboundConfig() throws Exception {
        ProxyConfig c = ProxyLinkParser.parse(
                "203.0.113.10:8080:dummyuser:" + DUMMY_PASS);
        String json = XrayConfigBuilder.build(c, 10820);
        Map<String, Object> out = outbound(json);
        assertEquals("http", out.get("protocol"));
        assertFalse(out.containsKey("streamSettings"));
        Map<String, Object> server = firstServer(out);
        assertEquals("203.0.113.10", server.get("address"));
        assertEquals(8080, ((Number) server.get("port")).intValue());
        @SuppressWarnings("unchecked")
        List<Object> users = (List<Object>) server.get("users");
        @SuppressWarnings("unchecked")
        Map<String, Object> user = (Map<String, Object>) users.get(0);
        assertEquals("dummyuser", user.get("user"));
        assertEquals(DUMMY_PASS, user.get("pass"));
        // Routing fail-closed yang sama: inbound lokal -> outbound proxy.
        assertTrue(json.contains("\"outboundTag\":\"proxy\""));
        assertTrue(json.contains("\"listen\":\"127.0.0.1\""));
    }

    @Test
    public void socksOutboundConfig() throws Exception {
        ProxyConfig c = ProxyLinkParser.parse(
                "socks5://dummyuser:" + DUMMY_PASS + "@socks.example.com:1080");
        String json = XrayConfigBuilder.build(c, 10821);
        Map<String, Object> out = outbound(json);
        assertEquals("socks", out.get("protocol"));
        Map<String, Object> server = firstServer(out);
        assertEquals("socks.example.com", server.get("address"));
        assertEquals(1080, ((Number) server.get("port")).intValue());
        @SuppressWarnings("unchecked")
        List<Object> users = (List<Object>) server.get("users");
        @SuppressWarnings("unchecked")
        Map<String, Object> user = (Map<String, Object>) users.get(0);
        assertEquals("dummyuser", user.get("user"));
        assertEquals(DUMMY_PASS, user.get("pass"));
    }

    @Test
    public void noAuthOutboundOmitsUsers() throws Exception {
        ProxyConfig c = ProxyLinkParser.parse("http://proxy.example.com:8080");
        assertEquals("", c.username);
        String json = XrayConfigBuilder.build(c, 10822);
        Map<String, Object> server = firstServer(outbound(json));
        assertFalse(server.containsKey("users"));
    }
}
