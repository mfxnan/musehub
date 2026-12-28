package com.mfxnan.musemulti;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.mfxnan.musemulti.identity.LoginPageDetector;

import org.junit.Test;

public class LoginPageDetectorTest {

    @Test
    public void authDomainSelaluHalamanLogin() {
        assertTrue(LoginPageDetector.isLoginPage("https://auth.muse.ai/"));
        assertTrue(LoginPageDetector.isLoginPage(
                "https://auth.muse.ai/password?next=%2F"));
        assertTrue(LoginPageDetector.isLoginPage(
                "https://AUTH.MUSE.AI/signin"));
    }

    @Test
    public void pathLoginDiDomainUtama() {
        assertTrue(LoginPageDetector.isLoginPage("https://muse.ai/login"));
        assertTrue(LoginPageDetector.isLoginPage(
                "https://www.muse.ai/signin/email"));
        assertTrue(LoginPageDetector.isLoginPage(
                "https://muse.ai/sign-in"));
        assertTrue(LoginPageDetector.isLoginPage(
                "https://muse.ai/auth/password"));
    }

    @Test
    public void halamanBiasaBukanLogin() {
        assertFalse(LoginPageDetector.isLoginPage("https://muse.ai/"));
        assertFalse(LoginPageDetector.isLoginPage(
                "https://muse.ai/chat/123"));
        // Kata login sebagai bagian segmen lain bukan halaman login.
        assertFalse(LoginPageDetector.isLoginPage(
                "https://muse.ai/blog/login-tips"));
    }

    @Test
    public void urlAsingDanTidakValidDitolak() {
        assertFalse(LoginPageDetector.isLoginPage(null));
        assertFalse(LoginPageDetector.isLoginPage(""));
        assertFalse(LoginPageDetector.isLoginPage("bukan url"));
        assertFalse(LoginPageDetector.isLoginPage(
                "http://auth.muse.ai/"));
        assertFalse(LoginPageDetector.isLoginPage(
                "https://auth.muse.ai.evil.example/login"));
        assertFalse(LoginPageDetector.isLoginPage(
                "https://example.com/login"));
    }
}
