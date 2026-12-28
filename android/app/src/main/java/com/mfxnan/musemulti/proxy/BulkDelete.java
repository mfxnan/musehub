package com.mfxnan.musemulti.proxy;

import com.mfxnan.musemulti.model.Account;
import com.mfxnan.musemulti.model.ProxyProfile;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Logika pilih + hapus massal profil proxy, dipisah dari UI agar bisa
 * diuji: pilih semua/batal, pilih yang mati (indikator merah), dan
 * hapus terpilih sambil membersihkan penugasan akun/default agar tidak
 * ada yang menunjuk profil hantu.
 */
public final class BulkDelete {

    public static final class Result {
        public final List<ProxyProfile> removed = new ArrayList<>();
        public String newDefaultProxyId;
        public int accountsCleaned;
    }

    private BulkDelete() {}

    /** Id profil berindikator merah (tes terakhir gagal). */
    public static Set<String> selectDead(List<ProxyProfile> profiles) {
        Set<String> ids = new HashSet<>();
        for (ProxyProfile profile : profiles) {
            if (profile.lastLatencyMs == -2) ids.add(profile.id);
        }
        return ids;
    }

    public static Set<String> selectAll(List<ProxyProfile> profiles) {
        Set<String> ids = new HashSet<>();
        for (ProxyProfile profile : profiles) ids.add(profile.id);
        return ids;
    }

    /** True bila semua profil sedang terpilih (untuk label Batal pilih). */
    public static boolean allSelected(List<ProxyProfile> profiles,
                                      Set<String> selectedIds) {
        if (profiles.isEmpty()) return false;
        for (ProxyProfile profile : profiles) {
            if (!selectedIds.contains(profile.id)) return false;
        }
        return true;
    }

    /**
     * Hapus profil terpilih dari daftar (mutasi list profiles/accounts).
     * Akun yang menunjuk profil terhapus menjadi directValue
     * (Langsung eksplisit); default warisan yang ikut terhapus juga
     * menjadi directValue
     * (mode Langsung). Mengembalikan ringkasan untuk UI/persistensi.
     */
    public static Result deleteSelected(List<ProxyProfile> profiles,
                                        List<Account> accounts,
                                        String defaultProxyId,
                                        String directValue,
                                        Set<String> selectedIds) {
        Result result = new Result();
        result.newDefaultProxyId = defaultProxyId;
        if (selectedIds == null || selectedIds.isEmpty()) return result;

        Set<String> removedIds = new HashSet<>();
        List<ProxyProfile> kept = new ArrayList<>();
        for (ProxyProfile profile : profiles) {
            if (selectedIds.contains(profile.id)) {
                result.removed.add(profile);
                removedIds.add(profile.id);
            } else {
                kept.add(profile);
            }
        }
        if (result.removed.isEmpty()) return result;

        profiles.clear();
        profiles.addAll(kept);

        if (removedIds.contains(result.newDefaultProxyId)) {
            result.newDefaultProxyId = directValue;
        }
        for (Account account : accounts) {
            if (account.proxyId != null && removedIds.contains(account.proxyId)) {
                account.proxyId = directValue; // Langsung sampai dipilihkan proxy lain
                result.accountsCleaned++;
            }
        }
        return result;
    }
}
