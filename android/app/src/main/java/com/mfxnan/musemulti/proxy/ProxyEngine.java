package com.mfxnan.musemulti.proxy;

import android.content.Context;
import android.util.Log;

import com.mfxnan.musemulti.model.ProxyProfile;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mesin proxy per profil.
 *
 * - VMess/VLESS: proses Xray-core resmi (biner anak) dengan inbound
 *   SOCKS5 lokal; rute lokal meneruskan ke sana.
 * - HTTP/SOCKS5: jalur langsung tanpa Xray — rute lokal chaining ke
 *   upstream (CONNECT+auth atau SOCKS5+auth).
 *
 * Juga cek kesehatan/latensi (hasil terstruktur dengan alasan gagal)
 * dan cek IP keluar.
 */
public final class ProxyEngine {

    private static final String TAG = "ProxyEngine";
    private static final int LOG_TAIL_LINES = 8;

    private final Context context;
    private final Map<String, RunningXray> running = new ConcurrentHashMap<>();
    private final Map<String, Deque<String>> logTails = new ConcurrentHashMap<>();
    private final Map<String, String> lastStartErrors = new ConcurrentHashMap<>();

    private static final class RunningXray {
        Process process;
        int socksPort;
        File configFile;
    }

    /** Hasil menentukan rute satu profil: rute siap pakai atau alasan gagal. */
    public static final class RouteResult {
        public final LocalProxyServer.Route route; // null bila gagal
        public final String error;                 // "" bila sukses

        private RouteResult(LocalProxyServer.Route route, String error) {
            this.route = route;
            this.error = error == null ? "" : error;
        }

        static RouteResult ok(LocalProxyServer.Route route) {
            return new RouteResult(route, "");
        }

        static RouteResult fail(String error) {
            return new RouteResult(null, error);
        }
    }

    public ProxyEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    /** Path biner Xray hasil ekstrak jniLibs, atau null bila tidak disertakan. */
    public File xrayBinary() {
        File binary = new File(context.getApplicationInfo().nativeLibraryDir, "libxray.so");
        return binary.exists() ? binary : null;
    }

    public boolean engineAvailable() {
        return xrayBinary() != null;
    }

    public boolean isRunning(String profileId) {
        RunningXray r = running.get(profileId);
        return r != null && r.process.isAlive();
    }

    public int socksPortOf(String profileId) {
        RunningXray r = running.get(profileId);
        return r == null ? -1 : r.socksPort;
    }

    /**
     * Tentukan rute lokal untuk profil ini. HTTP/SOCKS5 langsung jadi
     * rute upstream (tanpa Xray, tanpa menunggu). VMess/VLESS menyalakan
     * Xray bila perlu (memblokir sampai port siap/gagal) — panggil dari
     * thread latar.
     */
    public RouteResult routeFor(ProxyProfile profile) {
        ProxyConfig config;
        try {
            config = ProxyLinkParser.parse(profile.link);
        } catch (ProxyLinkParser.ParseException e) {
            return RouteResult.fail("tautan profil tidak valid: " + e.getMessage());
        }
        if (config.isHttpOrSocks()) {
            return RouteResult.ok(
                    LocalProxyServer.Route.upstream(config, profile.name, profile.id));
        }
        int socksPort = ensureRunning(profile, config);
        if (socksPort <= 0) {
            String error = lastStartErrors.get(profile.id);
            return RouteResult.fail(error == null || error.isEmpty()
                    ? "mesin Xray gagal jalan" : error);
        }
        return RouteResult.ok(
                LocalProxyServer.Route.xraySocks(socksPort, profile.name, profile.id));
    }

    /**
     * Pastikan Xray untuk profil VMess/VLESS ini berjalan.
     * @return port SOCKS5 lokal, atau -1 bila gagal (alasan di
     *         {@link #lastStartError}).
     */
    public synchronized int ensureRunning(ProxyProfile profile) {
        ProxyConfig config;
        try {
            config = ProxyLinkParser.parse(profile.link);
        } catch (ProxyLinkParser.ParseException e) {
            lastStartErrors.put(profile.id,
                    "tautan profil tidak valid: " + e.getMessage());
            return -1;
        }
        if (config.isHttpOrSocks()) {
            // Jalur langsung: tidak ada proses Xray untuk profil ini.
            lastStartErrors.put(profile.id,
                    "profil HTTP/SOCKS5 berjalan langsung tanpa Xray");
            return -1;
        }
        return ensureRunning(profile, config);
    }

    private synchronized int ensureRunning(ProxyProfile profile, ProxyConfig config) {
        RunningXray existing = running.get(profile.id);
        if (existing != null && existing.process.isAlive()) return existing.socksPort;
        if (existing != null) running.remove(profile.id);

        File binary = xrayBinary();
        if (binary == null) {
            lastStartErrors.put(profile.id,
                    "biner Xray tidak disertakan dalam APK ini "
                            + "(profil VMess/VLESS tidak bisa jalan)");
            Log.w(TAG, "Biner Xray tidak disertakan dalam APK ini");
            return -1;
        }

        try {
            int socksPort = freePort();
            File dir = new File(context.getFilesDir(), "xray");
            if (!dir.exists()) dir.mkdirs();
            File configFile = new File(dir, "config-" + profile.id + ".json");
            try (FileOutputStream fos = new FileOutputStream(configFile)) {
                fos.write(XrayConfigBuilder.build(config, socksPort)
                        .getBytes(StandardCharsets.UTF_8));
            }

            ProcessBuilder pb = new ProcessBuilder(
                    binary.getAbsolutePath(), "run", "-config", configFile.getAbsolutePath());
            pb.directory(dir);
            pb.environment().put("XRAY_LOCATION_ASSET", dir.getAbsolutePath());
            pb.redirectErrorStream(true);
            Process process = pb.start();

            // Kuras output proses agar tidak memblokir; simpan ekor log
            // yang sudah dimasking untuk diagnostik.
            Thread drain = new Thread(() -> drainLog(profile.id, process, config),
                    "xray-log-" + profile.id);
            drain.setDaemon(true);
            drain.start();

            if (!waitForPort(socksPort, process, 6_000)) {
                boolean exited = !process.isAlive();
                // beri drain thread kesempatan membaca baris terakhir
                try { Thread.sleep(300); } catch (InterruptedException ignored) {}
                String tail = logTail(profile.id);
                lastStartErrors.put(profile.id,
                        (exited
                                ? "proses Xray berhenti sebelum siap"
                                : "Xray tidak membuka port SOCKS lokal dalam 6 detik")
                                + (tail.isEmpty() ? "" : "\nLog Xray terakhir:\n" + tail));
                Log.w(TAG, "Xray gagal start untuk profil " + profile.name);
                process.destroy();
                configFile.delete();
                return -1;
            }

            // Config memuat kredensial proxy; Xray sudah membacanya, jadi
            // berkasnya dihapus agar kata sandi tidak menetap di disk.
            configFile.delete();
            RunningXray r = new RunningXray();
            r.process = process;
            r.socksPort = socksPort;
            r.configFile = configFile;
            running.put(profile.id, r);
            lastStartErrors.remove(profile.id);
            return socksPort;
        } catch (IOException e) {
            lastStartErrors.put(profile.id,
                    "gagal menjalankan proses Xray: "
                            + ProxyTester.maskSecrets(String.valueOf(e.getMessage()), config));
            Log.w(TAG, "Gagal menjalankan Xray: " + e.getMessage());
            return -1;
        }
    }

    /** Alasan kegagalan start Xray terakhir untuk profil ini ("" bila tidak ada). */
    public String lastStartError(String profileId) {
        String error = lastStartErrors.get(profileId);
        return error == null ? "" : error;
    }

    /** Ekor log Xray profil ini, sudah dimasking dari kredensial. */
    public String logTail(String profileId) {
        Deque<String> tail = logTails.get(profileId);
        if (tail == null) return "";
        synchronized (tail) {
            return String.join("\n", tail);
        }
    }

    public synchronized void stop(String profileId) {
        RunningXray r = running.remove(profileId);
        if (r != null) {
            r.process.destroy();
            if (r.configFile != null) r.configFile.delete();
        }
    }

    public synchronized void stopAll() {
        for (String id : new HashMap<>(running).keySet()) stop(id);
    }

    private void drainLog(String profileId, Process process, ProxyConfig config) {
        Deque<String> tail = logTails.computeIfAbsent(profileId,
                k -> new ArrayDeque<>());
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String masked = ProxyTester.maskSecrets(line, config);
                Log.i(TAG, "xray: " + masked);
                synchronized (tail) {
                    tail.addLast(masked);
                    while (tail.size() > LOG_TAIL_LINES) tail.removeFirst();
                }
            }
        } catch (IOException ignored) {
        }
    }

    private boolean waitForPort(int port, Process process, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive()) return false;
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", port), 300);
                return true;
            } catch (IOException e) {
                try { Thread.sleep(150); } catch (InterruptedException ignored) {}
            }
        }
        return false;
    }

    private int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1,
                java.net.InetAddress.getByName("127.0.0.1"))) {
            return socket.getLocalPort();
        }
    }

    // ---------- cek kesehatan / latensi / IP ----------

    /**
     * Uji tembus satu profil dengan hasil terstruktur.
     * HTTP/SOCKS5 diuji langsung ke upstream (tanpa Xray);
     * VMess/VLESS lewat inbound SOCKS5 lokal Xray-nya.
     */
    public ProxyTestResult testProfile(ProxyProfile profile) {
        ProxyConfig config;
        try {
            config = ProxyLinkParser.parse(profile.link);
        } catch (ProxyLinkParser.ParseException e) {
            return ProxyTestResult.fail(
                    "tautan profil tidak valid: " + e.getMessage());
        }
        if (config.isHttpOrSocks()) {
            return ProxyTester.testDirect(config, ProxyTester.DEFAULT_TIMEOUT_MS);
        }
        int socksPort = ensureRunning(profile, config);
        if (socksPort <= 0) {
            String error = lastStartErrors.get(profile.id);
            return ProxyTestResult.fail(error == null || error.isEmpty()
                    ? "mesin Xray gagal jalan" : error);
        }
        return ProxyTester.testViaLocalSocks(socksPort, config,
                ProxyTester.DEFAULT_TIMEOUT_MS);
    }

    /** Latensi ms atau -1; dipertahankan untuk pemanggil lama. */
    public long testLatency(ProxyProfile profile) {
        ProxyTestResult result = testProfile(profile);
        return result.success ? result.latencyMs : -1;
    }

    /** Info IP keluar; country = nama negara, countryCode = kode ISO. */
    public static final class IpInfo extends ExitInfo {
        public String country = "";
    }

    /**
     * Cek IP keluar lewat proxy HTTP lokal (atau langsung bila localProxyPort
     * <= 0). Memakai api.ipify.org lalu ipinfo.io untuk kota/negara/ISP.
     */
    public IpInfo checkIp(int localProxyPort) {
        Proxy proxy = localProxyPort > 0
                ? new Proxy(Proxy.Type.HTTP,
                        new InetSocketAddress("127.0.0.1", localProxyPort))
                : Proxy.NO_PROXY;
        String ip = httpGet("https://api.ipify.org", proxy);
        Map<String, Object> json = null;
        String jsonText = httpGet("https://ipinfo.io/json", proxy);
        if (jsonText != null) {
            try {
                json = Json.parseObject(jsonText);
            } catch (IllegalArgumentException ignored) {
            }
        }
        ExitInfo base = ExitInfo.fromIpInfo(ip, json);
        IpInfo info = new IpInfo();
        info.ip = base.ip;
        info.countryCode = base.countryCode;
        info.country = base.countryName();
        info.city = base.city;
        info.isp = base.isp;
        return info;
    }

    /**
     * Cek IP keluar lewat satu profil proxy itu sendiri (bukan rute akun
     * yang sedang aktif, bukan IP asli): HTTP/SOCKS5 lewat jalur langsung
     * upstream, VMess/VLESS lewat inbound SOCKS Xray-nya. Memakai proxy
     * lokal sementara agar permintaan info IP benar-benar keluar dari
     * profil yang dites.
     */
    public IpInfo checkIpForProfile(ProxyProfile profile) {
        RouteResult result = routeFor(profile);
        if (result.route == null) return new IpInfo();
        LocalProxyServer temp = new LocalProxyServer();
        try {
            int port = temp.start();
            temp.setRoute(result.route);
            return checkIp(port);
        } catch (IOException e) {
            return new IpInfo();
        } finally {
            temp.stop();
        }
    }

    private String httpGet(String urlText, Proxy proxy) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlText).openConnection(proxy);
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);
            conn.setRequestProperty("User-Agent", "MuseHub/1.8");
            if (conn.getResponseCode() / 100 != 2) return null;
            try (InputStream in = conn.getInputStream()) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
                return out.toString("UTF-8");
            }
        } catch (IOException e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
