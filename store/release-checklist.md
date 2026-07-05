# Checklist Publish ke Google Play — Strongbox

Urutan yang disarankan. Item bertanda ⛔ adalah **blocker** — Play akan menolak tanpa ini.

## A. Persiapan build
- [ ] ⛔ **Target API 35** — sejak Agt 2025 Play mewajibkan target Android 15 (API 35) untuk app baru.
      Build saat ini menargetkan API 34 (default Capacitor 6). Dua opsi:
      1) Upgrade `@capacitor/android` ke v7 (`npm i @capacitor/android@7 @capacitor/core@7` + ikuti panduan migrasi resmi), atau
      2) Override manual: setelah `cap add android`, set `targetSdkVersion = 35` & `compileSdkVersion = 35` di `android/variables.gradle` (tambahkan langkah sed di workflow) lalu **uji penuh di perangkat** (izin & behavior API 35).
- [ ] ⛔ **App Bundle (AAB) bertanda tangan** — Play tidak menerima APK. Pakai workflow `release-aab.yml` (lihat B).
- [ ] Set **versionName/versionCode**. Workflow rilis mengisinya otomatis: versionName dari tag git (mis. `v1.0.0`), versionCode dari run number. Naikkan tag untuk tiap rilis.
- [ ] Uji APK debug terakhir di perangkat nyata: unlock, autofill, TOTP, impor CSV, backup/restore, tombol Back.

## B. Keystore & workflow rilis (sekali saja)
1. Buat keystore upload (SIMPAN BAIK-BAIK — hilang = tidak bisa update):
   `keytool -genkeypair -v -keystore upload.jks -alias strongbox -keyalg RSA -keysize 4096 -validity 10000`
2. Encode: `base64 -w0 upload.jks` → salin hasilnya.
3. GitHub → Settings → Secrets and variables → Actions, tambah:
   - `ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASS`, `ANDROID_KEY_ALIAS` (strongbox), `ANDROID_KEY_PASS`
4. Push tag rilis: `git tag v1.0.0 && git push origin v1.0.0` → artefak **strongbox-release-aab**.
5. Di Play Console pilih **Play App Signing** (default) saat unggah AAB pertama.

## C. Play Console — App content (semua wajib sebelum rilis)
- [ ] ⛔ **Privacy policy URL** — host `store/privacy-policy.md` (mis. GitHub Pages: repo Settings → Pages → deploy branch `main` folder `/store`, atau salin ke situs mana pun). Isi tanggal & email kontak dulu!
- [ ] Data safety → jawab sesuai `store/data-safety.md`
- [ ] Content rating (IARC) → sesuai `store/content-rating.md`
- [ ] Target audience: 13+ (jangan pilih <13)
- [ ] Ads: No · Financial features: none · Government: No · News: No
- [ ] App access: tulis catatan reviewer dari `content-rating.md`

## D. Store listing
- [ ] Nama, deskripsi singkat & lengkap: `listing-id.md` (default id-ID) + `listing-en.md` (en-US)
- [ ] Ikon 512×512: `store/assets/icon-512.png`
- [ ] Feature graphic 1024×500: `store/assets/feature-graphic.png`
- [ ] Screenshot ponsel (min 2, maks 8): `store/assets/screenshots/` — 11 file 1080×1920 siap unggah.
      ⚠️ Ini render desain 1:1 dengan app; setelah APK final, disarankan ganti dengan tangkapan layar perangkat asli.
- [ ] Kategori: **Tools** (atau Productivity) · Tag: password manager
- [ ] Kontak developer: email (wajib), situs (opsional)
- [x] Nama **"Strongbox Vault"** — diverifikasi via pencarian web (Jul 2026): TIDAK ditemukan app Play dengan nama persis ini. Yang ada hanya: "Strongbox" (app klub olahraga TPC Matchpoint — kategori beda), "Mobile StrongBOX - Data Vault" (app lawas 2013, nama berbeda), dan Strongbox si klien KeePass yang **hanya ada di App Store iOS/macOS, tidak di Play**. Kata "Vault" sekaligus membedakan dari produk iOS tsb. Catatan: Play tidak memberi eksklusivitas nama; kepastian final saat submit listing.

## E. Khusus fitur Drive (bila diaktifkan di rilis)
- [ ] OAuth Client Android di Google Cloud Console dengan package `com.strongbox.vault` + **dua SHA-1**: milik keystore upload **dan** milik **Play App Signing key** (Play Console → Setup → App signing).
- [ ] Karena memakai scope Drive, siapkan halaman kebijakan privasi yang sama untuk verifikasi OAuth consent screen (mode Production).
- [ ] Alternatif aman untuk rilis pertama: sembunyikan tombol Drive dan rilis dengan backup lokal saja; aktifkan Drive di update berikutnya setelah OAuth diverifikasi.

## F. Peluncuran
- [ ] Mulai dari **Internal testing** (unggah AAB, tambah email penguji) → uji instal dari Play.
- [ ] Naikkan ke **Closed/Open testing** bila perlu, lalu **Production** (bisa staged rollout 10%→100%).
- [ ] Isi "What's new" dari `release-notes.md`.
- [ ] Setelah live: pantau Pre-launch report & ANR/crash di Play Console.

## Catatan migrasi pengguna lama
applicationId `com.strongbox.vault` berbeda dari app v2.0 lama Anda — pengguna lama harus ekspor cadangan dari app lama lalu impor di Strongbox (sudah dijelaskan di README).
