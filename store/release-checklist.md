# Checklist Publish ke Google Play — Strongbox

Urutan yang disarankan. Item bertanda ⛔ adalah **blocker** — Play akan menolak tanpa ini.

## A. Persiapan build
- [x] ✅ **Target API 36 TERPENUHI** (upgrade Capacitor 8 + sqlcipher-android 16KB-ready + edge-to-edge + back opt-out — lihat README bagian "Target API 36"). Sisa: uji penuh di perangkat Android 15/16.
- ~~[ ] ⛔ **Target API — perhatikan tanggal submit!**~~ (riwayat) (diverifikasi Jul 2026 dari dokumen resmi Google)
      • Submit **sebelum 31 Agt 2026** → wajib target **API 35** (Android 15).
      • Submit **mulai 31 Agt 2026** → wajib target **API 36** (Android 16) untuk app baru & update.
      Build saat ini menargetkan API 34 (default Capacitor 6) — TIDAK memenuhi keduanya. Karena jadwal realistis rilis (lihat blocker pengujian tertutup di bawah, ±3–4 minggu) berhimpitan dengan deadline, **langsung targetkan API 36**:
      1) Upgrade `@capacitor/android` + `@capacitor/core` ke versi terbaru (ikuti panduan migrasi resmi Capacitor), atau
      2) Override manual: setelah `cap add android`, set `targetSdkVersion`/`compileSdkVersion` = 36 di `android/variables.gradle` (tambahkan langkah sed di workflow) lalu **uji penuh di perangkat** — perhatikan behavior changes Android 15/16 (a.l. edge-to-edge dipaksakan, pembatasan foreground service & intent).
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

## B2. ⛔ Akun developer & gerbang pengujian tertutup (aturan terbaru, diverifikasi Jul 2026)
- [ ] **Verifikasi identitas** — akun personal wajib verifikasi identitas dengan dokumen resmi (±24–48 jam) SEBELUM bisa submit. Buat/urus akun beberapa hari di muka, jangan di hari rilis. (Akun organisasi butuh D-U-N-S/registrasi usaha, ±5 hari kerja.)
- [ ] ⛔ **Pengujian tertutup wajib** — akun **personal** yang dibuat setelah 13 Nov 2023 TIDAK bisa langsung rilis production. Wajib:
      1. Jalankan **Closed testing** dengan **minimal 12 penguji** yang opt-in via tautan uji.
      2. Ke-12 penguji harus tetap opt-in selama **14 hari berturut-turut** (hitungan mulai setelah rilis uji disetujui & 12 penguji masuk).
      3. Setelahnya, ajukan **production access** dari Dashboard — ada kuesioner ±10 pertanyaan tentang proses uji, masukan penguji, bug yang ditemukan & perbaikannya. **Jawaban asal-asalan ("tidak ada masalah") sering ditolak** — catat masukan nyata selama 14 hari itu.
      4. Review Google biasanya ≤7 hari.
      (Angka 12 berlaku sejak 11 Des 2024 — artikel lama menyebut 20. Akun organisasi & akun personal pra-Nov 2023 bebas dari aturan ini.)
- [ ] **Rencanakan garis waktu**: verifikasi akun (1–2 hr) → siapkan closed testing + kumpulkan 12 penguji → 14 hari uji → kuesioner + review (≤7 hr) → production. Total realistis **±3–4 minggu** dari nol. Penguji: teman/komunitas dev Indonesia; pastikan mereka benar-benar memakai app (engagement dinilai saat pengajuan).
- [ ] Biaya pendaftaran akun: US$25 sekali bayar (akun standar).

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

## E. Sinkron antar-perangkat — TANPA OAuth (dihapus di v1.1.0)
Google Sign-In / OAuth **sudah dihapus dari app**. Tidak ada lagi Cloud Console,
consent screen, SHA-1 OAuth client, atau ketergantungan `play-services-auth`.
Konsekuensi untuk rilis: **tidak ada satu pun item OAuth yang memblokir submit.**

Cara kerja penggantinya (nol konfigurasi bagi Anda maupun pengguna):
- [x] Pengguna memilih **satu folder** lewat dialog sistem (SAF). Selesai.
- [x] Bila folder itu berada di dalam app cloud yang sudah terpasang di perangkat
      (Google Drive, Dropbox, OneDrive, Nextcloud, Syncthing, …), app cloud itulah
      yang mengantar berkas ke perangkat lain — Strongbox hanya menulis satu berkas
      terenkripsi (`strongbox-sync.strongbox`) ke folder tsb.
- [x] Bila folder itu murni lokal (mis. `Documents/`), fitur tetap berfungsi penuh
      sebagai backup otomatis berotasi — hanya tanpa sinkron lintas-perangkat.
- [ ] Uji manual sebelum rilis: pilih folder di dalam app Drive/Dropbox pada dua
      perangkat berbeda → ubah entri di perangkat A → kunci vault → buka di
      perangkat B setelah app cloud selesai menyinkronkan → perubahan harus muncul.

## F. Peluncuran
- [ ] **Internal testing** (opsional, tak dihitung ke syarat 12 penguji): unggah AAB, uji instal cepat.
- [ ] **Closed testing** (WAJIB utk akun personal baru — lihat B2): unggah AAB, bagikan tautan opt-in ke ≥12 penguji, tahan 14 hari, kumpulkan masukan.
- [ ] Ajukan **production access** + isi kuesioner dengan jawaban konkret → setelah disetujui, rilis **Production** (bisa staged rollout 10%→100%).
- [ ] Isi "What's new" dari `release-notes.md`.
- [ ] Setelah live: pantau Pre-launch report & ANR/crash di Play Console.

## Catatan migrasi pengguna lama
applicationId `com.strongbox.vault` berbeda dari app v2.0 lama Anda — pengguna lama harus ekspor cadangan dari app lama lalu impor di Strongbox (sudah dijelaskan di README).
