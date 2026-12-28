package com.mfxnan.musemulti.proxy;

import com.mfxnan.musemulti.model.ProxyProfile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Hapus profil proxy duplikat berdasarkan address:port yang sama,
 * menyimpan yang pertama. Kasus khas: daftar yang sama diimpor dua kali
 * sebagai HTTP dan sebagai SOCKS5 sehingga jadi dua kali lipat profil.
 */
public final class ProxyDedupe {

    public static final class Result {
        public final List<ProxyProfile> kept = new ArrayList<>();
        public final List<ProxyProfile> removed = new ArrayList<>();
        /** id profil terhapus -> id profil yang dipertahankan. */
        public final Map<String, String> remap = new HashMap<>();
    }

    private ProxyDedupe() {}

    public static Result dedupeByAddressPort(List<ProxyProfile> profiles) {
        Result result = new Result();
        Set<String> seen = new HashSet<>();
        Map<String, String> keptIdByKey = new HashMap<>();
        for (ProxyProfile profile : profiles) {
            String key = addressPortKey(profile);
            if (key != null && seen.contains(key)) {
                result.removed.add(profile);
                result.remap.put(profile.id, keptIdByKey.get(key));
            } else {
                if (key != null) {
                    seen.add(key);
                    keptIdByKey.put(key, profile.id);
                }
                result.kept.add(profile);
            }
        }
        return result;
    }

    /**
     * Kunci address:port (host huruf kecil), atau null bila tautan tidak
     * terbaca — profil rusak tidak pernah dianggap duplikat.
     */
    static String addressPortKey(ProxyProfile profile) {
        try {
            ProxyConfig config = ProxyLinkParser.parse(profile.link);
            if (config.address == null || config.address.isEmpty() || config.port <= 0) {
                return null;
            }
            return config.address.toLowerCase(Locale.US) + ":" + config.port;
        } catch (Exception e) {
            return null;
        }
    }
}
