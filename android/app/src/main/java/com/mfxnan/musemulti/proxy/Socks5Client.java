package com.mfxnan.musemulti.proxy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Klien SOCKS5 minimal: CONNECT TCP, autentikasi username/password
 * (RFC 1929) bila kredensial diberikan, nama domain diteruskan ke proxy
 * (DNS di sisi proxy). Pesan error Bahasa Indonesia dan tidak pernah
 * memuat kata sandi.
 */
public final class Socks5Client {

    /** Kegagalan SOCKS5 dengan kode balasan server (-1 bila bukan dari server). */
    public static final class Socks5Exception extends IOException {
        public final int replyCode;

        public Socks5Exception(String message, int replyCode) {
            super(message);
            this.replyCode = replyCode;
        }
    }

    private Socks5Client() {}

    /** Tanpa autentikasi (mis. inbound SOCKS5 lokal Xray). */
    public static Socket connect(String socksHost, int socksPort,
                                 String targetHost, int targetPort,
                                 int timeoutMs) throws IOException {
        return connect(socksHost, socksPort, "", "", targetHost, targetPort, timeoutMs);
    }

    /**
     * Sambungkan ke targetHost:targetPort lewat server SOCKS5.
     * Socket yang kembali masih memakai soTimeout = timeoutMs;
     * pemanggil yang meneruskan lalu lintas harus menyetelnya ke 0.
     */
    public static Socket connect(String socksHost, int socksPort,
                                 String username, String password,
                                 String targetHost, int targetPort,
                                 int timeoutMs) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(socksHost, socksPort), timeoutMs);
        socket.setSoTimeout(timeoutMs);
        try {
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            boolean hasAuth = username != null && !username.isEmpty();

            // greeting: tawarkan no-auth, plus user/pass bila ada kredensial
            if (hasAuth) {
                out.write(new byte[]{0x05, 0x02, 0x00, 0x02});
            } else {
                out.write(new byte[]{0x05, 0x01, 0x00});
            }
            out.flush();
            byte[] greeting = readFully(in, 2);
            if (greeting[0] != 0x05) {
                throw new Socks5Exception(
                        "Balasan SOCKS5 tidak valid (bukan server SOCKS5? "
                                + "coba impor sebagai HTTP)", -1);
            }
            int method = greeting[1] & 0xFF;
            if (method == 0xFF) {
                throw new Socks5Exception(hasAuth
                        ? "SOCKS5 menolak metode autentikasi yang ditawarkan"
                        : "SOCKS5 menolak koneksi tanpa autentikasi "
                                + "(proxy ini butuh username/password)", -1);
            }
            if (method == 0x02) {
                if (!hasAuth) {
                    throw new Socks5Exception(
                            "SOCKS5 meminta autentikasi tetapi profil tidak "
                                    + "punya username/password", -1);
                }
                authenticate(out, in, username, password == null ? "" : password);
            } else if (method != 0x00) {
                throw new Socks5Exception(
                        "SOCKS5 memilih metode autentikasi tak dikenal (" + method + ")", -1);
            }

            out.write(connectRequest(targetHost, targetPort));
            out.flush();

            byte[] head = readFully(in, 4);
            if (head[0] != 0x05) {
                throw new Socks5Exception("Balasan SOCKS5 tidak valid", -1);
            }
            int reply = head[1] & 0xFF;
            if (reply != 0x00) {
                throw new Socks5Exception(
                        "SOCKS5 gagal menyambung ke tujuan: "
                                + replyDescription(reply) + " (kode " + reply + ")",
                        reply);
            }
            int atyp = head[3] & 0xFF;
            if (atyp == 0x01) {
                readFully(in, 4 + 2);
            } else if (atyp == 0x03) {
                int len = in.read();
                if (len < 0) throw new Socks5Exception("Balasan SOCKS5 terpotong", -1);
                readFully(in, len + 2);
            } else if (atyp == 0x04) {
                readFully(in, 16 + 2);
            } else {
                throw new Socks5Exception(
                        "Tipe alamat balasan SOCKS5 tidak dikenal: " + atyp, -1);
            }
            return socket;
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    /** Subnegosiasi username/password RFC 1929. */
    private static void authenticate(OutputStream out, InputStream in,
                                     String username, String password)
            throws IOException {
        byte[] user = username.getBytes(StandardCharsets.UTF_8);
        byte[] pass = password.getBytes(StandardCharsets.UTF_8);
        if (user.length > 255 || pass.length > 255) {
            throw new Socks5Exception("Username/password SOCKS5 terlalu panjang", -1);
        }
        byte[] request = new byte[3 + user.length + pass.length];
        request[0] = 0x01; // versi subnegosiasi
        request[1] = (byte) user.length;
        System.arraycopy(user, 0, request, 2, user.length);
        request[2 + user.length] = (byte) pass.length;
        System.arraycopy(pass, 0, request, 3 + user.length, pass.length);
        out.write(request);
        out.flush();
        byte[] reply = readFully(in, 2);
        if (reply[1] != 0x00) {
            throw new Socks5Exception(
                    "Autentikasi SOCKS5 ditolak "
                            + "(username/password salah atau akun proxy tidak aktif)",
                    -1);
        }
    }

    private static byte[] connectRequest(String targetHost, int targetPort)
            throws IOException {
        byte[] address;
        int atyp;
        byte[] ipv4 = parseIpv4(targetHost);
        if (ipv4 != null) {
            atyp = 0x01;
            address = ipv4;
        } else if (targetHost.contains(":")) {
            // literal IPv6; getByName pada literal tidak memicu DNS
            atyp = 0x04;
            address = InetAddress.getByName(targetHost).getAddress();
        } else {
            byte[] hostBytes = targetHost.getBytes(StandardCharsets.UTF_8);
            if (hostBytes.length > 255) {
                throw new Socks5Exception("Nama host tujuan terlalu panjang", -1);
            }
            atyp = 0x03;
            address = new byte[1 + hostBytes.length];
            address[0] = (byte) hostBytes.length;
            System.arraycopy(hostBytes, 0, address, 1, hostBytes.length);
        }
        byte[] request = new byte[4 + address.length + 2];
        request[0] = 0x05;
        request[1] = 0x01; // CONNECT
        request[2] = 0x00;
        request[3] = (byte) atyp;
        System.arraycopy(address, 0, request, 4, address.length);
        request[4 + address.length] = (byte) (targetPort >> 8);
        request[5 + address.length] = (byte) targetPort;
        return request;
    }

    private static byte[] parseIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return null;
        byte[] out = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (parts[i].isEmpty() || parts[i].length() > 3) return null;
            int value = 0;
            for (char c : parts[i].toCharArray()) {
                if (c < '0' || c > '9') return null;
                value = value * 10 + (c - '0');
            }
            if (value > 255) return null;
            out[i] = (byte) value;
        }
        return out;
    }

    /** Terjemahan kode balasan SOCKS5 (RFC 1928) untuk user. */
    public static String replyDescription(int code) {
        switch (code) {
            case 0: return "berhasil";
            case 1: return "kegagalan umum di server proxy";
            case 2: return "koneksi tidak diizinkan aturan proxy";
            case 3: return "jaringan tujuan tidak terjangkau dari proxy";
            case 4: return "host tujuan tidak terjangkau dari proxy";
            case 5: return "koneksi ke tujuan ditolak";
            case 6: return "TTL kedaluwarsa";
            case 7: return "perintah tidak didukung proxy";
            case 8: return "tipe alamat tidak didukung proxy";
            default: return "kode balasan tidak dikenal";
        }
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        byte[] buf = new byte[length];
        int read = 0;
        while (read < length) {
            int n = in.read(buf, read, length - read);
            if (n < 0) throw new Socks5Exception("Koneksi SOCKS5 terputus di tengah jalan", -1);
            read += n;
        }
        return buf;
    }
}
