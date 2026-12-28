package com.mfxnan.musemulti.proxy;

import com.mfxnan.musemulti.model.Account;
import com.mfxnan.musemulti.model.ProxyProfile;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Aturan satu profil proxy hanya untuk satu akun.
 *
 * Penugasan eksplisit ada di Account.proxyId. Konsep "proxy default
 * bersama" dipensiunkan: akun tanpa pilihan eksplisit berjalan
 * Langsung, sehingga tidak ada jalur yang diam-diam membuat banyak
 * akun berbagi satu proxy. Data lama yang terlanjur berbagi tetap
 * ditampilkan apa adanya, tetapi penugasan ganda baru dicegah di sini.
 */
public final class ProxyAssignment {

    private ProxyAssignment() {}

    /** Akun pertama yang memakai profil ini, atau null. */
    public static Account ownerOf(List<Account> accounts, String profileId) {
        if (profileId == null || profileId.isEmpty()) return null;
        for (Account account : accounts) {
            if (profileId.equals(account.proxyId)) return account;
        }
        return null;
    }

    /** Akun lain (selain excludeAccountId) yang memakai profil ini. */
    public static Account otherOwnerOf(List<Account> accounts, String profileId,
                                       String excludeAccountId) {
        if (profileId == null || profileId.isEmpty()) return null;
        for (Account account : accounts) {
            if (!account.id.equals(excludeAccountId)
                    && profileId.equals(account.proxyId)) {
                return account;
            }
        }
        return null;
    }

    public static boolean isUsedByOther(List<Account> accounts, String profileId,
                                        String excludeAccountId) {
        return otherOwnerOf(accounts, profileId, excludeAccountId) != null;
    }

    /**
     * Tetapkan profil ke akun bila belum dipakai akun lain. Mengganti
     * proxy akun membebaskan proxy lamanya (tidak ada yang menunjuknya
     * lagi). Mengembalikan false tanpa mengubah apa pun bila profil
     * sudah dipakai akun lain.
     */
    public static boolean assign(List<Account> accounts, Account account,
                                 String profileId) {
        if (account == null || profileId == null || profileId.isEmpty()) {
            return false;
        }
        if (isUsedByOther(accounts, profileId, account.id)) return false;
        account.proxyId = profileId;
        return true;
    }

    /** Profil yang belum ditetapkan ke akun mana pun, urut daftar. */
    public static List<ProxyProfile> unusedProfiles(List<Account> accounts,
                                                    List<ProxyProfile> profiles) {
        Set<String> used = new HashSet<>();
        for (Account account : accounts) {
            if (account.proxyId != null && !account.proxyId.isEmpty()) {
                used.add(account.proxyId);
            }
        }
        List<ProxyProfile> result = new ArrayList<>();
        for (ProxyProfile profile : profiles) {
            if (!used.contains(profile.id)) result.add(profile);
        }
        return result;
    }

    /**
     * Rencana "Bagi rata": hanya profil yang belum dipakai, hanya ke
     * akun yang belum punya pilihan proxy eksplisit (proxyId kosong).
     * Penugasan yang sudah ada (termasuk pilihan Langsung eksplisit)
     * tidak ditimpa. Tidak ada pemakaian ulang/round-robin satu profil
     * ke banyak akun.
     *
     * @return peta accountId -> profileId yang akan ditetapkan.
     */
    public static Map<String, String> planDistribute(List<Account> accounts,
                                                     List<ProxyProfile> profiles) {
        List<ProxyProfile> unused = unusedProfiles(accounts, profiles);
        Map<String, String> plan = new LinkedHashMap<>();
        int next = 0;
        for (Account account : accounts) {
            if (next >= unused.size()) break;
            if (account.proxyId != null && !account.proxyId.isEmpty()) continue;
            plan.put(account.id, unused.get(next++).id);
        }
        return plan;
    }

    /** Terapkan rencana bagi rata; mengembalikan jumlah yang ditetapkan. */
    public static int applyDistribute(List<Account> accounts,
                                      List<ProxyProfile> profiles) {
        Map<String, String> plan = planDistribute(accounts, profiles);
        int applied = 0;
        for (Account account : accounts) {
            String profileId = plan.get(account.id);
            if (profileId != null && assign(accounts, account, profileId)) {
                applied++;
            }
        }
        return applied;
    }

    /**
     * Migrasi proxy default lama (satu profil untuk semua akun tanpa
     * pilihan) ke aturan eksklusif: profil default ditetapkan eksplisit
     * ke akun pertama yang mengikutinya dan belum punya pilihan (bila
     * belum dimiliki akun lain), akun pengikut lain menjadi Langsung
     * eksplisit. Mengembalikan id default baru (selalu nilai direct).
     */
    public static String migrateSharedDefault(List<Account> accounts,
                                              String defaultProxyId,
                                              String directValue) {
        if (defaultProxyId == null || defaultProxyId.isEmpty()
                || directValue.equals(defaultProxyId)) {
            return directValue;
        }
        boolean claimed = ownerOf(accounts, defaultProxyId) != null;
        for (Account account : accounts) {
            if (account.proxyId != null && !account.proxyId.isEmpty()) continue;
            if (!claimed) {
                account.proxyId = defaultProxyId;
                claimed = true;
            } else {
                account.proxyId = directValue;
            }
        }
        return directValue;
    }
}
