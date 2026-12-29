package com.mfxnan.musemulti.store;

import android.content.Context;
import android.content.SharedPreferences;

import com.mfxnan.musemulti.model.Account;
import com.mfxnan.musemulti.model.ProxyProfile;
import com.mfxnan.musemulti.proxy.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Seluruh data aplikasi: daftar akun, profil proxy (terenkripsi KeyStore),
 * dan pengaturan. Backup hanya mengekspor akun + profil proxy, tanpa cookie.
 */
public final class AppData {

    public static final int MAX_PROXY_PROFILES = 30;
    public static final String DIRECT = "direct";

    public final List<Account> accounts = new ArrayList<>();
    public final List<ProxyProfile> proxyProfiles = new ArrayList<>();

    // pengaturan (SharedPreferences biasa)
    public boolean darkTheme = false;
    public String defaultProxyId = DIRECT; // warisan lama; selalu DIRECT sejak aturan satu-proxy-satu-akun
    public boolean autoSwitch = true;
    public String pinHash = "";
    public String lastAccountId = "";
    /** Sidebar daftar akun terbuka; default tertutup agar WebView lega. */
    public boolean sidebarOpen = false;
    public final List<Map<String, Object>> downloadHistory = new ArrayList<>();

    private final SecureStore secure;
    private final SharedPreferences prefs;

    public AppData(Context context) {
        this.secure = new SecureStore(context);
        this.prefs = secure.prefs();
        load();
    }

    private void load() {
        // Migrasi sekali (v2.2): preferensi lama bisa terlanjur gelap
        // sebelum default terang sky-blue ditegaskan. Paksa terang satu
        // kali, lalu pilihan toggle pengguna dihormati seterusnya.
        if (prefs.getInt("themeV", 0) < 1) {
            darkTheme = false;
            prefs.edit().putBoolean("darkTheme", false).putInt("themeV", 1).apply();
        } else {
            darkTheme = prefs.getBoolean("darkTheme", false);
        }
        defaultProxyId = prefs.getString("defaultProxyId", DIRECT);
        autoSwitch = prefs.getBoolean("autoSwitch", true);
        pinHash = prefs.getString("pinHash", "");
        lastAccountId = prefs.getString("lastAccountId", "");
        sidebarOpen = prefs.getBoolean("sidebarOpen", false);

        String accountsJson = secure.getEncrypted("accounts");
        if (accountsJson != null) {
            try {
                Object parsed = Json.parse(accountsJson);
                if (parsed instanceof List) {
                    for (Object item : (List<?>) parsed) {
                        if (item instanceof Map) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> m = (Map<String, Object>) item;
                            accounts.add(Account.fromJson(m));
                        }
                    }
                }
            } catch (Exception ignored) {
                // data rusak: mulai dari kosong daripada crash
            }
        }
        String profilesJson = secure.getEncrypted("proxyProfiles");
        if (profilesJson != null) {
            try {
                Object parsed = Json.parse(profilesJson);
                if (parsed instanceof List) {
                    for (Object item : (List<?>) parsed) {
                        if (item instanceof Map) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> m = (Map<String, Object>) item;
                            proxyProfiles.add(ProxyProfile.fromJson(m));
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        String historyJson = prefs.getString("downloadHistory", "");
        if (!historyJson.isEmpty()) {
            try {
                Object parsed = Json.parse(historyJson);
                if (parsed instanceof List) {
                    for (Object item : (List<?>) parsed) {
                        if (item instanceof Map) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> m = (Map<String, Object>) item;
                            downloadHistory.add(m);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    public void saveAccounts() {
        List<Object> list = new ArrayList<>();
        for (Account a : accounts) list.add(a.toJson());
        secure.putEncrypted("accounts", Json.write(list));
    }

    public void saveProxyProfiles() {
        List<Object> list = new ArrayList<>();
        for (ProxyProfile p : proxyProfiles) list.add(p.toJson());
        secure.putEncrypted("proxyProfiles", Json.write(list));
    }

    public void saveSettings() {
        prefs.edit()
                .putBoolean("darkTheme", darkTheme)
                .putString("defaultProxyId", defaultProxyId)
                .putBoolean("autoSwitch", autoSwitch)
                .putString("pinHash", pinHash)
                .putString("lastAccountId", lastAccountId)
                .putBoolean("sidebarOpen", sidebarOpen)
                .apply();
    }

    public void saveDownloadHistory() {
        prefs.edit().putString("downloadHistory", Json.write(new ArrayList<>(downloadHistory))).apply();
    }

    public Account accountById(String id) {
        for (Account a : accounts) if (a.id.equals(id)) return a;
        return null;
    }

    public ProxyProfile profileById(String id) {
        if (id == null) return null;
        for (ProxyProfile p : proxyProfiles) if (p.id.equals(id)) return p;
        return null;
    }

    /**
     * Profil proxy efektif untuk akun: hanya pilihan eksplisit akun itu.
     * Satu profil hanya untuk satu akun, jadi tidak ada lagi proxy
     * default bersama; akun tanpa pilihan berjalan Langsung.
     * Null = langsung.
     */
    public ProxyProfile effectiveProfile(Account account) {
        String choice = account == null ? "" : account.proxyId;
        if (choice == null || choice.isEmpty() || DIRECT.equals(choice)) {
            return null;
        }
        return profileById(choice);
    }

    /** JSON backup: akun + profil proxy saja. Cookie sesi tidak pernah ikut. */
    public String exportJson() {
        List<Object> acc = new ArrayList<>();
        for (Account a : accounts) acc.add(a.toJson());
        List<Object> prof = new ArrayList<>();
        for (ProxyProfile p : proxyProfiles) prof.add(p.toJson());
        return Json.write(Json.obj(
                "app", "MuseMulti",
                "version", 1,
                "accounts", acc,
                "proxyProfiles", prof,
                "defaultProxyId", defaultProxyId));
    }

    /** Impor backup; mengembalikan [jumlahAkun, jumlahProfil] yang masuk. */
    public int[] importJson(String json) {
        Map<String, Object> root = Json.parseObject(json);
        int accCount = 0;
        int profCount = 0;
        Object acc = root.get("accounts");
        if (acc instanceof List) {
            for (Object item : (List<?>) acc) {
                if (item instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Account a = Account.fromJson((Map<String, Object>) item);
                    if (accountById(a.id) == null) {
                        accounts.add(a);
                        accCount++;
                    }
                }
            }
        }
        Object prof = root.get("proxyProfiles");
        if (prof instanceof List) {
            for (Object item : (List<?>) prof) {
                if (item instanceof Map && proxyProfiles.size() < MAX_PROXY_PROFILES) {
                    @SuppressWarnings("unchecked")
                    ProxyProfile p = ProxyProfile.fromJson((Map<String, Object>) item);
                    boolean duplicate = false;
                    for (ProxyProfile existing : proxyProfiles) {
                        if (existing.link.equals(p.link)) { duplicate = true; break; }
                    }
                    if (!duplicate) {
                        proxyProfiles.add(p);
                        profCount++;
                    }
                }
            }
        }
        saveAccounts();
        saveProxyProfiles();
        return new int[]{accCount, profCount};
    }
}
