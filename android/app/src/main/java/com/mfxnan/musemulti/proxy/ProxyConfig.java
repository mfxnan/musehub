package com.mfxnan.musemulti.proxy;

/** Hasil parse satu proxy vmess/vless/http/socks5. */
public final class ProxyConfig {
    public String protocol = "";      // "vmess" | "vless" | "http" | "socks"
    public String name = "";          // nama tampilan dari tautan
    public String address = "";       // host server
    public int port = 0;
    public String uuid = "";
    public String username = "";      // http/socks
    public String password = "";      // http/socks; jangan pernah ditampilkan
    public int alterId = 0;           // vmess
    public String cipher = "auto";    // vmess security / vless encryption
    public String flow = "";          // vless
    public String transport = "tcp";  // tcp|ws|grpc|xhttp|httpupgrade|kcp
    public String headerType = "";    // type (tcp/kcp header)
    public String host = "";          // Host header / xhttp host
    public String path = "";          // path ws/xhttp/httpupgrade, seed kcp
    public String serviceName = "";   // grpc
    public String security = "none";  // tls|reality|none
    public String sni = "";
    public String alpn = "";          // koma-terpisah
    public String fingerprint = "";
    public String publicKey = "";     // reality pbk
    public String shortId = "";       // reality sid
    public String spiderX = "";       // reality spx

    public boolean isHttpOrSocks() {
        return "http".equals(protocol) || "socks".equals(protocol);
    }

    /** Ringkasan aman untuk UI/log: kata sandi tidak pernah ikut. */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(protocol.toUpperCase()).append(' ').append(address).append(':').append(port);
        if (isHttpOrSocks()) {
            if (!username.isEmpty()) {
                sb.append(" · ").append(username).append(":••••");
            }
            return sb.toString();
        }
        sb.append(" · ").append(transport);
        if (!"none".equals(security)) sb.append('/').append(security);
        return sb.toString();
    }
}
