package com.mfxnan.musemulti;

/**
 * Siklus hidup satu sesi WebView akun.
 *
 * AndroidX WebKit hanya mengizinkan setProfile sekali per instance
 * WebView, sebelum konten dimuat. Karena itu setiap akun yang dibuka
 * selalu memakai instance baru dengan urutan ketat:
 * buat -> setProfile -> konfigurasi -> muat halaman.
 *
 * Bila multi-profile tidak didukung atau setProfile gagal, sesi tidak
 * pernah sampai ke tahap muat (fail-closed): instance yang terlanjur
 * dibuat dihancurkan, sehingga halaman tidak pernah tampil memakai
 * profil akun lain / profil bersama.
 */
public final class AccountWebViewSession<T> {

    public interface Factory<T> {
        T create();

        void setProfile(T instance, String profileName) throws Exception;

        void configure(T instance);

        void load(T instance);

        void destroy(T instance);
    }

    /** Multi-profile tidak didukung WebView di perangkat ini. */
    public static final class MultiProfileUnsupportedException extends Exception {
        public MultiProfileUnsupportedException() {
            super("Android System WebView belum mendukung multi-profile");
        }
    }

    private final Factory<T> factory;

    public AccountWebViewSession(Factory<T> factory) {
        this.factory = factory;
    }

    /**
     * Buka sesi baru untuk profil akun.
     *
     * @throws MultiProfileUnsupportedException bila multi-profile tidak
     *         didukung; tidak ada instance yang dibuat sama sekali.
     * @throws Exception bila setProfile/konfigurasi/muat gagal; instance
     *         yang sudah dibuat dihancurkan sebelum exception diteruskan.
     */
    public T open(String profileName, boolean multiProfileSupported) throws Exception {
        if (!multiProfileSupported) {
            throw new MultiProfileUnsupportedException();
        }
        T instance = factory.create();
        try {
            factory.setProfile(instance, profileName);
            factory.configure(instance);
            factory.load(instance);
            return instance;
        } catch (Exception | Error e) {
            try {
                factory.destroy(instance);
            } catch (RuntimeException ignored) {
                // Kegagalan asli lebih penting daripada kegagalan cleanup.
            }
            throw e;
        }
    }
}
