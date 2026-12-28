package com.mfxnan.musemulti.model;

import com.mfxnan.musemulti.proxy.Json;

import java.util.Map;
import java.util.UUID;

/** Satu akun Muse = satu profil WebView terpisah. */
public final class Account {
    public String id = UUID.randomUUID().toString();
    public String name = "";
    public String note = "";
    public String tag = "";
    public boolean pinned = false;
    /** id profil proxy, "" = ikuti default, "direct" = langsung tanpa proxy. */
    public String proxyId = "";
    public boolean desktopMode = false;
    public int zoomPercent = 100;
    /** Nama akun Muse terdeteksi dari halaman setelah login ("" = belum). */
    public String detectedName = "";
    /** URL avatar https akun Muse terdeteksi ("" = belum). */
    public String detectedAvatarUrl = "";
    /** Email profil terdeteksi, hanya fallback tampilan ("" = belum). */
    public String detectedEmail = "";
    /**
     * True bila nama akun ditetapkan manual oleh user (saat tambah akun
     * dengan nama sendiri atau ganti nama). Nama manual tidak ditimpa
     * deteksi; mengosongkan nama saat ganti nama mengembalikan ke
     * nama terdeteksi otomatis.
     */
    public boolean manualName = false;

    /**
     * Nama yang ditampilkan di chip/sidebar/bar atas:
     * nama manual user > nama Muse terdeteksi > nama bawaan ("Akun N").
     */
    public String displayName() {
        if (manualName && name != null && !name.trim().isEmpty()) return name;
        if (detectedName != null && !detectedName.trim().isEmpty()) {
            return detectedName;
        }
        return name == null ? "" : name;
    }

    /** Inisial untuk avatar fallback (huruf pertama nama tampilan). */
    public String initial() {
        String display = displayName().trim();
        if (display.isEmpty()) return "?";
        return display.substring(0, 1).toUpperCase();
    }

    public String profileName() {
        return "acct_" + id.replace("-", "");
    }

    public Map<String, Object> toJson() {
        return Json.obj(
                "id", id,
                "name", name,
                "note", note,
                "tag", tag,
                "pinned", pinned,
                "proxyId", proxyId,
                "desktopMode", desktopMode,
                "zoomPercent", zoomPercent,
                "detectedName", detectedName,
                "detectedAvatarUrl", detectedAvatarUrl,
                "detectedEmail", detectedEmail,
                "manualName", manualName);
    }

    public static Account fromJson(Map<String, Object> m) {
        Account a = new Account();
        a.id = Json.str(m, "id", a.id);
        a.name = Json.str(m, "name");
        a.note = Json.str(m, "note");
        a.tag = Json.str(m, "tag");
        a.pinned = Json.bool(m, "pinned", false);
        a.proxyId = Json.str(m, "proxyId");
        a.desktopMode = Json.bool(m, "desktopMode", false);
        a.zoomPercent = Json.integer(m, "zoomPercent", 100);
        a.detectedName = Json.str(m, "detectedName");
        a.detectedAvatarUrl = Json.str(m, "detectedAvatarUrl");
        a.detectedEmail = Json.str(m, "detectedEmail");
        a.manualName = Json.bool(m, "manualName", false);
        return a;
    }
}
