# MuseHub

Pengelola banyak akun Muse untuk **Android** dan **Windows**, dengan sesi login terpisah per akun dan proxy per akun.

## Fitur

- Banyak akun Muse dalam satu aplikasi, sesi login terpisah per akun
- Sidebar daftar akun, bisa disembunyikan
- Nama akun terdeteksi otomatis setelah login (nama manual tetap menang)
- Proxy per akun: HTTP, SOCKS5, VMess/VLESS (Android), format `host:port:user:pass`
- Tema gelap dan terang, aksen sky-blue
- Android: PIN lock, backup terenkripsi, bulk import proxy, tes latensi
- Desktop: satu file EXE ringan (C++ Win32 + WebView2)

## Android (APK)

1. Unduh APK terbaru dari halaman [Release](https://github.com/mfxnan/musehub/releases).
2. Install seperti biasa. Update berikutnya tinggal **timpa** di atas versi lama — data akun dan proxy tetap utuh, tidak perlu uninstall.

## Windows (EXE)

1. Unduh `MuseHub-vX.Y.exe` dari halaman [Release](https://github.com/mfxnan/musehub/releases).
2. Jalankan langsung, tidak perlu install. Membutuhkan runtime WebView2 (sudah bawaan Windows 11 dan Windows 10 terbaru).
3. Data akun tersimpan di `%LOCALAPPDATA%\MuseHub\`.

## Proxy per akun

Setiap akun bisa memakai proxy sendiri. Di Android, proxy yang sudah dipilih satu akun tidak bisa dipilih akun lain. Di desktop, ganti proxy akan memuat ulang sesi akun tersebut.

## Catatan RAM (desktop)

MuseHub desktop dibatasi maksimal **2 sesi hidup** (akun aktif + 1 sebelumnya). Akun nonaktif dibekukan (suspend) dan akun lama ditutup total, jadi pemakaian RAM tidak tumbuh mengikuti jumlah akun. Akun latar belakang tidak live; membuka akun lama memuat ulang halamannya, login tetap tersimpan.

## Unduh

Semua versi ada di [GitHub Release](https://github.com/mfxnan/musehub/releases), lengkap dengan keterangan update di tiap versi.
