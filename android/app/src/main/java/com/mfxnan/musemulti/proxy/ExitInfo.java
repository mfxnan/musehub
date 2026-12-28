package com.mfxnan.musemulti.proxy;

import java.util.Locale;
import java.util.Map;

/**
 * Info IP keluar satu profil proxy (negara/kota/ISP), diambil lewat
 * proxy itu sendiri. Murni logika pemetaan agar bisa diuji offline.
 */
public class ExitInfo {

    public String ip = "";
    public String countryCode = ""; // ISO 3166-1 alpha-2, mis. "US"
    public String city = "";
    public String isp = "";

    public boolean isKnown() {
        return !countryCode.isEmpty() || !ip.isEmpty();
    }

    /** Nama negara Bahasa Indonesia dari kode, atau kodenya bila tak dikenal. */
    public String countryName() {
        return countryName(countryCode);
    }

    public static String countryName(String code) {
        if (code == null || code.length() != 2) return code == null ? "" : code;
        String name = new Locale("", code.toUpperCase(Locale.US))
                .getDisplayCountry(new Locale("id"));
        return name == null || name.isEmpty() ? code.toUpperCase(Locale.US) : name;
    }

    /** Emoji bendera dari kode negara dua huruf, "" bila tidak valid. */
    public static String flagEmoji(String code) {
        if (code == null || code.length() != 2) return "";
        String upper = code.toUpperCase(Locale.US);
        char a = upper.charAt(0);
        char b = upper.charAt(1);
        if (a < 'A' || a > 'Z' || b < 'A' || b > 'Z') return "";
        int base = 0x1F1E6;
        return new String(Character.toChars(base + (a - 'A')))
                + new String(Character.toChars(base + (b - 'A')));
    }

    public String flag() {
        return flagEmoji(countryCode);
    }

    /**
     * Label negara untuk daftar/pemilih proxy:
     * "🇺🇸 Amerika Serikat · Chicago" atau "negara belum diketahui".
     */
    public String countryLabel() {
        if (countryCode.isEmpty()) return "negara belum diketahui";
        StringBuilder sb = new StringBuilder();
        String flag = flag();
        if (!flag.isEmpty()) sb.append(flag).append(' ');
        sb.append(countryName());
        if (!city.isEmpty()) sb.append(" · ").append(city);
        return sb.toString();
    }

    /** Ringkasan lengkap: IP · bendera negara, kota · ISP. */
    public String describe() {
        StringBuilder sb = new StringBuilder(ip);
        if (!countryCode.isEmpty() || !city.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(countryLabel());
        }
        if (!isp.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(isp);
        }
        return sb.toString();
    }

    /** Petakan balasan ipinfo.io/json (+ IP dari ipify bila ada). */
    public static ExitInfo fromIpInfo(String ipifyIp, Map<String, Object> ipInfo) {
        ExitInfo info = new ExitInfo();
        if (ipifyIp != null) info.ip = ipifyIp.trim();
        if (ipInfo != null) {
            if (info.ip.isEmpty()) info.ip = Json.str(ipInfo, "ip");
            String country = Json.str(ipInfo, "country");
            info.countryCode = country == null ? ""
                    : country.trim().toUpperCase(Locale.US);
            info.city = Json.str(ipInfo, "city");
            info.isp = Json.str(ipInfo, "org");
        }
        return info;
    }
}
