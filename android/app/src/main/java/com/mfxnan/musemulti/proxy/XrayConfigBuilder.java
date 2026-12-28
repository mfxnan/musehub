package com.mfxnan.musemulti.proxy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Membangkitkan config JSON Xray-core dari ProxyConfig hasil parse.
 * Inbound SOCKS5 lokal di 127.0.0.1; semua lalu lintas keluar lewat
 * outbound proxy (tidak ada jalur langsung dari dalam Xray).
 */
public final class XrayConfigBuilder {

    private XrayConfigBuilder() {}

    public static String build(ProxyConfig c, int socksPort) {
        Map<String, Object> outbound;
        if (c.isHttpOrSocks()) {
            // Outbound HTTP/SOCKS5 Xray: servers[{address,port,users[]}].
            Map<String, Object> server = Json.obj(
                    "address", c.address,
                    "port", c.port,
                    "users", c.username.isEmpty() ? null : Json.arr(Json.obj(
                            "user", c.username,
                            "pass", c.password)));
            outbound = Json.obj(
                    "tag", "proxy",
                    "protocol", c.protocol,
                    "settings", Json.obj("servers", Json.arr(server)));
        } else {
        Map<String, Object> user;
        Map<String, Object> settings;
        if ("vmess".equals(c.protocol)) {
            user = Json.obj(
                    "id", c.uuid,
                    "alterId", c.alterId,
                    "security", c.cipher.isEmpty() ? "auto" : c.cipher);
            settings = Json.obj("vnext", Json.arr(Json.obj(
                    "address", c.address,
                    "port", c.port,
                    "users", Json.arr(user))));
        } else {
            user = Json.obj(
                    "id", c.uuid,
                    "encryption", c.cipher.isEmpty() ? "none" : c.cipher,
                    "flow", c.flow.isEmpty() ? null : c.flow);
            settings = Json.obj("vnext", Json.arr(Json.obj(
                    "address", c.address,
                    "port", c.port,
                    "users", Json.arr(user))));
        }

        outbound = Json.obj(
                "tag", "proxy",
                "protocol", c.protocol,
                "settings", settings,
                "streamSettings", streamSettings(c));
        }

        Map<String, Object> root = Json.obj(
                "log", Json.obj("loglevel", "warning"),
                "inbounds", Json.arr(Json.obj(
                        "tag", "socks-in",
                        "listen", "127.0.0.1",
                        "port", socksPort,
                        "protocol", "socks",
                        "settings", Json.obj("auth", "noauth", "udp", false))),
                "outbounds", Json.arr(
                        outbound,
                        Json.obj("tag", "blocked", "protocol", "blackhole")),
                "routing", Json.obj(
                        "domainStrategy", "AsIs",
                        "rules", Json.arr(Json.obj(
                                "type", "field",
                                "inboundTag", Json.arr("socks-in"),
                                "outboundTag", "proxy"))));
        return Json.write(root);
    }

    private static Map<String, Object> streamSettings(ProxyConfig c) {
        Map<String, Object> stream = Json.obj(
                "network", c.transport,
                "security", c.security);

        switch (c.transport) {
            case "ws":
                stream.put("wsSettings", Json.obj(
                        "path", c.path.isEmpty() ? "/" : c.path,
                        "headers", c.host.isEmpty() ? null : Json.obj("Host", c.host)));
                break;
            case "grpc":
                stream.put("grpcSettings", Json.obj(
                        "serviceName", c.serviceName,
                        "multiMode", false));
                break;
            case "xhttp":
                stream.put("xhttpSettings", Json.obj(
                        "path", c.path.isEmpty() ? "/" : c.path,
                        "host", c.host.isEmpty() ? null : c.host,
                        "mode", "auto"));
                break;
            case "httpupgrade":
                stream.put("httpupgradeSettings", Json.obj(
                        "path", c.path.isEmpty() ? "/" : c.path,
                        "host", c.host.isEmpty() ? null : c.host));
                break;
            case "kcp":
                stream.put("kcpSettings", Json.obj(
                        "header", Json.obj("type", c.headerType.isEmpty() ? "none" : c.headerType),
                        "seed", c.path.isEmpty() ? null : c.path));
                break;
            case "tcp":
            default:
                if ("http".equals(c.headerType)) {
                    List<Object> paths = new ArrayList<>();
                    paths.add(c.path.isEmpty() ? "/" : c.path);
                    Map<String, Object> request = Json.obj(
                            "version", "1.1",
                            "method", "GET",
                            "path", paths,
                            "headers", c.host.isEmpty() ? null
                                    : Json.obj("Host", Json.arr(c.host)));
                    stream.put("tcpSettings", Json.obj(
                            "header", Json.obj("type", "http", "request", request)));
                }
                break;
        }

        if ("tls".equals(c.security)) {
            List<Object> alpn = null;
            if (!c.alpn.isEmpty()) {
                alpn = new ArrayList<>();
                for (String a : c.alpn.split(",")) {
                    String t = a.trim();
                    if (!t.isEmpty()) alpn.add(t);
                }
                if (alpn.isEmpty()) alpn = null;
            }
            stream.put("tlsSettings", Json.obj(
                    "serverName", c.sni.isEmpty() ? c.address : c.sni,
                    "alpn", alpn,
                    "fingerprint", c.fingerprint.isEmpty() ? null : c.fingerprint,
                    "allowInsecure", false));
        } else if ("reality".equals(c.security)) {
            stream.put("realitySettings", Json.obj(
                    "serverName", c.sni,
                    "fingerprint", c.fingerprint.isEmpty() ? "chrome" : c.fingerprint,
                    "publicKey", c.publicKey,
                    "shortId", c.shortId,
                    "spiderX", c.spiderX.isEmpty() ? null : c.spiderX));
        }
        return stream;
    }
}
