# Strongbox Vault v1.1.0 — "Tanpa Akun, Tanpa Alasan"

> Rilis kedua. Tema besarnya satu: **menghapus segala yang berdiri antara orang
> awam dan brankas yang aman** — akun Google, setelan tersembunyi, dan tiga bug
> lama yang baru tertangkap kompilasi sungguhan.

## ✨ Baru

- **Sinkron antar perangkat TANPA akun.** Google Sign-In/OAuth dihapus total.
  Pilih satu folder (dialog sistem/SAF) — Strongbox menulis satu berkas
  terenkripsi ke sana. Taruh folder itu di Drive/Dropbox/OneDrive/Nextcloud/
  Syncthing dan perangkat lain ikut terbarui, tanpa login apa pun di app ini.
  Model LWW + penjaga konflik + verifikasi SHA-256 dipertahankan penuh.
- **Setup satu ketukan.** Aktivasi isi-otomatis kini lewat dialog konfirmasi
  sistem resmi (`ACTION_REQUEST_SET_AUTOFILL_SERVICE`) — tak perlu menjelajah
  Setelan Android yang jalurnya beda-beda antar merek. Kartu **Panduan cepat
  2 langkah** di beranda memandu isi-otomatis → folder cadangan.
- **6 bahasa + pemilih saat pertama buka**: Indonesia, English, Deutsch,
  Français, Español, Português — 312 kunci × 6, paritas terverifikasi otomatis.
- **Impor XML lawas** (Pocket/eWallet/Handy Safe): grup & field kustom
  dipertahankan utuh; deteksi format dari isi berkas, bukan ekstensi.

## 🔧 Diperbaiki

- **KRITIS — crash setiap mutasi vault**: import `SyncState` hilang di
  `VaultRepository` (T-022). Tertangkap saat `tsc --noEmit` pertama kali
  dijalankan sungguhan.
- **Ganti master password selalu gagal** (T-024): verifikasi password lama
  memanggil API kripto mentah dengan properti keliru + 3 argumen hilang.
- **Sinkron**: urutan entri ZIP dibalik agar cek metadata tak mengunduh seluruh
  vault tiap unlock (T-013); konflik hantu dari worker latar (T-016); fallback
  untuk penyedia SAF tanpa mode truncate → mencegah berkas korup (T-018);
  status backup palsu (T-015); melepas folder kini mematikan sinkron (T-014).
- **Build**: dua build-breaker CI (resolusi kelas Gradle di script `apply from:`;
  JDK 17→21 mengikuti template Capacitor 8) (T-019, T-020).
- Pemilih bahasa tak lagi bisa tertutup diam-diam oleh event kunci (T-021).

## 🔒 Keamanan

- Permukaan serangan menyusut: **tidak ada lagi token OAuth untuk dicuri**;
  dependensi `play-services-auth` dicabut; izin `ACCESS_NETWORK_STATE` yatim
  dihapus (tersisa INTERNET + USE_BIOMETRIC).
- Yang keluar dari perangkat tetap hanya `app.db` terenkripsi SQLCipher + blob
  pembungkus DEK — tak berguna tanpa master password Anda.

## 🏗️ CI/CD

- `npm run typecheck` (tsc --noEmit) kini **wajib** sebelum build di ketiga
  workflow — akar yang meloloskan T-022/T-024 ditutup permanen (T-025).
- Assertion keras di pipeline: target SDK ≥ 36, verifikasi inject versionCode.

## ⚠️ Catatan pembaruan

- Pengguna v1.0.0 yang memakai sinkron Drive lama: format transport berubah.
  Setelah update, pilih folder sinkron sekali lagi (Panduan cepat menuntun).
  Data vault lokal TIDAK tersentuh; berkas Drive lama boleh dihapus manual.
- Registri lengkap keputusan & rollback: `.claude/riwayat-versi.md` (CP-001..).
