package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.mfxnan.musemulti.model.Account;
import com.mfxnan.musemulti.model.ProxyProfile;
import com.mfxnan.musemulti.proxy.BulkDelete;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pilih + hapus massal profil proxy dan pembersihan penugasan akun. */
public class BulkDeleteTest {

    private static ProxyProfile profile(String name, long latencyMs) {
        ProxyProfile p = new ProxyProfile();
        p.name = name;
        p.lastLatencyMs = latencyMs;
        return p;
    }

    private static Account account(String name, String proxyId) {
        Account a = new Account();
        a.name = name;
        a.proxyId = proxyId;
        return a;
    }

    @Test
    public void selectDeadPicksOnlyRedProfiles() {
        ProxyProfile alive = profile("hidup", 120);
        ProxyProfile dead1 = profile("mati1", -2);
        ProxyProfile untested = profile("belum", -1);
        ProxyProfile dead2 = profile("mati2", -2);
        Set<String> selected = BulkDelete.selectDead(
                Arrays.asList(alive, dead1, untested, dead2));
        assertEquals(new HashSet<>(Arrays.asList(dead1.id, dead2.id)), selected);
    }

    @Test
    public void selectAllAndAllSelectedToggle() {
        List<ProxyProfile> profiles = Arrays.asList(
                profile("a", 1), profile("b", -2));
        Set<String> all = BulkDelete.selectAll(profiles);
        assertEquals(2, all.size());
        assertTrue(BulkDelete.allSelected(profiles, all));
        all.remove(profiles.get(0).id);
        assertFalse(BulkDelete.allSelected(profiles, all));
        assertFalse(BulkDelete.allSelected(new ArrayList<>(), new HashSet<>()));
    }

    @Test
    public void deleteSelectedCleansAccountsAndDefault() {
        ProxyProfile keep = profile("tetap", 100);
        ProxyProfile dead = profile("mati", -2);
        ProxyProfile other = profile("lain", -1);
        List<ProxyProfile> profiles = new ArrayList<>(
                Arrays.asList(keep, dead, other));
        Account usesDead = account("Akun 1", dead.id);
        Account usesKeep = account("Akun 2", keep.id);
        Account direct = account("Akun 3", "direct");
        List<Account> accounts = Arrays.asList(usesDead, usesKeep, direct);

        BulkDelete.Result result = BulkDelete.deleteSelected(
                profiles, accounts, dead.id, "direct",
                new HashSet<>(Arrays.asList(dead.id)));

        assertEquals(1, result.removed.size());
        assertEquals(2, profiles.size());
        assertFalse(profiles.contains(dead));
        // default ikut terhapus -> Langsung; akun pengguna profil mati
        // kembali mengikuti default, bukan menunjuk profil hantu
        assertEquals("direct", result.newDefaultProxyId);
        assertEquals("direct", usesDead.proxyId);
        assertEquals(1, result.accountsCleaned);
        assertEquals(keep.id, usesKeep.proxyId);
        assertEquals("direct", direct.proxyId);
    }

    @Test
    public void deleteAllLeavesNoGhostAssignments() {
        ProxyProfile a = profile("a", -2);
        ProxyProfile b = profile("b", -2);
        List<ProxyProfile> profiles = new ArrayList<>(Arrays.asList(a, b));
        Account account = account("Akun 1", b.id);
        BulkDelete.Result result = BulkDelete.deleteSelected(
                profiles, Arrays.asList(account), a.id, "direct",
                BulkDelete.selectAll(profiles));
        assertEquals(2, result.removed.size());
        assertTrue(profiles.isEmpty());
        assertEquals("direct", result.newDefaultProxyId);
        assertEquals("direct", account.proxyId);
    }

    @Test
    public void deleteNothingSelectedIsNoOp() {
        ProxyProfile a = profile("a", 100);
        List<ProxyProfile> profiles = new ArrayList<>(Arrays.asList(a));
        Account account = account("Akun 1", a.id);
        BulkDelete.Result result = BulkDelete.deleteSelected(
                profiles, Arrays.asList(account), a.id, "direct", new HashSet<>());
        assertTrue(result.removed.isEmpty());
        assertEquals(1, profiles.size());
        assertEquals(a.id, result.newDefaultProxyId);
        assertEquals(a.id, account.proxyId);
        assertEquals(0, result.accountsCleaned);
    }
}
