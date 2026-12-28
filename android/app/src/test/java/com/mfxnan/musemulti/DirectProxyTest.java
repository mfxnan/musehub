package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.mfxnan.musemulti.model.ProxyProfile;
import com.mfxnan.musemulti.proxy.HttpConnectClient;
import com.mfxnan.musemulti.proxy.LocalProxyServer;
import com.mfxnan.musemulti.proxy.ProxyConfig;
import com.mfxnan.musemulti.proxy.ProxyDedupe;
import com.mfxnan.musemulti.proxy.ProxyTestResult;
import com.mfxnan.musemulti.proxy.ProxyTester;
import com.mfxnan.musemulti.proxy.Socks5Client;

import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Jalur langsung HTTP/SOCKS5 (tanpa Xray) melawan fake server loopback.
 * Semua kredensial dummy.
 */
public class DirectProxyTest {

    private static final String USER = "dummyuser";
    private static final String PASS = "dummypass123";

    private interface Handler {
        void handle(Socket socket) throws Exception;
    }

    /** Fake server satu koneksi di loopback. */
    private static final class FakeServer implements AutoCloseable {
        final ServerSocket server;
        final Thread thread;
        final AtomicReference<Throwable> error = new AtomicReference<>();

        FakeServer(Handler handler) throws IOException {
            server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            thread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(5_000);
                    handler.handle(socket);
                } catch (Throwable t) {
                    error.set(t);
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        String host() {
            return server.getInetAddress().getHostAddress();
        }

        int port() {
            return server.getLocalPort();
        }

        void joinAndCheck() throws Exception {
            thread.join(6_000);
            assertFalse("fake server tidak selesai", thread.isAlive());
            if (error.get() != null) {
                throw new AssertionError("fake server gagal", error.get());
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        byte[] buf = new byte[length];
        int read = 0;
        while (read < length) {
            int n = in.read(buf, read, length - read);
            if (n < 0) throw new IOException("EOF setelah " + read + " byte");
            read += n;
        }
        return buf;
    }

    private static ProxyConfig config(String protocol, String host, int port) {
        ProxyConfig c = new ProxyConfig();
        c.protocol = protocol;
        c.address = host;
        c.port = port;
        c.username = USER;
        c.password = PASS;
        return c;
    }

    /** Sisi server handshake SOCKS5+auth; mengembalikan target CONNECT. */
    private static String serveSocksAuth(Socket socket, boolean acceptAuth,
                                         int connectReply) throws Exception {
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        byte[] greeting = readFully(in, 4);
        assertEquals(0x05, greeting[0]);
        assertEquals(2, greeting[1]); // dua metode ditawarkan
        out.write(new byte[]{0x05, 0x02}); // pilih user/pass
        out.flush();
        byte[] authHead = readFully(in, 2);
        assertEquals(0x01, authHead[0]);
        byte[] user = readFully(in, authHead[1] & 0xFF);
        int passLen = in.read();
        byte[] pass = readFully(in, passLen);
        assertEquals(USER, new String(user, StandardCharsets.UTF_8));
        assertEquals(PASS, new String(pass, StandardCharsets.UTF_8));
        out.write(new byte[]{0x01, (byte) (acceptAuth ? 0x00 : 0x01)});
        out.flush();
        if (!acceptAuth) return "";
        byte[] head = readFully(in, 4);
        assertEquals(0x01, head[1]); // CONNECT
        String target;
        if (head[3] == 0x03) {
            int len = in.read();
            target = new String(readFully(in, len), StandardCharsets.UTF_8);
        } else {
            target = "atyp" + head[3];
            readFully(in, 4);
        }
        byte[] portBytes = readFully(in, 2);
        int targetPort = ((portBytes[0] & 0xFF) << 8) | (portBytes[1] & 0xFF);
        out.write(new byte[]{0x05, (byte) connectReply, 0x00, 0x01,
                127, 0, 0, 1, 0, 0});
        out.flush();
        return target + ":" + targetPort;
    }

    @Test
    public void socks5AuthHandshakeAndTunnel() throws Exception {
        AtomicReference<String> target = new AtomicReference<>();
        try (FakeServer fake = new FakeServer(socket -> {
            target.set(serveSocksAuth(socket, true, 0));
            byte[] ping = readFully(socket.getInputStream(), 4);
            socket.getOutputStream().write(ping);
            socket.getOutputStream().flush();
        })) {
            try (Socket socket = Socks5Client.connect(fake.host(), fake.port(),
                    USER, PASS, "example.test", 443, 5_000)) {
                socket.setSoTimeout(5_000);
                socket.getOutputStream().write("ping".getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
                assertEquals("ping", new String(
                        readFully(socket.getInputStream(), 4), StandardCharsets.US_ASCII));
            }
            fake.joinAndCheck();
            assertEquals("example.test:443", target.get());
        }
    }

    @Test
    public void socks5AuthRejectedIsClassified() throws Exception {
        try (FakeServer fake = new FakeServer(
                socket -> serveSocksAuth(socket, false, 0))) {
            try {
                Socks5Client.connect(fake.host(), fake.port(),
                        USER, PASS, "example.test", 443, 5_000);
                fail("harus gagal autentikasi");
            } catch (Socks5Client.Socks5Exception e) {
                assertTrue(e.getMessage(), e.getMessage().contains("Autentikasi SOCKS5 ditolak"));
                assertFalse(e.getMessage().contains(PASS));
            }
            fake.joinAndCheck();
        }
    }

    @Test
    public void socks5ReplyCodeIsTranslated() throws Exception {
        try (FakeServer fake = new FakeServer(
                socket -> serveSocksAuth(socket, true, 5))) {
            try {
                Socks5Client.connect(fake.host(), fake.port(),
                        USER, PASS, "example.test", 443, 5_000);
                fail("harus gagal kode 5");
            } catch (Socks5Client.Socks5Exception e) {
                assertEquals(5, e.replyCode);
                assertTrue(e.getMessage(), e.getMessage().contains("koneksi ke tujuan ditolak"));
                assertTrue(e.getMessage(), e.getMessage().contains("kode 5"));
            }
            fake.joinAndCheck();
        }
    }

    @Test
    public void httpConnectSendsProxyAuthorization() throws Exception {
        AtomicReference<String> header = new AtomicReference<>();
        try (FakeServer fake = new FakeServer(socket -> {
            header.set(HttpConnectClient.readHeaderBlock(socket.getInputStream()));
            socket.getOutputStream().write(
                    "HTTP/1.1 200 Connection Established\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            byte[] ping = readFully(socket.getInputStream(), 4);
            socket.getOutputStream().write(ping);
            socket.getOutputStream().flush();
        })) {
            try (Socket socket = HttpConnectClient.connect(fake.host(), fake.port(),
                    USER, PASS, "example.test", 443, 5_000)) {
                socket.setSoTimeout(5_000);
                socket.getOutputStream().write("ping".getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
                assertEquals("ping", new String(
                        readFully(socket.getInputStream(), 4), StandardCharsets.US_ASCII));
            }
            fake.joinAndCheck();
            String expectedAuth = "Proxy-Authorization: Basic " + Base64.getEncoder()
                    .encodeToString((USER + ":" + PASS).getBytes(StandardCharsets.UTF_8));
            assertTrue(header.get(), header.get().startsWith("CONNECT example.test:443 "));
            assertTrue(header.get(), header.get().contains(expectedAuth));
        }
    }

    @Test
    public void httpConnect407IsClassified() throws Exception {
        try (FakeServer fake = new FakeServer(socket -> {
            HttpConnectClient.readHeaderBlock(socket.getInputStream());
            socket.getOutputStream().write(
                    ("HTTP/1.1 407 Proxy Authentication Required\r\n"
                            + "Content-Length: 0\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
        })) {
            try {
                HttpConnectClient.connect(fake.host(), fake.port(),
                        USER, PASS, "example.test", 443, 5_000);
                fail("harus gagal 407");
            } catch (HttpConnectClient.ProxyConnectException e) {
                assertEquals(407, e.statusCode);
                assertTrue(e.getMessage(), e.getMessage().contains("407"));
                assertTrue(e.getMessage(), e.getMessage().contains("autentikasi ditolak"));
                assertFalse(e.getMessage().contains(PASS));
                String described = ProxyTester.describeFailure(
                        e, config("http", fake.host(), fake.port()), 5_000);
                assertFalse(described.contains(PASS));
            }
            fake.joinAndCheck();
        }
    }

    @Test
    public void testerDirectHttpSuccess() throws Exception {
        try (FakeServer fake = new FakeServer(socket -> {
            String connect = HttpConnectClient.readHeaderBlock(socket.getInputStream());
            assertTrue(connect, connect.startsWith("CONNECT " + ProxyTester.TEST_HOST + ":80 "));
            socket.getOutputStream().write(
                    "HTTP/1.1 200 Connection Established\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            String get = HttpConnectClient.readHeaderBlock(socket.getInputStream());
            assertTrue(get, get.startsWith("GET /generate_204 "));
            socket.getOutputStream().write(
                    "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
        })) {
            ProxyTestResult result = ProxyTester.testDirect(
                    config("http", fake.host(), fake.port()), 5_000);
            assertTrue(result.reason, result.success);
            assertTrue(result.latencyMs >= 0);
            fake.joinAndCheck();
        }
    }

    @Test
    public void testerDirectSocksSuccess() throws Exception {
        try (FakeServer fake = new FakeServer(socket -> {
            String target = serveSocksAuth(socket, true, 0);
            assertEquals(ProxyTester.TEST_HOST + ":80", target);
            String get = HttpConnectClient.readHeaderBlock(socket.getInputStream());
            assertTrue(get, get.startsWith("GET /generate_204 "));
            socket.getOutputStream().write(
                    "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
        })) {
            ProxyTestResult result = ProxyTester.testDirect(
                    config("socks", fake.host(), fake.port()), 5_000);
            assertTrue(result.reason, result.success);
            fake.joinAndCheck();
        }
    }

    @Test
    public void testerRefusedIsClassified() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1,
                InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        ProxyTestResult result = ProxyTester.testDirect(
                config("http", InetAddress.getLoopbackAddress().getHostAddress(),
                        closedPort), 5_000);
        assertFalse(result.success);
        assertTrue(result.reason, result.reason.contains("ditolak"));
        assertFalse(result.reason.contains(PASS));
    }

    @Test
    public void testerTimeoutIsClassified() throws Exception {
        try (FakeServer fake = new FakeServer(socket -> {
            // terima koneksi lalu diam: klien harus timeout sendiri
            Thread.sleep(3_000);
        })) {
            ProxyTestResult result = ProxyTester.testDirect(
                    config("http", fake.host(), fake.port()), 600);
            assertFalse(result.success);
            assertTrue(result.reason, result.reason.contains("timeout"));
        }
    }

    @Test
    public void dedupeByAddressPortKeepsFirst() {
        List<ProxyProfile> profiles = new ArrayList<>();
        profiles.add(profile("HTTP 203.0.113.10:8080",
                "http://" + USER + ":" + PASS + "@203.0.113.10:8080"));
        profiles.add(profile("SOCKS 203.0.113.10:8080",
                "socks5://" + USER + ":" + PASS + "@203.0.113.10:8080"));
        profiles.add(profile("HTTP lain",
                "http://" + USER + ":" + PASS + "@203.0.113.11:8080"));
        profiles.add(profile("rusak", "bukan-tautan-proxy"));

        ProxyDedupe.Result result = ProxyDedupe.dedupeByAddressPort(profiles);
        assertEquals(3, result.kept.size());
        assertEquals(1, result.removed.size());
        assertEquals(profiles.get(0).id, result.kept.get(0).id);
        assertEquals(profiles.get(1).id, result.removed.get(0).id);
        assertEquals(profiles.get(0).id, result.remap.get(profiles.get(1).id));
    }

    private static ProxyProfile profile(String name, String link) {
        ProxyProfile p = new ProxyProfile();
        p.name = name;
        p.link = link;
        return p;
    }

    @Test
    public void localProxyChainsToHttpUpstream() throws Exception {
        try (FakeServer upstream = new FakeServer(socket -> {
            String header = HttpConnectClient.readHeaderBlock(socket.getInputStream());
            assertTrue(header, header.startsWith("CONNECT example.test:443 "));
            assertTrue(header, header.contains("Proxy-Authorization: Basic "));
            socket.getOutputStream().write(
                    "HTTP/1.1 200 Connection Established\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            byte[] ping = readFully(socket.getInputStream(), 4);
            socket.getOutputStream().write(ping);
            socket.getOutputStream().flush();
        })) {
            LocalProxyServer local = new LocalProxyServer();
            int localPort = local.start(InetAddress.getLoopbackAddress());
            String localHost = local.bindAddress().getHostAddress();
            try {
                local.setRoute(LocalProxyServer.Route.upstream(
                        config("http", upstream.host(), upstream.port()),
                        "dummy", "profile-1"));
                try (Socket client = new Socket()) {
                    client.connect(new InetSocketAddress(localHost, localPort), 5_000);
                    client.setSoTimeout(5_000);
                    client.getOutputStream().write(
                            "CONNECT example.test:443 HTTP/1.1\r\nHost: example.test:443\r\n\r\n"
                                    .getBytes(StandardCharsets.US_ASCII));
                    client.getOutputStream().flush();
                    String response = HttpConnectClient.readHeaderBlock(
                            client.getInputStream());
                    assertTrue(response, response.contains("200"));
                    client.getOutputStream().write(
                            "ping".getBytes(StandardCharsets.US_ASCII));
                    client.getOutputStream().flush();
                    assertEquals("ping", new String(
                            readFully(client.getInputStream(), 4),
                            StandardCharsets.US_ASCII));
                }
            } finally {
                local.stop();
            }
            upstream.joinAndCheck();
        }
    }

    @Test
    public void localProxyFailClosedOnUpstream407() throws Exception {
        try (FakeServer upstream = new FakeServer(socket -> {
            HttpConnectClient.readHeaderBlock(socket.getInputStream());
            socket.getOutputStream().write(
                    ("HTTP/1.1 407 Proxy Authentication Required\r\n"
                            + "Content-Length: 0\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
        })) {
            LocalProxyServer local = new LocalProxyServer();
            int localPort = local.start(InetAddress.getLoopbackAddress());
            String localHost = local.bindAddress().getHostAddress();
            try {
                local.setRoute(LocalProxyServer.Route.upstream(
                        config("http", upstream.host(), upstream.port()),
                        "dummy", "profile-1"));
                String response = connectViaLocal(localHost, localPort);
                assertTrue(response, response.startsWith("HTTP/1.1 502"));
                assertTrue(response, response.contains("407"));
                assertFalse(response.contains(PASS));
            } finally {
                local.stop();
            }
            upstream.joinAndCheck();
        }
    }

    @Test
    public void localProxyDeadRouteRejects() throws Exception {
        LocalProxyServer local = new LocalProxyServer();
        int localPort = local.start(InetAddress.getLoopbackAddress());
            String localHost = local.bindAddress().getHostAddress();
        try {
            local.setRoute(LocalProxyServer.Route.dead("dummy", "profile-1"));
            String response = connectViaLocal(localHost, localPort);
            assertTrue(response, response.startsWith("HTTP/1.1 502"));
            assertTrue(response, response.contains("tidak bocor"));
        } finally {
            local.stop();
        }
    }

    private static String connectViaLocal(String localHost, int localPort) throws IOException {
        try (Socket client = new Socket()) {
            client.connect(new InetSocketAddress(localHost, localPort), 5_000);
            client.setSoTimeout(5_000);
            client.getOutputStream().write(
                    "CONNECT example.test:443 HTTP/1.1\r\nHost: example.test:443\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
            client.getOutputStream().flush();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = client.getInputStream().read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    @Test
    public void maskSecretsHidesPasswordAndUuid() {
        ProxyConfig c = config("http", "203.0.113.10", 8080);
        c.uuid = "12345678-1234-1234-1234-123456789abc";
        String masked = ProxyTester.maskSecrets(
                "gagal pass=" + PASS + " uuid=" + c.uuid, c);
        assertFalse(masked.contains(PASS));
        assertFalse(masked.contains(c.uuid));
        assertTrue(masked.contains("••••"));
    }
}
