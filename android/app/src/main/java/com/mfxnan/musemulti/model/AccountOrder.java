package com.mfxnan.musemulti.model;

import java.util.Collections;
import java.util.List;

/** Logika urutan daftar akun vertikal di sidebar (naik/turun/tepi). */
public final class AccountOrder {

    private AccountOrder() {}

    /** Geser akun satu langkah; delta negatif = naik, positif = turun. */
    public static boolean move(List<Account> accounts, Account account, int delta) {
        if (accounts == null || account == null || delta == 0) return false;
        int index = accounts.indexOf(account);
        int target = index + delta;
        if (index < 0 || target < 0 || target >= accounts.size()) return false;
        Collections.swap(accounts, index, target);
        return true;
    }

    /** Pindahkan akun ke paling atas (toTop) atau paling bawah. */
    public static boolean moveToEdge(List<Account> accounts, Account account,
                                     boolean toTop) {
        if (accounts == null || account == null) return false;
        int index = accounts.indexOf(account);
        if (index < 0) return false;
        int target = toTop ? 0 : accounts.size() - 1;
        if (index == target) return false;
        accounts.remove(index);
        accounts.add(target, account);
        return true;
    }
}
