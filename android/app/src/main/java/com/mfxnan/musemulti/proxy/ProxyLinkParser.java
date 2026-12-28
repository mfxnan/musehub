package com.mfxnan.musemulti.proxy;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Parser proxy vmess://, vless://, http://, socks5://, socks5h://, dan
 * format empat kolom host:port:username:password (mis. daftar Webshare)
 * dengan validasi ketat. Pesan error Bahasa Indonesia buatan sendiri dan
 * tidak pernah memuat kata sandi. Murni Java (tanpa Android) supaya bisa
 * diuji di JVM.
 */
public final class ProxyLinkParser {

    public static final class ParseException extends Exception {
        public ParseException(String message) { super(message); }
    }

    private ProxyLinkParser() {}

    /** Protokol untuk baris empat kolom tanpa skema. */
    public static final String DEFAULT_FOUR_COLUMN_PROTOCOL = "http";

    public static boolean looksLikeProxyLink(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase();
        return t.startsWith("vmess://") || t.startsWith("vless://")
                || t.startsWith("http://") || t.startsWith("socks5://")
                || t.startsWith("socks5h://") || isFourColumn(text.trim());
    }

    /** Bentuk host:port:username:password (password boleh mengandung ':'). */
    public static boolean isFourColumn(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.contains("://") || t.contains(" ") || t.contains("\t")) return false;
        String[] parts = t.split(":", 4);
        if (parts.length != 4) return false;
        if (parts[0].isEmpty() || parts[2].isEmpty() || parts[3].isEmpty()) return false;
        try {
            int port = Integer.parseInt(parts[1].trim());
            return port >= 1 && port <= 65535;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public static ProxyConfig parse(String link) throws ParseException {
        return parse(link, DEFAULT_FOUR_COLUMN_PROTOCOL);
    }

    /**
     * @param fourColumnProtocol "http" atau "socks5"/"socks": protokol yang
     *        dipakai untuk baris empat kolom tanpa skema.
     */
    public static ProxyConfig parse(String link, String fourColumnProtocol)
            throws ParseException {
        if (link == null) throw new ParseException("Tautan kosong.");
        String trimmed = link.trim();
        String lower = trimmed.toLowerCase();
        if (lower.startsWith("vmess://")) return parseVmess(trimmed.substring(8));
        if (lower.startsWith("vless://")) return parseVless(trimmed.substring(8));
        if (lower.startsWith("http://")) {
            return parseHttpOrSocks("http", trimmed.substring(7));
        }
        if (lower.startsWith("socks5h://")) {
            return parseHttpOrSocks("socks", trimmed.substring(10));
        }
        if (lower.startsWith("socks5://")) {
            return parseHttpOrSocks("socks", trimmed.substring(9));
        }
        if (trimmed.contains("://")) {
            throw new ParseException("Skema proxy tidak didukung. Yang didukung: "
                    + "vmess://, vless://, http://, socks5://, atau format "
                    + "host:port:username:password.");
        }
        return parseFourColumn(trimmed, normalizeFourColumnProtocol(fourColumnProtocol));
    }

    private static String normalizeFourColumnProtocol(String protocol)
            throws ParseException {
        if (protocol == null) return DEFAULT_FOUR_COLUMN_PROTOCOL;
        switch (protocol.trim().toLowerCase()) {
            case "": case "http": return "http";
            case "socks": case "socks5": case "socks5h": return "socks";
            default:
                throw new ParseException("Pilihan protokol untuk format empat "
                        + "kolom harus HTTP atau SOCKS5.");
        }
    }

    // ---------------- HTTP / SOCKS5 ----------------

    private static ProxyConfig parseFourColumn(String text, String protocol)
            throws ParseException {
        String[] parts = text.split(":", 4);
        if (parts.length != 4) {
            throw new ParseException("Format proxy tidak dikenali. Gunakan "
                    + "host:port:username:password, atau tautan vmess://, "
                    + "vless://, http://, socks5://.");
        }
        ProxyConfig c = new ProxyConfig();
        c.protocol = protocol;
        c.address = parts[0].trim();
        c.port = parsePort(parts[1]);
        c.username = parts[2].trim();
        c.password = parts[3].trim();
        validateHttpOrSocks(c);
        return c;
    }

    private static ProxyConfig parseHttpOrSocks(String protocol, String body)
            throws ParseException {
        String rest = body.trim();
        String fragment = "";
        int hash = rest.indexOf('#');
        if (hash >= 0) {
            fragment = urlDecode(rest.substring(hash + 1));
            rest = rest.substring(0, hash);
        }
        int slash = rest.indexOf('/');
        if (slash >= 0) rest = rest.substring(0, slash);
        int q = rest.indexOf('?');
        if (q >= 0) rest = rest.substring(0, q);

        String username = "";
        String password = "";
        String hostPort = rest;
        int at = rest.lastIndexOf('@');
        if (at >= 0) {
            String userinfo = rest.substring(0, at);
            hostPort = rest.substring(at + 1);
            int colon = userinfo.indexOf(':');
            if (colon < 0) {
                throw new ParseException("Kredensial proxy tidak lengkap: "
                        + "formatnya username:password@host:port.");
            }
            username = urlDecodeComponent(userinfo.substring(0, colon)).trim();
            password = urlDecodeComponent(userinfo.substring(colon + 1));
        }

        String host;
        int port;
        if (hostPort.startsWith("[")) { // IPv6 literal
            int close = hostPort.indexOf(']');
            if (close < 0) throw new ParseException("Alamat IPv6 proxy tidak valid.");
            host = hostPort.substring(1, close);
            String tail = hostPort.substring(close + 1);
            if (!tail.startsWith(":")) {
                throw new ParseException("Port proxy tidak ditemukan: "
                        + "formatnya host:port.");
            }
            port = parsePort(tail.substring(1));
        } else {
            int colon = hostPort.lastIndexOf(':');
            if (colon <= 0) {
                throw new ParseException("Port proxy tidak ditemukan: "
                        + "formatnya host:port.");
            }
            host = hostPort.substring(0, colon);
            port = parsePort(hostPort.substring(colon + 1));
        }

        ProxyConfig c = new ProxyConfig();
        c.protocol = protocol;
        c.name = fragment.trim();
        c.address = host.trim();
        c.port = port;
        c.username = username;
        c.password = password;
        validateHttpOrSocks(c);
        return c;
    }

    private static void validateHttpOrSocks(ProxyConfig c) throws ParseException {
        validateHost(c.address);
        if (c.port < 1 || c.port > 65535) {
            throw new ParseException("Port proxy tidak valid: " + c.port
                    + " (harus 1-65535).");
        }
        boolean hasUser = !c.username.isEmpty();
        boolean hasPass = !c.password.isEmpty();
        if (hasUser != hasPass) {
            throw new ParseException("Username dan password proxy harus "
                    + "diisi dua-duanya, atau kosong dua-duanya.");
        }
        if (c.username.contains(" ") || c.password.contains(" ")
                || c.username.contains("\t") || c.password.contains("\t")) {
            throw new ParseException("Username/password proxy tidak boleh "
                    + "mengandung spasi.");
        }
        c.transport = "tcp";
        c.security = "none";
        if (c.name.isEmpty()) {
            c.name = c.protocol.toUpperCase() + " " + c.address + ":" + c.port;
        }
    }

    private static void validateHost(String host) throws ParseException {
        if (host == null || host.isEmpty()) {
            throw new ParseException("Alamat server proxy kosong.");
        }
        if (host.contains(" ") || host.contains("/") || host.contains("@")
                || host.contains("\t")) {
            throw new ParseException("Alamat server proxy tidak valid: " + host);
        }
        // IPv6 literal (tanpa kurung) dibiarkan; selain itu label host biasa.
        if (!host.contains(":")
                && !host.matches("[A-Za-z0-9]([A-Za-z0-9._-]*[A-Za-z0-9])?")) {
            throw new ParseException("Alamat server proxy tidak valid: " + host);
        }
    }

    /**
     * Bentuk tautan baku untuk disimpan/dedupe. Untuk HTTP/SOCKS5 hasil
     * impor empat kolom, protokol pilihan ikut terkunci di bentuk ini.
     * Mengandung kata sandi: hanya untuk penyimpanan terenkripsi, jangan
     * ditampilkan di UI/log.
     */
    public static String canonicalLink(ProxyConfig c, String originalLink) {
        if (c == null || !c.isHttpOrSocks()) {
            return originalLink == null ? "" : originalLink.trim();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("socks".equals(c.protocol) ? "socks5" : "http").append("://");
        if (!c.username.isEmpty()) {
            sb.append(urlEncode(c.username)).append(':')
                    .append(urlEncode(c.password)).append('@');
        }
        if (c.address.contains(":")) sb.append('[').append(c.address).append(']');
        else sb.append(c.address);
        sb.append(':').append(c.port);
        return sb.toString();
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8")
                    .replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    // ---------------- VMess ----------------

    private static ProxyConfig parseVmess(String body) throws ParseException {
        String jsonText;
        try {
            String b64 = body.trim().replace('-', '+').replace('_', '/');
            int pad = b64.length() % 4;
            if (pad == 2) b64 += "==";
            else if (pad == 3) b64 += "=";
            else if (pad == 1) throw new IllegalArgumentException("panjang base64 tidak valid");
            jsonText = new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new ParseException("Isi tautan VMess bukan base64 yang valid.");
        }
        Map<String, Object> m;
        try {
            m = Json.parseObject(jsonText);
        } catch (IllegalArgumentException e) {
            throw new ParseException("Isi tautan VMess bukan JSON yang valid.");
        }

        ProxyConfig c = new ProxyConfig();
        c.protocol = "vmess";
        c.name = Json.str(m, "ps").trim();
        c.address = Json.str(m, "add").trim();
        c.port = Json.integer(m, "port", 0);
        c.uuid = Json.str(m, "id").trim();
        c.alterId = Json.integer(m, "aid", 0);
        c.cipher = Json.str(m, "scy", "auto").trim().toLowerCase();
        c.transport = normalizeTransport(Json.str(m, "net", "tcp"));
        c.headerType = Json.str(m, "type").trim().toLowerCase();
        c.host = Json.str(m, "host").trim();
        c.path = Json.str(m, "path").trim();
        String tls = Json.str(m, "tls").trim().toLowerCase();
        c.security = tls.isEmpty() ? "none" : tls;
        c.sni = Json.str(m, "sni").trim();
        c.alpn = Json.str(m, "alpn").trim();
        c.fingerprint = Json.str(m, "fp").trim();
        c.serviceName = "grpc".equals(c.transport) ? c.path : "";
        validate(c);
        return c;
    }

    // ---------------- VLESS ----------------

    private static ProxyConfig parseVless(String body) throws ParseException {
        String rest = body.trim();
        String fragment = "";
        int hash = rest.indexOf('#');
        if (hash >= 0) {
            fragment = urlDecode(rest.substring(hash + 1));
            rest = rest.substring(0, hash);
        }
        String query = "";
        int q = rest.indexOf('?');
        if (q >= 0) {
            query = rest.substring(q + 1);
            rest = rest.substring(0, q);
        }
        int at = rest.lastIndexOf('@');
        if (at <= 0) throw new ParseException("Format tautan VLESS tidak valid: UUID dan alamat server tidak ditemukan.");
        String uuid = urlDecode(rest.substring(0, at)).trim();
        String hostPort = rest.substring(at + 1).trim();

        String host;
        int port;
        if (hostPort.startsWith("[")) { // IPv6 literal
            int close = hostPort.indexOf(']');
            if (close < 0) throw new ParseException("Alamat IPv6 pada tautan VLESS tidak valid.");
            host = hostPort.substring(1, close);
            String tail = hostPort.substring(close + 1);
            if (!tail.startsWith(":")) throw new ParseException("Port server tidak ditemukan pada tautan VLESS.");
            port = parsePort(tail.substring(1));
        } else {
            int colon = hostPort.lastIndexOf(':');
            if (colon <= 0) throw new ParseException("Port server tidak ditemukan pada tautan VLESS.");
            host = hostPort.substring(0, colon);
            port = parsePort(hostPort.substring(colon + 1));
        }

        Map<String, String> params = parseQuery(query);

        if (isTruthy(params.get("allowInsecure")) || isTruthy(params.get("insecure"))) {
            throw new ParseException("Tautan ditolak: allowInsecure tidak diizinkan karena mematikan verifikasi sertifikat TLS.");
        }

        ProxyConfig c = new ProxyConfig();
        c.protocol = "vless";
        c.name = fragment.trim();
        c.address = host.trim();
        c.port = port;
        c.uuid = uuid;
        c.cipher = param(params, "encryption", "none");
        c.flow = param(params, "flow", "");
        c.transport = normalizeTransport(param(params, "type", "tcp"));
        c.headerType = param(params, "headerType", "").toLowerCase();
        c.host = param(params, "host", "");
        c.path = param(params, "path", "");
        c.serviceName = param(params, "serviceName", "");
        c.security = param(params, "security", "none").toLowerCase();
        c.sni = param(params, "sni", "");
        c.alpn = param(params, "alpn", "");
        c.fingerprint = param(params, "fp", "");
        c.publicKey = param(params, "pbk", "");
        c.shortId = param(params, "sid", "");
        c.spiderX = param(params, "spx", "");

        if ("none".equals(c.security)) {
            throw new ParseException("Tautan VLESS tanpa TLS/REALITY ditolak: lalu lintasnya tidak terenkripsi.");
        }
        validate(c);
        return c;
    }

    // ---------------- validasi bersama ----------------

    private static void validate(ProxyConfig c) throws ParseException {
        if (c.address.isEmpty()) throw new ParseException("Alamat server kosong.");
        if (c.address.contains(" ") || c.address.contains("/")) {
            throw new ParseException("Alamat server tidak valid: " + c.address);
        }
        if (c.port < 1 || c.port > 65535) {
            throw new ParseException("Port server tidak valid: " + c.port + " (harus 1-65535).");
        }
        try {
            UUID.fromString(c.uuid);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ParseException("UUID tidak valid. Periksa kembali tautan dari penyedia proxy.");
        }
        switch (c.transport) {
            case "tcp": case "ws": case "grpc": case "xhttp":
            case "httpupgrade": case "kcp":
                break;
            default:
                throw new ParseException("Transport tidak didukung: " + c.transport
                        + ". Yang didukung: tcp, ws, grpc, xhttp, httpupgrade, kcp.");
        }
        switch (c.security) {
            case "tls": case "reality": case "none":
                break;
            default:
                throw new ParseException("Mode keamanan tidak didukung: " + c.security
                        + ". Yang didukung: tls, reality, none.");
        }
        if ("reality".equals(c.security)) {
            if (c.publicKey.isEmpty()) {
                throw new ParseException("REALITY membutuhkan kunci publik (pbk), tetapi tautan tidak memuatnya.");
            }
            if (c.sni.isEmpty()) c.sni = c.host;
            if (c.sni.isEmpty()) {
                throw new ParseException("REALITY membutuhkan SNI, tetapi tautan tidak memuatnya.");
            }
            if (c.fingerprint.isEmpty()) c.fingerprint = "chrome";
        }
        if ("grpc".equals(c.transport) && c.serviceName.isEmpty()) {
            c.serviceName = c.path;
        }
        if (c.name.isEmpty()) c.name = c.address + ":" + c.port;
    }

    private static String normalizeTransport(String raw) {
        String t = raw == null ? "tcp" : raw.trim().toLowerCase();
        switch (t) {
            case "": case "raw": return "tcp";
            case "websocket": return "ws";
            case "splithttp": return "xhttp";
            case "http-upgrade": return "httpupgrade";
            case "mkcp": return "kcp";
            default: return t;
        }
    }

    private static int parsePort(String raw) throws ParseException {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new ParseException("Port server tidak valid: " + raw);
        }
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) return map;
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            if (eq < 0) {
                map.put(urlDecode(pair), "");
            } else {
                map.put(urlDecode(pair.substring(0, eq)), urlDecode(pair.substring(eq + 1)));
            }
        }
        return map;
    }

    private static String param(Map<String, String> params, String key, String fallback) {
        String v = params.get(key);
        return v == null ? fallback : v.trim();
    }

    private static boolean isTruthy(String v) {
        return v != null && ("1".equals(v.trim()) || "true".equalsIgnoreCase(v.trim()));
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return s;
        }
    }

    /** Decode persen tanpa mengubah '+' menjadi spasi (untuk kredensial). */
    private static String urlDecodeComponent(String s) {
        return urlDecode(s.replace("+", "%2B"));
    }

    /**
     * Pecah teks impor massal menjadi daftar proxy, satu per baris.
     * Campuran vmess/vless/http/socks5/empat-kolom diterima; baris kosong
     * dan komentar (#...) dilewati. Baris yang memuat beberapa tautan
     * terpisah spasi juga dipecah.
     */
    public static List<String> splitBulkLinks(String text) {
        List<String> links = new ArrayList<>();
        if (text == null) return links;
        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.endsWith(",") || line.endsWith(";")) {
                line = line.substring(0, line.length() - 1).trim();
            }
            if (looksLikeProxyLink(line)) {
                links.add(line);
                continue;
            }
            for (String token : line.split("\\s+")) {
                String t = token.trim();
                if (t.endsWith(",") || t.endsWith(";")) {
                    t = t.substring(0, t.length() - 1);
                }
                if (looksLikeProxyLink(t)) links.add(t);
            }
        }
        return links;
    }
}
