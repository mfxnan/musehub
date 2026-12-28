package com.mfxnan.musemulti.proxy;

import java.io.IOException;
import java.net.ConnectException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;

/**
 * Uji tembus proxy dengan alasan gagal yang spesifik.
 *
 * Profil HTTP/SOCKS5 diuji LANGSUNG (handshake ke upstream, tanpa Xray):
 * buka terowongan ke host uji lalu minta /generate_204. Profil VMess/VLESS
 * diuji lewat inbound SOCKS5 lokal Xray yang sudah berjalan
 * ({@link #testViaLocalSocks}).
 */
public final class ProxyTester {

    public static final String TEST_HOST = "www.gstatic.com";
    public static final int TEST_PORT = 80;
    /** Timeout wajar untuk proxy luar negeri. */
    public static final int DEFAULT_TIMEOUT_MS = 12_000;

    private ProxyTester() {}

    /** Uji profil http/socks langsung ke upstream-nya. */
    public static ProxyTestResult testDirect(ProxyConfig config, int timeoutMs) {
        return testDirect(config, TEST_HOST, TEST_PORT, timeoutMs);
    }

    static ProxyTestResult testDirect(ProxyConfig config, String testHost,
                                      int testPort, int timeoutMs) {
        long start = System.currentTimeMillis();
        try (Socket socket = openDirect(config, testHost, testPort, timeoutMs)) {
            return probeGenerate204(socket, testHost, start, timeoutMs);
        } catch (IOException e) {
            return ProxyTestResult.fail(describeFailure(e, config, timeoutMs));
        }
    }

    /** Uji lewat inbound SOCKS5 lokal (Xray untuk VMess/VLESS). */
    public static ProxyTestResult testViaLocalSocks(int socksPort, ProxyConfig config,
                                                    int timeoutMs) {
        long start = System.currentTimeMillis();
        try (Socket socket = Socks5Client.connect("127.0.0.1", socksPort,
                TEST_HOST, TEST_PORT, timeoutMs)) {
            return probeGenerate204(socket, TEST_HOST, start, timeoutMs);
        } catch (IOException e) {
            return ProxyTestResult.fail(describeFailure(e, config, timeoutMs));
        }
    }

    private static Socket openDirect(ProxyConfig config, String testHost,
                                     int testPort, int timeoutMs) throws IOException {
        if ("http".equals(config.protocol)) {
            return HttpConnectClient.connect(config.address, config.port,
                    config.username, config.password, testHost, testPort, timeoutMs);
        }
        if ("socks".equals(config.protocol)) {
            return Socks5Client.connect(config.address, config.port,
                    config.username, config.password, testHost, testPort, timeoutMs);
        }
        throw new IOException("Protokol " + config.protocol
                + " tidak diuji langsung; harus lewat mesin Xray");
    }

    private static ProxyTestResult probeGenerate204(Socket socket, String testHost,
                                                    long startMs, int timeoutMs) {
        try {
            socket.setSoTimeout(timeoutMs);
            socket.getOutputStream().write((
                    "GET /generate_204 HTTP/1.1\r\nHost: " + testHost + "\r\n"
                            + "Connection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            String headerBlock = HttpConnectClient.readHeaderBlock(socket.getInputStream());
            if (headerBlock == null) {
                return ProxyTestResult.fail(
                        "Proxy tersambung tetapi host uji tidak membalas "
                                + "(koneksi ditutup di tengah jalan)");
            }
            int status = HttpConnectClient.parseStatus(headerBlock);
            if (status == 204 || status == 200) {
                return ProxyTestResult.ok(System.currentTimeMillis() - startMs);
            }
            if (status < 0) {
                return ProxyTestResult.fail(
                        "Proxy tersambung tetapi balasan uji generate_204 "
                                + "tidak valid (bukan HTTP)");
            }
            return ProxyTestResult.fail(
                    "Proxy tersambung tetapi balasan uji generate_204 "
                            + "tidak valid (HTTP " + status + ")");
        } catch (IOException e) {
            return ProxyTestResult.fail(describeFailure(e, null, timeoutMs));
        }
    }

    /**
     * Terjemahkan kegagalan socket/handshake jadi alasan yang bisa
     * ditindaklanjuti user. Kata sandi profil (bila ada) disamarkan dari
     * pesan apa pun sebagai pengaman terakhir.
     */
    public static String describeFailure(IOException e, ProxyConfig config,
                                         int timeoutMs) {
        String message;
        if (e instanceof HttpConnectClient.ProxyConnectException
                || e instanceof Socks5Client.Socks5Exception) {
            message = e.getMessage();
        } else if (e instanceof SocketTimeoutException) {
            message = "timeout: proxy tidak merespons dalam "
                    + Math.max(1, timeoutMs / 1000) + " detik "
                    + "(proxy mati/lambat, atau protokolnya salah — "
                    + "daftar empat kolom bisa dicoba sebagai protokol satunya)";
        } else if (e instanceof ConnectException) {
            message = "koneksi TCP ke proxy ditolak "
                    + "(host/port salah, proxy mati, atau port diblokir jaringan)";
        } else if (e instanceof UnknownHostException) {
            message = "DNS gagal: host proxy tidak ditemukan "
                    + "(periksa alamat proxy dan koneksi internet HP)";
        } else if (e.getMessage() != null && !e.getMessage().isEmpty()) {
            message = e.getMessage();
        } else {
            message = "gagal tersambung (" + e.getClass().getSimpleName() + ")";
        }
        return maskSecrets(message, config);
    }

    /** Samarkan kata sandi/UUID profil dari teks apa pun (log, alasan gagal). */
    public static String maskSecrets(String text, ProxyConfig config) {
        if (text == null) return "";
        String out = text;
        if (config != null) {
            if (config.password != null && config.password.length() >= 3) {
                out = out.replace(config.password, "••••");
            }
            if (config.uuid != null && config.uuid.length() >= 8) {
                out = out.replace(config.uuid, "••••");
            }
        }
        return out;
    }
}
