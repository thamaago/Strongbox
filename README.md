# Strongbox Vault

Strongbox Vault: password manager hasil rancang-ulang total dari audit keamanan aplikasi versi 2.0 yang lama. Stack: **React + Vite + Capacitor** dengan plugin native keamanan. Setiap temuan audit dipetakan ke perbaikan konkret.

## Struktur

```
strongbox/
├─ ARCHITECTURE.md                 ← blueprint lengkap (hierarki kunci, threat model, backward-compat)
├─ README.md                       ← dokumen ini
├─ index.html · main.tsx · vite/ts/package/capacitor config  ← proyek siap build
├─ android/                        ← native (Kotlin) + resources + manifest
│  ├─ AndroidManifest.xml          ← allowBackup=false, autofill, tanpa telemetri
│  ├─ MainActivity.kt              ← FLAG_SECURE + registrasi plugin
│  ├─ StrongboxApp.kt                 ← Application; TIDAK buka DB diam-diam
│  ├─ VaultCryptoPlugin.kt         ← KDF, Keystore-wrap DEK, AES-GCM, migrasi v2
│  ├─ SqlCipherPlugin.kt           ← DB terenkripsi keyed-by-DEK (open/rekey/query)
│  ├─ StrongboxAutofillService.kt     ← autofill terikat paket/domain (fill + save)
│  ├─ BiometricVaultOpener.kt      ← unlock biometrik → buka DB (dipakai fill & save)
│  ├─ UnlockAndFillActivity.kt     ← unlock→isi dataset utk sumber terverifikasi
│  ├─ SaveCredentialActivity.kt    ← simpan kredensial dari form (onSaveRequest)
│  ├─ DigitalAssetLinksVerifier.kt ← verifikasi app↔domain (assetlinks.json + cache)
│  ├─ BackupWorker.kt              ← backup + sinkron periodik latar belakang (WorkManager)
│  ├─ LocalBackupPlugin.kt         ← ekspor/impor .strongbox (SAF) + sinkron folder + jadwal
│  ├─ UnlockAndFillActivity.kt     ← unlock→isi dataset utk sumber terverifikasi
│  └─ res/xml/                     ← autofill_service.xml, data_extraction_rules.xml
└─ src/
   ├─ main.tsx                     ← entry React
   ├─ i18n/
   │  ├─ strings.ts                ← kamus id + en
   │  └─ i18n.ts                   ← store ringan + hook useT + persistensi
   ├─ services/
   │  ├─ vaultCrypto.ts            ← antarmuka plugin crypto (typed)
   │  ├─ VaultService.ts           ← orkestrasi setup/unlock/lock/auto-lock/migrasi
   │  ├─ db.ts                      ← antarmuka DB + skema bermigrasi (tanpa drop)
   │  ├─ VaultRepository.ts        ← entitas + CRUD
   │  ├─ passwordGenerator.ts      ← generator CSPRNG + entropi
   │  └─ clipboard.ts              ← salin dengan auto-clear rahasia
   └─ ui/
      ├─ theme.css                 ← token "Strongbox" (grafit + brass, mono kredensial)
      ├─ App.tsx                   ← lock gate + auto-lock + init clipboard
      ├─ UnlockScreen.tsx          ← setup/unlock/biometrik + seal signature
      ├─ Dashboard.tsx             ← cari + daftar + kunci + nav
      ├─ EntryEditor.tsx           ← detail/ubah + ungkap/salin (auto-clear)
      ├─ GeneratorScreen.tsx       ← generator password
      └─ Settings.tsx              ← biometrik · ganti password · auto-lock · clipboard
```

## Status

| Lapisan | Status |
|---|---|
| Hierarki kunci (DEK acak, password-wrap, Keystore-wrap) | ✅ implementasi referensi |
| DB SQLCipher keyed-by-DEK + skema bermigrasi | ✅ |
| Migrasi data v2.0 → skema baru | ✅ alur lengkap (rekey + hapus password lama) |
| Autofill terikat domain/paket | ✅ |
| Autofill: PublicSuffix (eTLD+1) + Digital Asset Links (app↔domain) | ✅ |
| Autofill unlock→fill (UnlockAndFillActivity, biometrik) | ✅ |
| FLAG_SECURE / allowBackup=false / no-telemetry | ✅ |
| UI (unlock, dashboard, editor, generator, settings) | ✅ fungsional |
| Scaffolding proyek (Vite/TS/Capacitor) — siap build | ✅ |
| Clipboard auto-clear rahasia | ✅ |
| Pengaturan (biometrik · ganti password · auto-lock · clipboard) | ✅ |
| i18n Indonesia/Inggris (semua layar + pemilih bahasa) | ✅ |
| Manajemen grup (filter chips · pemilih di editor · kelola: buat/rename/hapus aman) | ✅ |
| Argon2id (primary, deskriptor KDF tersimpan; PBKDF2 fallback) | ✅ |
| Sinkron antar-perangkat lewat folder SAF (file SQLCipher, integritas SHA-256) — **tanpa akun/OAuth** | ✅ nol konfigurasi |
| Autofill simpan (onSaveRequest → SaveCredentialActivity, biometrik) | ✅ |
| Backup otomatis terjadwal (WorkManager, latar belakang tanpa unlock) | ✅ |
| Status backup di UI (state WorkManager + waktu/hasil run terakhir) | ✅ |
| Lupa master password: kunci pemulihan + reset/hapus vault | ✅ |
| Hapus field tambahan di editor | ✅ |
| Meter kekuatan master password (setup & ganti sandi) | ✅ |
| Deteksi kebocoran sandi (HIBP k-anonymity, opt-in, hash lokal) | ✅ |
| Audit keamanan: sandi lemah, dipakai ulang, bocor | ✅ |
| Catatan terenkripsi per-entri (multiline) | ✅ |
| Kode 2FA (TOTP) bawaan: RFC 6238, live + countdown, salin kode | ✅ |
| Impor CSV: Chrome/Edge, Bitwarden, LastPass, Apple/iCloud Keychain, generik (+TOTP ikut) | ✅ |
| Peringatan pra auto-lock (banner hitung mundur + "Tetap masuk") | ✅ |
| Operasi massal: tekan-tahan → pilih banyak → pindah grup / hapus | ✅ |
| Favorit: pin entri ke atas daftar (bintang di detail & daftar) | ✅ |
| Tombol Back perangkat: mundur bertingkat (sheet→seleksi→layar→cari→minimize) | ✅ |
| **UI "Brass Refined"**: bottom tab bar (Brankas · Generator · Pemeriksaan · Pengaturan) | ✅ |
| Generator 3 mode: Acak / Frasa (757 kata, CSPRNG) / PIN + hasil berwarna | ✅ |
| Pemeriksaan: cincin skor kesehatan + daftar masalah gabungan + pil "Perbaiki" | ✅ |
| Kartu status kebocoran pasif ("Dicek X lalu") + tombol segarkan | ✅ |
| Beranda: kartu Favorit 2-kolom + tombol salin-sandi per baris | ✅ |
| Detail entri: quick actions (salin user/sandi/2FA) + cincin mundur TOTP | ✅ |
| Layar khusus ganti master password (verifikasi sandi lama) | ✅ |
| Pengaturan: 3 grup + sheet pemilih (kunci otomatis/clipboard/bahasa) | ✅ |
| Unlock biometric-first: tombol sidik jari 84px | ✅ |
| Ikon app (launcher legacy + adaptif + monokrom Android 13) & splash bermerek | ✅ |
| Backup lokal otomatis ke folder pilihan (SAF, rotasi 7 berkas, tanpa akun) | ✅ |
| Sinkron antar perangkat (akun Google sama): LWW + penjaga konflik, pull saat terkunci, push saat lock | ✅ |
| Backup file lokal terenkripsi (ekspor/impor .strongbox via SAF) | ✅ |
| Optimasi memori (Argon2 bertingkat, pragma SQLCipher, backup streaming) + minSdk 21 | ✅ |

## Dependensi

**JS** (`npm i`):
```
@capacitor/core @capacitor/preferences @capacitor/app @capacitor/clipboard
```
**Android** (`app/build.gradle`):
```gradle
implementation "net.zetetic:android-database-sqlcipher:4.5.4"
implementation "androidx.sqlite:sqlite:2.4.0"
implementation "androidx.biometric:biometric:1.1.0"
implementation "com.lambdapioneer.argon2kt:argon2kt:1.5.0"  // Argon2id (KDF primary)
implementation "com.squareup.okhttp3:okhttp:4.12.0"        // PublicSuffix eTLD+1 + Digital Asset Links
implementation "androidx.work:work-runtime-ktx:2.9.1"      // backup + sinkron otomatis terjadwal
```
`MainActivity` extends `BridgeActivity` dan harus berupa `FragmentActivity`
(BridgeActivity sudah memenuhi) agar BiometricPrompt bekerja.

## Wiring singkat

1. `npm create vite@latest` (React+TS) → `npx cap add android`.
2. Salin `src/` ke proyek; entry: `createRoot(...).render(<App/>)`.
3. Salin file `android/` ke `app/src/main/java/com/strongbox/vault/`
   dan `res/xml/`, lalu pakai `AndroidManifest.xml`.
4. Tambah dependensi gradle di atas; sync.
5. `npm run build && npx cap sync && npx cap run android`.

### Migrasi dari v2.0 (penting)
Migrasi membaca prefs/DB lama milik aplikasi v2.0. Karena data SharedPreferences
bersifat per-`applicationId`, migrasi HANYA berfungsi bila build ini dirilis sebagai
**upgrade in-place** dengan `applicationId` yang sama seperti v2.0
(applicationId aplikasi v2.0 lama Anda), meski package kode Kotlin berbeda. Pada instalasi
baru (tanpa penanda v2.0), `detectV2()` mengembalikan false → langsung mode setup.

### Sinkron antar-perangkat — nol konfigurasi (OAuth DIHAPUS di v1.1.0)
Tidak ada Cloud Console, OAuth client, SHA-1, atau consent screen. Sama sekali.

Pengguna memilih **satu folder** lewat dialog sistem (Storage Access Framework).
App menulis satu berkas terenkripsi `strongbox-sync.strongbox` ke folder itu
(ZIP berisi `app.db` SQLCipher + `meta.json` dengan sha256 & blob pembungkus DEK).

- Folder di dalam app cloud terpasang (Drive/Dropbox/OneDrive/Nextcloud/Syncthing)
  → app cloud tsb yang mengantar berkas ke perangkat lain. Sinkron lintas-perangkat
  berjalan tanpa app ini pernah menyentuh jaringan atau akun.
- Folder lokal biasa → tetap berfungsi sebagai backup otomatis berotasi.

Keamanan tak berubah: yang keluar hanya `app.db` terenkripsi + blob pembungkus DEK,
tak berguna tanpa master password. Bedanya, kini **tak ada token OAuth** untuk dicuri.

## Kompatibilitas perangkat & memori (Android lawas)

**SDK (default Capacitor 6 — `android/variables.gradle`):**
```gradle
minSdkVersion    = 23   // floor library capacitor-android (Android 6.0+, >99% perangkat)
compileSdkVersion = 34
targetSdkVersion  = 34
```
> Capacitor 6 mematok minSdk 23, jadi itu lantai praktisnya (menjangkau Android 6.0
> ke atas — tetap "lawas", rilis 2015). Kode degradasi <23 dipertahankan sebagai
> pengaman, namun pada 23+ biometrik + Keystore selalu tersedia.

**Ramah RAM & perangkat lawas:**
- **Argon2id bertingkat** menurut RAM total: 64 MiB (≥3 GB) · 32 MiB (1.5–3 GB) · **16 MiB**
  (<1.5 GB / `isLowRamDevice` / lawas). Memori KDF hanya transien per-unlock.
- **SQLCipher hemat memori**: `cache_size=-1500` (~1.5 MB), `mmap_size=0` (tanpa memetakan
  file ke RAM), `temp_store=FILE`. DB ditutup saat auto-lock/background.
- **Backup streaming**: sinkron/ekspor/impor mengalirkan berkas per-8 KB sambil
  menghitung SHA-256 — seluruh `app.db` TIDAK pernah ditahan di ByteArray.
- **UI ringan**: daftar hanya memuat id/judul/domain; nilai field & rahasia dimuat saat
  entri dibuka, lalu dilepas.
- **Degradasi anggun**: kode menangani API <23 (password-only, tanpa Keystore-wrap),
  namun karena Capacitor 6 mematok minSdk 23, jalur itu tak terpakai di praktik —
  semua perangkat target mendukung biometrik + Keystore. Detail di ARCHITECTURE §4.

## Build APK (GitHub Actions)

Repo ini **tidak** menyimpan project Android yang di-generate (`/android` di-`.gitignore`).
CI men-scaffold-nya tiap kali lalu menumpangkan (overlay) kode native kustom.

Struktur:
```
native/                         ← sumber native kustom (overlay)
  AndroidManifest.xml
  strongbox.gradle                 ← dependensi native + kotlinOptions
  java/com/strongbox/vault/  ← 13 berkas Kotlin (plugin, service, activity)
  res/xml/                      ← autofill_service, data_extraction_rules
scripts/apply-native.mjs        ← menyalin overlay + menambal Gradle (Kotlin + deps)
.github/workflows/build-apk.yml ← pipeline build
```

Alur workflow (`.github/workflows/build-apk.yml`):
1. `npm ci` → `npm run build` (Vite → `dist/`).
2. `npx cap add android` lalu `npx cap sync android` (scaffold + salin web/plugin).
3. `node scripts/apply-native.mjs` — salin `native/**` ke project, hapus `MainActivity.java`
   bawaan, aktifkan plugin Kotlin, dan `apply from native/strongbox.gradle`.
4. `./gradlew assembleDebug` → unggah artefak **`strongbox-debug-apk`**.

Jalankan: push ke `main` atau **Actions → Build APK → Run workflow**. Unduh APK dari
artefak run. (APK debug sudah ditandatangani debug-key → bisa langsung dipasang.)

**Build lokal** sama perscara: `npm ci && npm run build && npx cap add android &&
npx cap sync android && node scripts/apply-native.mjs && (cd android && ./gradlew assembleDebug)`.

Untuk **APK rilis bertanda tangan**, simpan keystore + kredensial sebagai GitHub Secrets
dan aktifkan job rilis yang dikomentari di akhir workflow.

## Cara tiap temuan audit diperbaiki

Lihat `ARCHITECTURE.md` §3 untuk tabel pemetaan lengkap. Ringkas:
master password tak pernah disimpan (#1) · autofill terikat sumber (#2) ·
zero-log rahasia (#3) · FLAG_SECURE (#4) · skema tanpa drop (#5) ·
telemetri opt-in (#6) · auto-lock + DEK zeroize (#7) · restore di sandbox (#8) ·
minSdk 23 + degradasi anggun (#9).

## Catatan keamanan operasional

- DEK/KEK/master password tidak pernah menyeberang ke webview/JS. JS hanya
  memegang blob terbungkus + `sqlcipherKeyHex` sesaat (diteruskan ke plugin DB).
- Teks kredensial di UI `user-select` dimatikan secara default; diaktifkan hanya
  saat diungkap eksplisit.
- Sebelum produksi: pasang Argon2id, verifier Digital Asset Links + PublicSuffix
  untuk autofill, dan tinjau ulang kebijakan clipboard (auto-clear setelah N detik).
```
