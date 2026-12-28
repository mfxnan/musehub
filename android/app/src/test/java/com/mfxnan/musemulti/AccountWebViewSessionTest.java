package com.mfxnan.musemulti;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Uji urutan siklus hidup sesi WebView akun dengan fake factory.
 * Ini menguji logika urutan/fail-closed aplikasi, bukan perilaku
 * WebView Android asli (itu hanya terbukti di perangkat).
 */
public class AccountWebViewSessionTest {

    private static final class FakeFactory
            implements AccountWebViewSession.Factory<Object> {
        final List<String> calls = new ArrayList<>();
        final Object instance = new Object();
        Exception failAtSetProfile;

        @Override public Object create() {
            calls.add("create");
            return instance;
        }

        @Override public void setProfile(Object webView, String profileName)
                throws Exception {
            calls.add("setProfile:" + profileName);
            if (failAtSetProfile != null) throw failAtSetProfile;
        }

        @Override public void configure(Object webView) {
            calls.add("configure");
        }

        @Override public void load(Object webView) {
            calls.add("load");
        }

        @Override public void destroy(Object webView) {
            calls.add("destroy");
        }
    }

    @Test
    public void openCreatesSetsProfileConfiguresThenLoads() throws Exception {
        FakeFactory factory = new FakeFactory();
        Object opened = new AccountWebViewSession<>(factory)
                .open("acct_123", true);

        assertSame(factory.instance, opened);
        assertEquals(
                Arrays.asList("create", "setProfile:acct_123", "configure", "load"),
                factory.calls);
    }

    @Test
    public void unsupportedMultiProfileCreatesNothingAndLoadsNothing() {
        FakeFactory factory = new FakeFactory();
        try {
            new AccountWebViewSession<>(factory).open("acct_123", false);
            fail("harusnya menolak membuka akun");
        } catch (AccountWebViewSession.MultiProfileUnsupportedException expected) {
            // fail-closed: tidak ada instance, tidak ada halaman dimuat
        } catch (Exception e) {
            fail("exception tidak terduga: " + e);
        }
        assertEquals(new ArrayList<>(), factory.calls);
    }

    @Test
    public void setProfileFailureDestroysAndNeverConfiguresOrLoads() {
        FakeFactory factory = new FakeFactory();
        factory.failAtSetProfile = new IllegalStateException(
                "Cannot set new profile after one has already been set");
        try {
            new AccountWebViewSession<>(factory).open("acct_456", true);
            fail("harusnya gagal membuka akun");
        } catch (IllegalStateException expected) {
            assertEquals("Cannot set new profile after one has already been set",
                    expected.getMessage());
        } catch (Exception e) {
            fail("exception tidak terduga: " + e);
        }
        assertEquals(
                Arrays.asList("create", "setProfile:acct_456", "destroy"),
                factory.calls);
    }

    @Test
    public void eachOpenUsesAFreshInstanceFromFactory() throws Exception {
        final List<Object> created = new ArrayList<>();
        AccountWebViewSession<Object> session = new AccountWebViewSession<>(
                new AccountWebViewSession.Factory<Object>() {
                    @Override public Object create() {
                        Object instance = new Object();
                        created.add(instance);
                        return instance;
                    }
                    @Override public void setProfile(Object i, String p) { }
                    @Override public void configure(Object i) { }
                    @Override public void load(Object i) { }
                    @Override public void destroy(Object i) { }
                });

        Object first = session.open("acct_1", true);
        Object second = session.open("acct_2", true);

        assertEquals(2, created.size());
        assertSame(created.get(0), first);
        assertSame(created.get(1), second);
    }
}
