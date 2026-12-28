package com.mfxnan.musemulti.model;

import com.mfxnan.musemulti.proxy.ExitInfo;
import com.mfxnan.musemulti.proxy.Json;

import java.util.Map;
import java.util.UUID;

/**
 * Satu profil proxy tersimpan (tautan vmess/vless/http/socks5 dalam bentuk
 * baku, terenkripsi saat disimpan; kata sandi di dalamnya tidak pernah
 * ditampilkan di UI/log).
 */
public final class ProxyProfile {
    public String id = UUID.randomUUID().toString();
    public String name = "";
    public String link = "";
    public long lastLatencyMs = -1;   // -1 = belum dites, -2 = gagal
    public String lastTestReason = ""; // alasan gagal tes terakhir (tanpa kata sandi)
    public String lastExitInfo = "";  // ringkasan IP keluar hasil cek terakhir
    // Info negara dari IP keluar lewat proxy ini (terisi setelah tes).
    public String exitIp = "";
    public String exitCountryCode = ""; // ISO alpha-2, mis. "US"
    public String exitCity = "";
    public String exitIsp = "";

    /** Simpan info IP keluar terbaru; ringkasan ikut diperbarui. */
    public void applyExitInfo(ExitInfo info) {
        if (info == null || !info.isKnown()) return;
        exitIp = info.ip;
        exitCountryCode = info.countryCode;
        exitCity = info.city;
        exitIsp = info.isp;
        lastExitInfo = info.describe();
    }

    public ExitInfo exitInfo() {
        ExitInfo info = new ExitInfo();
        info.ip = exitIp;
        info.countryCode = exitCountryCode;
        info.city = exitCity;
        info.isp = exitIsp;
        return info;
    }

    /** "🇺🇸 Amerika Serikat · Chicago" / "negara belum diketahui". */
    public String countryLabel() {
        return exitInfo().countryLabel();
    }

    public Map<String, Object> toJson() {
        return Json.obj(
                "id", id,
                "name", name,
                "link", link,
                "lastLatencyMs", lastLatencyMs,
                "lastTestReason", lastTestReason,
                "lastExitInfo", lastExitInfo,
                "exitIp", exitIp,
                "exitCountryCode", exitCountryCode,
                "exitCity", exitCity,
                "exitIsp", exitIsp);
    }

    public static ProxyProfile fromJson(Map<String, Object> m) {
        ProxyProfile p = new ProxyProfile();
        p.id = Json.str(m, "id", p.id);
        p.name = Json.str(m, "name");
        p.link = Json.str(m, "link");
        Object lat = m.get("lastLatencyMs");
        p.lastLatencyMs = lat instanceof Number ? ((Number) lat).longValue() : -1;
        // data lama (sebelum v1.2) tidak punya field ini: default kosong
        p.lastTestReason = Json.str(m, "lastTestReason");
        p.lastExitInfo = Json.str(m, "lastExitInfo");
        // data lama tidak punya info negara terstruktur: default kosong,
        // terisi otomatis setelah Tes/Tes semua berikutnya.
        p.exitIp = Json.str(m, "exitIp");
        p.exitCountryCode = Json.str(m, "exitCountryCode");
        p.exitCity = Json.str(m, "exitCity");
        p.exitIsp = Json.str(m, "exitIsp");
        return p;
    }
}
