package com.mfxnan.musemulti.proxy;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Proxy HTTP lokal di 127.0.0.1 yang menjadi pintu tunggal WebView.
 *
 * Rute aktif mengikuti akun yang sedang dibuka (ProxyController Android
 * bersifat global untuk proses WebView). Jenis rute:
 * - DIRECT: tanpa proxy, hanya bila user memilihnya secara eksplisit.
 * - XRAY_SOCKS: VMess/VLESS lewat inbound SOCKS5 lokal proses Xray.
 * - HTTP_UPSTREAM: chaining langsung ke proxy HTTP upstream
 *   (CONNECT + Proxy-Authorization), tanpa Xray.
 * - SOCKS_UPSTREAM: chaining langsung ke proxy SOCKS5 upstream
 *   (autentikasi username/password), tanpa Xray.
 * - DEAD: profil dipilih tetapi mesin/upstream tidak tersedia.
 *
 * Fail-closed: rute proxy yang gagal dibuka upstream-nya DITOLAK (502
 * beserta alasan yang aman ditampilkan) — tidak pernah diam-diam memakai
 * IP asli.
 */
public final class LocalProxyServer {

    public static final class Route {
        public enum Kind { DIRECT, XRAY_SOCKS, HTTP_UPSTREAM, SOCKS_UPSTREAM, DEAD }

        public final Kind kind;
        public final int socksPort;      // hanya XRAY_SOCKS; -1 selain itu
        public final boolean proxyDead;  // true hanya untuk Kind.DEAD
        public final String label;
        public final String profileId;   // "" untuk Langsung
        public final String upstreamHost;
        public final int upstreamPort;
        public final String username;
        // Kata sandi upstream hanya di memori untuk handshake; jangan
        // pernah ditulis ke UI/log.
        public final String password;

        private Route(Kind kind, int socksPort, String label, String profileId,
                      String upstreamHost, int upstreamPort,
                      String username, String password) {
            this.kind = kind;
            this.socksPort = socksPort;
            this.proxyDead = kind == Kind.DEAD;
            this.label = label;
            this.profileId = profileId == null ? "" : profileId;
            this.upstreamHost = upstreamHost == null ? "" : upstreamHost;
            this.upstreamPort = upstreamPort;
            this.username = username == null ? "" : username;
            this.password = password == null ? "" : password;
        }

        /** Konstruktor lama: socksPort > 0 = Xray, -1 = langsung/mati. */
        public Route(int socksPort, boolean proxyDead, String label) {
            this(proxyDead ? Kind.DEAD
                            : socksPort > 0 ? Kind.XRAY_SOCKS : Kind.DIRECT,
                    socksPort, label, "", "", 0, "", "");
        }

        public static Route direct() {
            return new Route(Kind.DIRECT, -1, "Langsung", "", "", 0, "", "");
        }

        public static Route dead(String label, String profileId) {
            return new Route(Kind.DEAD, -1, label, profileId, "", 0, "", "");
        }

        public static Route xraySocks(int socksPort, String label, String profileId) {
            return new Route(Kind.XRAY_SOCKS, socksPort, label, profileId,
                    "", 0, "", "");
        }

        /** Rute langsung ke upstream HTTP/SOCKS5 dari config terparse. */
        public static Route upstream(ProxyConfig config, String label, String profileId) {
            Kind kind = "http".equals(config.protocol)
                    ? Kind.HTTP_UPSTREAM : Kind.SOCKS_UPSTREAM;
            return new Route(kind, -1, label, profileId,
                    config.address, config.port, config.username, config.password);
        }

        /** True bila lalu lintas harus lewat proxy lokal ini (bukan langsung). */
        public boolean usesProxy() {
            return kind != Kind.DIRECT;
        }
    }

    private static final int UPSTREAM_TIMEOUT_MS = 15_000;

    private final AtomicReference<Route> route =
            new AtomicReference<>(Route.direct());
    private ServerSocket serverSocket;
    private ExecutorService executor;
    private volatile boolean running = false;
    private int port = -1;

    public synchronized int start() throws IOException {
        return start(InetAddress.getByName("127.0.0.1"));
    }

    /** Varian bind eksplisit (mis. loopback generik untuk unit test JVM). */
    public synchronized int start(InetAddress bindAddress) throws IOException {
        if (running) return port;
        serverSocket = new ServerSocket(0, 64, bindAddress);
        port = serverSocket.getLocalPort();
        executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "local-proxy");
            t.setDaemon(true);
            return t;
        });
        running = true;
        Thread acceptThread = new Thread(this::acceptLoop, "local-proxy-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return port;
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (IOException ignored) {}
        }
        if (executor != null) executor.shutdownNow();
    }

    public int port() { return port; }

    public InetAddress bindAddress() {
        return serverSocket == null ? null : serverSocket.getInetAddress();
    }

    public void setRoute(Route newRoute) { route.set(newRoute); }

    public Route route() { return route.get(); }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                executor.execute(() -> handle(client));
            } catch (IOException e) {
                if (running) {
                    try { Thread.sleep(100); } catch (InterruptedException ignored) {}
                }
            }
        }
    }

    private void handle(Socket client) {
        try {
            client.setSoTimeout(30_000);
            BufferedInputStream in = new BufferedInputStream(client.getInputStream());
            String headerBlock = readHeaderBlock(in);
            if (headerBlock == null) { client.close(); return; }
            String[] lines = headerBlock.split("\r\n");
            if (lines.length == 0) { client.close(); return; }
            String[] requestLine = lines[0].split(" ");
            if (requestLine.length < 2) { client.close(); return; }
            String method = requestLine[0].toUpperCase(Locale.US);
            String target = requestLine[1];

            Route current = route.get();
            if (current.proxyDead) {
                reject(client, "profil proxy \"" + current.label
                        + "\" sedang tidak tersedia");
                return;
            }

            if ("CONNECT".equals(method)) {
                String[] hostPort = splitHostPort(target, 443);
                Socket upstream;
                try {
                    upstream = openUpstream(current, hostPort[0],
                            Integer.parseInt(hostPort[1]));
                } catch (IOException e) {
                    reject(client, ProxyTester.describeFailure(e, null,
                            UPSTREAM_TIMEOUT_MS));
                    return;
                }
                OutputStream out = client.getOutputStream();
                out.write("HTTP/1.1 200 Connection Established\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                client.setSoTimeout(0);
                upstream.setSoTimeout(0);
                relay(client, in, upstream);
            } else {
                handlePlainHttp(client, in, lines, method, target, current);
            }
        } catch (Exception ignored) {
            try { client.close(); } catch (IOException ignored2) {}
        }
    }

    private void handlePlainHttp(Socket client, BufferedInputStream in,
                                 String[] lines, String method, String target,
                                 Route current) throws IOException {
        java.net.URI uri;
        try {
            uri = new java.net.URI(target);
        } catch (Exception e) {
            reject(client, "URL tujuan tidak valid");
            return;
        }
        String host = uri.getHost();
        if (host == null) { reject(client, "URL tujuan tidak valid"); return; }
        int targetPort = uri.getPort() > 0 ? uri.getPort() : 80;

        Socket upstream;
        String requestTarget;
        if (current.kind == Route.Kind.HTTP_UPSTREAM) {
            // Ke proxy HTTP upstream: teruskan bentuk absolut + auth kita,
            // tanpa CONNECT (proxy yang menyambung ke origin).
            try {
                upstream = new Socket();
                upstream.connect(new InetSocketAddress(
                        current.upstreamHost, current.upstreamPort),
                        UPSTREAM_TIMEOUT_MS);
                upstream.setSoTimeout(UPSTREAM_TIMEOUT_MS);
            } catch (IOException e) {
                reject(client, ProxyTester.describeFailure(e, null,
                        UPSTREAM_TIMEOUT_MS));
                return;
            }
            requestTarget = target;
        } else {
            try {
                upstream = openUpstream(current, host, targetPort);
            } catch (IOException e) {
                reject(client, ProxyTester.describeFailure(e, null,
                        UPSTREAM_TIMEOUT_MS));
                return;
            }
            String path = uri.getRawPath() == null || uri.getRawPath().isEmpty()
                    ? "/" : uri.getRawPath();
            if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
            requestTarget = path;
        }

        StringBuilder forwarded = new StringBuilder();
        forwarded.append(method).append(' ').append(requestTarget)
                .append(" HTTP/1.1\r\n");
        boolean hasHost = false;
        for (int i = 1; i < lines.length; i++) {
            String lower = lines[i].toLowerCase(Locale.US);
            if (lower.startsWith("proxy-connection:")
                    || lower.startsWith("proxy-authorization:")) continue;
            if (lower.startsWith("host:")) hasHost = true;
            forwarded.append(lines[i]).append("\r\n");
        }
        if (!hasHost) {
            forwarded.append("Host: ")
                    .append(HttpConnectClient.authority(host, targetPort))
                    .append("\r\n");
        }
        if (current.kind == Route.Kind.HTTP_UPSTREAM) {
            String auth = HttpConnectClient.proxyAuthorization(
                    current.username, current.password);
            if (auth != null) {
                forwarded.append("Proxy-Authorization: ").append(auth).append("\r\n");
            }
            forwarded.append("Proxy-Connection: Keep-Alive\r\n");
        }
        forwarded.append("\r\n");
        OutputStream upOut = upstream.getOutputStream();
        upOut.write(forwarded.toString().getBytes(StandardCharsets.US_ASCII));
        upOut.flush();
        client.setSoTimeout(0);
        upstream.setSoTimeout(0);
        relay(client, in, upstream);
    }

    /**
     * Buka socket yang sudah tersambung ke host:targetPort sesuai rute.
     * Melempar IOException berpesan spesifik bila upstream gagal;
     * pemanggil menolak koneksi (fail-closed), tidak pernah fallback
     * ke koneksi langsung.
     */
    private Socket openUpstream(Route current, String host, int targetPort)
            throws IOException {
        switch (current.kind) {
            case XRAY_SOCKS:
                return Socks5Client.connect("127.0.0.1", current.socksPort,
                        host, targetPort, UPSTREAM_TIMEOUT_MS);
            case HTTP_UPSTREAM:
                return HttpConnectClient.connect(current.upstreamHost,
                        current.upstreamPort, current.username, current.password,
                        host, targetPort, UPSTREAM_TIMEOUT_MS);
            case SOCKS_UPSTREAM:
                return Socks5Client.connect(current.upstreamHost,
                        current.upstreamPort, current.username, current.password,
                        host, targetPort, UPSTREAM_TIMEOUT_MS);
            case DEAD:
                throw new IOException("profil proxy sedang tidak tersedia");
            case DIRECT:
            default:
                Socket direct = new Socket();
                direct.connect(new InetSocketAddress(host, targetPort),
                        UPSTREAM_TIMEOUT_MS);
                return direct;
        }
    }

    private void reject(Socket client, String reason) {
        try {
            OutputStream out = client.getOutputStream();
            String body = "Proxy tidak tersedia. Koneksi ditolak agar IP asli "
                    + "tidak bocor.\nAlasan: " + reason;
            out.write(("HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain; charset=utf-8\r\n"
                    + "Content-Length: " + body.getBytes(StandardCharsets.UTF_8).length
                    + "\r\nConnection: close\r\n\r\n" + body)
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException ignored) {
        } finally {
            try { client.close(); } catch (IOException ignored) {}
        }
    }

    private void relay(Socket client, InputStream clientIn, Socket upstream) {
        Thread up = new Thread(() -> pump(clientIn, upstream, client), "proxy-up");
        up.setDaemon(true);
        up.start();
        pump(upstreamInput(upstream), client, upstream);
    }

    private InputStream upstreamInput(Socket upstream) {
        try {
            return upstream.getInputStream();
        } catch (IOException e) {
            return new java.io.ByteArrayInputStream(new byte[0]);
        }
    }

    private void pump(InputStream from, Socket to, Socket alsoClose) {
        byte[] buf = new byte[16 * 1024];
        try {
            OutputStream out = to.getOutputStream();
            int n;
            while ((n = from.read(buf)) >= 0) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
        } finally {
            try { to.shutdownOutput(); } catch (IOException ignored) {}
            try { alsoClose.close(); } catch (IOException ignored) {}
            try { to.close(); } catch (IOException ignored) {}
        }
    }

    private String readHeaderBlock(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int matched = 0;
        int b;
        while ((b = in.read()) >= 0) {
            buf.write(b);
            if (buf.size() > 64 * 1024) return null;
            if ((matched == 0 || matched == 2) && b == '\r') matched++;
            else if ((matched == 1 || matched == 3) && b == '\n') {
                matched++;
                if (matched == 4) break;
            } else {
                matched = b == '\r' ? 1 : 0;
            }
        }
        if (buf.size() == 0) return null;
        return buf.toString(StandardCharsets.US_ASCII.name());
    }

    static String[] splitHostPort(String target, int defaultPort) {
        if (target.startsWith("[")) {
            int close = target.indexOf(']');
            String host = target.substring(1, close);
            String tail = target.substring(close + 1);
            int port = tail.startsWith(":") ? Integer.parseInt(tail.substring(1)) : defaultPort;
            return new String[]{host, String.valueOf(port)};
        }
        int colon = target.lastIndexOf(':');
        if (colon > 0) {
            return new String[]{target.substring(0, colon), target.substring(colon + 1)};
        }
        return new String[]{target, String.valueOf(defaultPort)};
    }
}
