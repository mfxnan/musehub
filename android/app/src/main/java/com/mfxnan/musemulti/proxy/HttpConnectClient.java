package com.mfxnan.musemulti.proxy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Klien HTTP CONNECT ke upstream proxy HTTP (mis. Webshare), dengan
 * autentikasi Basic lewat header Proxy-Authorization. Dipakai jalur
 * langsung tanpa Xray dan oleh uji proxy. Pesan error Bahasa Indonesia,
 * status CONNECT diterjemahkan, kata sandi tidak pernah masuk pesan.
 */
public final class HttpConnectClient {

    /** CONNECT ditolak upstream; statusCode = status HTTP balasan (-1 bila tidak ada). */
    public static final class ProxyConnectException extends IOException {
        public final int statusCode;

        public ProxyConnectException(String message, int statusCode) {
            super(message);
            this.statusCode = statusCode;
        }
    }

    private HttpConnectClient() {}

    /**
     * Buka terowongan CONNECT ke targetHost:targetPort lewat proxy HTTP.
     * Socket kembali dengan soTimeout = timeoutMs; pemanggil yang
     * meneruskan lalu lintas harus menyetelnya ke 0.
     */
    public static Socket connect(String proxyHost, int proxyPort,
                                 String username, String password,
                                 String targetHost, int targetPort,
                                 int timeoutMs) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(proxyHost, proxyPort), timeoutMs);
        socket.setSoTimeout(timeoutMs);
        try {
            OutputStream out = socket.getOutputStream();
            String authority = authority(targetHost, targetPort);
            StringBuilder request = new StringBuilder();
            request.append("CONNECT ").append(authority).append(" HTTP/1.1\r\n");
            request.append("Host: ").append(authority).append("\r\n");
            request.append("Proxy-Connection: Keep-Alive\r\n");
            String auth = proxyAuthorization(username, password);
            if (auth != null) {
                request.append("Proxy-Authorization: ").append(auth).append("\r\n");
            }
            request.append("\r\n");
            out.write(request.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();

            String headerBlock = readHeaderBlock(socket.getInputStream());
            if (headerBlock == null) {
                throw new ProxyConnectException(
                        "Proxy HTTP menutup koneksi tanpa membalas CONNECT "
                                + "(protokol salah? coba impor sebagai SOCKS5)", -1);
            }
            int status = parseStatus(headerBlock);
            if (status < 0) {
                throw new ProxyConnectException(
                        "Balasan proxy HTTP tidak valid (bukan proxy HTTP? "
                                + "coba impor sebagai SOCKS5)", -1);
            }
            if (status / 100 != 2) {
                throw new ProxyConnectException(
                        "HTTP CONNECT ditolak proxy (status " + status + "): "
                                + statusDescription(status), status);
            }
            return socket;
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    /** Header Proxy-Authorization Basic, atau null bila tanpa kredensial. */
    public static String proxyAuthorization(String username, String password) {
        if (username == null || username.isEmpty()) return null;
        String pair = username + ":" + (password == null ? "" : password);
        return "Basic " + Base64.getEncoder()
                .encodeToString(pair.getBytes(StandardCharsets.UTF_8));
    }

    /** host:port dengan kurung siku untuk literal IPv6. */
    public static String authority(String host, int port) {
        if (host.contains(":") && !host.startsWith("[")) {
            return "[" + host + "]:" + port;
        }
        return host + ":" + port;
    }

    /** Terjemahan status CONNECT yang umum untuk user. */
    public static String statusDescription(int status) {
        switch (status) {
            case 400:
                return "permintaan ditolak proxy (format/protokol tidak cocok)";
            case 403:
                return "akses ditolak penyedia proxy "
                        + "(IP belum diizinkan, kuota habis, atau tujuan diblokir)";
            case 407:
                return "autentikasi ditolak "
                        + "(username/password salah atau akun proxy tidak aktif)";
            case 408:
                return "proxy kehabisan waktu menunggu";
            case 429:
                return "terlalu banyak koneksi (rate limit penyedia)";
            case 500:
                return "kesalahan internal server proxy";
            case 502:
                return "proxy gagal menyambung ke server tujuan";
            case 503:
                return "layanan proxy sedang tidak tersedia";
            case 504:
                return "proxy kehabisan waktu menyambung ke tujuan";
            default:
                return "proxy menolak meneruskan koneksi";
        }
    }

    /**
     * Baca blok header HTTP sampai CRLFCRLF, byte demi byte dari stream
     * mentah agar tidak ada byte terowongan yang tertelan buffer.
     * Mengembalikan null bila koneksi tutup sebelum header lengkap.
     */
    public static String readHeaderBlock(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int matched = 0;
        int previous = -1;
        int b;
        while ((b = in.read()) >= 0) {
            buf.write(b);
            if (buf.size() > 64 * 1024) {
                throw new ProxyConnectException("Header balasan proxy terlalu besar", -1);
            }
            if ((matched == 0 || matched == 2) && b == '\r') {
                matched++;
            } else if ((matched == 1 || matched == 3) && b == '\n') {
                matched++;
                if (matched == 4) {
                    return buf.toString(StandardCharsets.US_ASCII.name());
                }
            } else if (b == '\n' && previous == '\n') {
                // server longgar yang memakai LF saja
                return buf.toString(StandardCharsets.US_ASCII.name());
            } else {
                matched = b == '\r' ? 1 : 0;
            }
            previous = b;
        }
        return null;
    }

    /** Status dari baris pertama header, atau -1 bila tidak terbaca. */
    public static int parseStatus(String headerBlock) {
        if (headerBlock == null) return -1;
        int lineEnd = headerBlock.indexOf('\n');
        String first = (lineEnd >= 0 ? headerBlock.substring(0, lineEnd) : headerBlock)
                .trim();
        if (!first.startsWith("HTTP/")) return -1;
        String[] parts = first.split("\\s+");
        if (parts.length < 2) return -1;
        try {
            return Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
