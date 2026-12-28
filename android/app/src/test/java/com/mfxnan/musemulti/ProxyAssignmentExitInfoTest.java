package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.mfxnan.musemulti.model.Account;
import com.mfxnan.musemulti.model.ProxyProfile;
import com.mfxnan.musemulti.proxy.ExitInfo;
import com.mfxnan.musemulti.proxy.Json;
import com.mfxnan.musemulti.proxy.ProxyAssignment;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Aturan satu-proxy-satu-akun + info negara profil. */
public class ProxyAssignmentExitInfoTest {

    private static Account account(String name, String proxyId) {
        Account a = new Account();
        a.name = name;
        a.proxyId = proxyId;
        return a;
    }

    private static ProxyProfile profile(String name) {
        ProxyProfile p = new ProxyProfile();
        p.name = name;
        return p;
    }

    @Test
    public void assignRejectsProfileUsedByAnotherAccount() {
        ProxyProfile p = profile("P1");
        Account a1 = account("Akun 1", p.id);
        Account a2 = account("Akun 2", "");
        List<Account> accounts = Arrays.asList(a1, a2);

        assertFalse(ProxyAssignment.assign(accounts, a2, p.id));
        assertEquals("", a2.proxyId);
        assertEquals(a1, ProxyAssignment.otherOwnerOf(accounts, p.id, a2.id));
        assertTrue(ProxyAssignment.isUsedByOther(accounts, p.id, a2.id));
        assertFalse(ProxyAssignment.isUsedByOther(accounts, p.id, a1.id));
    }

    @Test
    public void changingProxyFreesTheOldOne() {
        ProxyProfile p1 = profile("P1");
        ProxyProfile p2 = profile("P2");
        Account a1 = account("Akun 1", p1.id);
        Account a2 = account("Akun 2", "");
        List<Account> accounts = Arrays.asList(a1, a2);

        assertTrue(ProxyAssignment.assign(accounts, a1, p2.id));
        assertNull(ProxyAssignment.ownerOf(accounts, p1.id));
        // P1 bebas sekarang, boleh diambil akun lain
        assertTrue(ProxyAssignment.assign(accounts, a2, p1.id));
    }

    @Test
    public void distributeOnlyUnusedToUnassignedAccounts() {
        ProxyProfile used = profile("Dipakai");
        ProxyProfile free1 = profile("Bebas 1");
        ProxyProfile free2 = profile("Bebas 2");
        Account a1 = account("Akun 1", used.id);
        Account a2 = account("Akun 2", "direct"); // pilihan eksplisit
        Account a3 = account("Akun 3", "");
        Account a4 = account("Akun 4", "");
        Account a5 = account("Akun 5", "");
        List<Account> accounts = Arrays.asList(a1, a2, a3, a4, a5);
        List<ProxyProfile> profiles = Arrays.asList(used, free1, free2);

        Map<String, String> plan =
                ProxyAssignment.planDistribute(accounts, profiles);
        assertEquals(2, plan.size());
        assertEquals(free1.id, plan.get(a3.id));
        assertEquals(free2.id, plan.get(a4.id));
        assertFalse(plan.containsKey(a1.id));
        assertFalse(plan.containsKey(a2.id));
        assertFalse(plan.containsKey(a5.id));

        assertEquals(2, ProxyAssignment.applyDistribute(accounts, profiles));
        assertEquals(used.id, a1.proxyId);
        assertEquals("direct", a2.proxyId);
        assertEquals("", a5.proxyId);
        // tidak ada profil yang dipakai dua akun
        assertEquals(a3, ProxyAssignment.ownerOf(accounts, free1.id));
        assertEquals(a4, ProxyAssignment.ownerOf(accounts, free2.id));
    }

    @Test
    public void migrateSharedDefaultAssignsToFirstFollowerOnly() {
        ProxyProfile shared = profile("Default lama");
        Account a1 = account("Akun 1", "");
        Account a2 = account("Akun 2", "");
        Account a3 = account("Akun 3", "direct");
        List<Account> accounts = Arrays.asList(a1, a2, a3);

        String result = ProxyAssignment.migrateSharedDefault(
                accounts, shared.id, "direct");

        assertEquals("direct", result);
        assertEquals(shared.id, a1.proxyId);
        assertEquals("direct", a2.proxyId);
        assertEquals("direct", a3.proxyId);
    }

    @Test
    public void migrateSharedDefaultWhenAlreadyOwned() {
        ProxyProfile shared = profile("Default lama");
        Account owner = account("Akun 1", shared.id);
        Account follower = account("Akun 2", "");
        List<Account> accounts = Arrays.asList(owner, follower);

        ProxyAssignment.migrateSharedDefault(accounts, shared.id, "direct");

        assertEquals(shared.id, owner.proxyId);
        assertEquals("direct", follower.proxyId);
    }

    @Test
    public void exitInfoMapsIpInfoAndFlag() {
        Map<String, Object> ipInfo = Json.parseObject(
                "{\"ip\":\"203.0.113.7\",\"city\":\"Chicago\","
                        + "\"country\":\"US\",\"org\":\"AS64500 Contoh ISP\"}");
        ExitInfo info = ExitInfo.fromIpInfo("203.0.113.7", ipInfo);

        assertEquals("203.0.113.7", info.ip);
        assertEquals("US", info.countryCode);
        assertEquals("Chicago", info.city);
        assertTrue(info.countryLabel().contains("Chicago"));
        assertTrue(info.countryLabel().startsWith(ExitInfo.flagEmoji("US")));
        assertFalse(ExitInfo.flagEmoji("US").isEmpty());
        assertEquals("", ExitInfo.flagEmoji("USA"));
        assertEquals("", ExitInfo.flagEmoji("1S"));
        assertEquals("negara belum diketahui", new ExitInfo().countryLabel());
    }

    @Test
    public void profileCountryPersistsAndOldDataDefaultsEmpty() {
        ProxyProfile p = profile("P1");
        ExitInfo info = new ExitInfo();
        info.ip = "198.51.100.9";
        info.countryCode = "SG";
        info.city = "Singapore";
        info.isp = "Contoh ISP";
        p.applyExitInfo(info);

        ProxyProfile restored = ProxyProfile.fromJson(
                Json.parseObject(Json.write(p.toJson())));
        assertEquals("198.51.100.9", restored.exitIp);
        assertEquals("SG", restored.exitCountryCode);
        assertEquals("Singapore", restored.exitCity);
        assertEquals("Contoh ISP", restored.exitIsp);
        assertTrue(restored.countryLabel().contains("Singapore"));

        // data lama tanpa field negara
        ProxyProfile legacy = ProxyProfile.fromJson(Json.parseObject(
                "{\"id\":\"x\",\"name\":\"Lama\",\"link\":\"http://h:1\"}"));
        assertEquals("", legacy.exitCountryCode);
        assertEquals("negara belum diketahui", legacy.countryLabel());
    }
}
