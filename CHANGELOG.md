# Changelog

Format mengikuti [Keep a Changelog](https://keepachangelog.com/id/1.1.0/),
versi mengikuti [Semantic Versioning](https://semver.org/lang/id/).

## [Unreleased]

### Fixed
- **Impor CSV/ekspor/pilih folder tak lagi mengunci vault (T-027)**: membuka
  picker berkas sistem membuat app "inactive" sesaat dan kunci-saat-background
  menendang pengguna keluar di tengah alur impor (dilaporkan saat impor backup
  Pocket). Kini ada penjaga `expectSystemPicker()` di 6 titik: background yang
  disengaja diampuni sekali, bersih otomatis saat kembali, timeout 2 menit
  menjaga keamanan bila pengguna benar-benar meninggalkan perangkat.
- **CI gagal `Cannot find module 'react'` (T-026)**: langkah typecheck (T-025)
  tersisip sebelum `npm install` — dipindah ke setelah "Install dependencies"
  di ketiga workflow. Label "Setup Java 17" yang basi ikut dikoreksi.
- **Kompilasi nyata (`tsc --noEmit` + vite build) dijalankan pertama kali — 3
  error sungguhan ditemukan & diperbaiki**: (T-022, KRITIS) import `SyncState`
  hilang di `VaultRepository.ts` → ReferenceError pada setiap mutasi vault;
  (T-024, TINGGI) verifikasi password lama di layar ganti-password memanggil
  `VaultCrypto` mentah dengan properti keliru & 3 argumen hilang → ganti
  password selalu gagal; (T-023, RENDAH) generik `PRAGMA user_version` salah
  tipe. Akar sistemiknya (T-025): CI hanya menjalankan vite/esbuild yang
  MENGUPAS tipe tanpa memeriksanya — langkah `npm run typecheck` kini wajib
  di ketiga workflow sebelum build.
- **Pemilih bahasa bisa tertutup diam-diam (T-021)**: emisi `onUnlockChange(false)`
  saat layar pilih bahasa pertama-buka tampil akan menimpanya dengan UnlockScreen
  sebelum pengguna memilih; kini dijaga lewat functional state update.
- **Build CI gagal — `invalid source release: 21` (T-020)**: template Capacitor 8
  memakai `sourceCompatibility 21`, tetapi ketiga workflow CI masih memasang
  JDK 17. JDK dinaikkan ke 21 di `build-apk.yml`, `build-apk-legacy.yml`,
  `release-aab.yml`; `jvmTarget` Kotlin di `strongbox.gradle` ikut disamakan
  17→21 (bila beda, Gradle menolak: "jvm target compatibility should be set
  to the same Java version").
- **Build CI gagal — `MissingPropertyException: unknown property 'org'` (T-019)**:
  `strongbox.gradle` merujuk kelas `org.jetbrains.kotlin...KotlinCompile` secara
  literal, padahal script yang di-`apply from:` tidak ikut classpath buildscript
  induk → Groovy mengira `org` adalah property project. Diperbaiki tanpa rujukan
  statis apa pun: task dicocokkan lewat nama kelas (string), enum `JvmTarget`
  dimuat lewat classloader milik task saat runtime.
- **Sinkron — urutan entri ZIP (T-013)**: `meta.json` kini ditulis SEBELUM `app.db`.
  Sebelumnya `remoteMeta()` (dipanggil tiap unlock) harus menstream seluruh vault
  hanya untuk membaca metadata — pada folder cloud itu berarti unduh penuh tiap
  buka app. `writeBackupZip` kini mengembalikan `{sha256,ts}` sehingga `push()`
  tak perlu membaca ulang berkas yang baru saja ditulisnya.
- **Sinkron — konflik hantu (T-016)**: `BackupWorker` push berkas sinkron tanpa
  memperbarui `sync.lastTs`/`sync.lastSha`, sehingga unlock berikutnya melihat
  berkas hasil push perangkat SENDIRI sebagai "versi lebih baru dari perangkat
  lain" → dialog konflik palsu. Bug ini sudah ada sejak versi Drive.
- **Sinkron — ZIP korup saat vault menyusut (T-018)**: mode tulis `"wt"` tidak
  didukung semua DocumentsProvider cloud; kini ada fallback hapus-lalu-buat-ulang.
- **Sinkron — status backup palsu (T-015)**: worker menandai `ok` walau tak ada
  berkas ditulis (folder belum dipilih). Kini `fail` + retry.
- **Folder dilepas → sinkron ikut mati (T-014)**: sebelumnya `sync.auto` tetap `'1'`
  sementara toggle-nya hilang dari UI, sehingga tak bisa dimatikan; memilih folder
  baru akan menulis vault ke sana tanpa diminta.
- **Izin yatim dihapus (T-017)**: `ACCESS_NETWORK_STATE` dicabut — satu-satunya
  konsumennya (`NetworkType.CONNECTED`) hilang bersama Drive. `INTERNET` tetap
  (assetlinks.json + HIBP).

### Removed
- **Google Sign-In / OAuth / Drive API dihapus seluruhnya.** Berkas
  `DriveBackupPlugin.kt`, `DriveSync.kt`, dan `src/services/driveBackup.ts`
  dihapus; dependensi `play-services-auth:21.2.0` dicabut dari Gradle. Konsekuensi:
  tidak ada lagi Cloud Console, OAuth client, SHA-1 registration, atau consent
  screen "In production" — **seluruh bagian E checklist rilis (blocker OAuth) lenyap.**
  Ini juga menghapus akar penyebab kegagalan login yang tercatat di `.claude/temuan.md`.

### Changed
- **Sinkron antar-perangkat kini lewat folder SAF, bukan akun Google.** Pengguna
  memilih **satu folder** lewat dialog sistem; app menulis satu berkas terenkripsi
  `strongbox-sync.strongbox` (ZIP: `app.db` SQLCipher + `meta.json` berisi sha256 &
  blob pembungkus DEK). Bila folder itu berada di dalam app cloud yang sudah
  terpasang (Drive/Dropbox/OneDrive/Nextcloud/Syncthing), app cloud itulah yang
  mengantar berkas ke perangkat lain — Strongbox tidak pernah menyentuh jaringan
  untuk ini. Model LWW + penjaga konflik + verifikasi integritas sha256 dipertahankan
  persis seperti sebelumnya; hanya lapisan transport yang diganti.
- `LocalBackupPlugin` kini juga memegang penjadwalan WorkManager (`setAutoBackup`,
  `getBackupState`) dan sinkron (`remoteMeta`, `syncPush`, `syncPull`) — dipindah
  dari `DriveBackupPlugin` yang dihapus. Jalur verifikasi integritas + pemulihan
  kunci disatukan di `applyBackupZip()` (dipakai bersama impor manual & syncPull),
  menghilangkan duplikasi.
- `BackupWorker` tak lagi butuh akun: backup rotasi + push sinkron, keduanya operasi
  file SAF murni. Syarat `NetworkType.CONNECTED` dicabut (tak relevan lagi).
- Keamanan **tidak menurun**: yang keluar dari perangkat tetap hanya `app.db`
  terenkripsi + blob pembungkus DEK (tak berguna tanpa master password). Yang
  berkurang justru permukaan serangan — **tidak ada token OAuth untuk dicuri.**

### Added
- **Paket rilis lengkap**: catatan rilis GitHub (`docs/RELEASE_NOTES_v1.1.0.md`),
  catatan rilis Play Console 6 bahasa ≤500 karakter (`store/release-notes-play.md`,
  tervalidasi skrip), dan 6 screenshot 1080×1920 (`store/screenshots/`) —
  mockup presisi-desain dari palet Brass Refined nyata, ikon vektor murni
  (bebas tofu), dengan README yang jujur menyarankan penggantian dengan
  tangkapan perangkat asli sebelum submit (kebijakan Play).
- **Setup satu-ketukan untuk orang awam.** Plugin native baru (`SetupPlugin.kt`)
  memakai dialog sistem resmi `ACTION_REQUEST_SET_AUTOFILL_SERVICE`: menjadikan
  Strongbox layanan isi-otomatis kini cukup SATU ketukan + konfirmasi, tanpa
  menjelajah Setelan Android yang jalurnya beda-beda antar merek. Kartu nudge
  backup di Dashboard diperluas jadi **Panduan cepat 2 langkah** (isi-otomatis
  → folder cadangan) dengan status ✓ per langkah; baris permanen juga
  ditambahkan di Pengaturan → Keamanan masuk. Status dibaca ulang dari
  `AutofillManager` (bukan resultCode yang tak andal di sebagian OEM).
  6 kunci i18n baru × 6 bahasa (total 312 × 6, paritas terverifikasi).
- **6 bahasa + pemilih bahasa saat pertama buka.** Berdasarkan riset pasar
  password manager (AS 36% dewasa; Eropa ~27% pangsa dgn Jerman/Prancis/
  Spanyol terbesar didorong GDPR; Brasil pasar Android raksasa), ditambahkan
  Deutsch, Français, Español, Português di samping Indonesia & English —
  305 kunci × 6 bahasa, paritas & placeholder terverifikasi otomatis. Saat
  app pertama dibuka, layar pemilih bahasa tampil sebelum setup vault
  (deteksi bahasa perangkat sebagai praseleksi); bisa diubah kapan saja di
  Pengaturan. Daftar bahasa kini terpusat di `LANGS` (strings.ts).
- **Listing Play Store 6 bahasa** (`store/listing.md`): judul (≤30), deskripsi
  singkat (≤80), dan deskripsi lengkap (≤4000) untuk id/en/de/fr/es/pt —
  seluruh batas karakter divalidasi skrip, patuh kebijakan metadata Play
  (tanpa klaim peringkat, tanpa umpan merek pesaing).
- **Impor XML gaya Pocket/eWallet/Handy Safe** (`src/services/importXml.ts`):
  format lama aplikasi ini sendiri sebelum rebrand (`<groups><group><entry>
  <field hidden.../>`). Grup & field kustom asli dipertahankan (bukan
  diratakan ke username/password saja seperti CSV) — cocok untuk pengguna
  yang migrasi dari backup v2.0 lama. Deteksi format otomatis di picker impor
  (`looksLikePocketXml`), tanpa bergantung pada ekstensi file (`.xml`/`.xhtml`
  keduanya diterima, sniff dari isi). Diuji terhadap file backup nyata
  90 entri/10 grup — 0 dilewati.
- Subagen baru **`riwayat-versi`**: penjaga register `.claude/riwayat-versi.md`,
  mencatat checkpoint setelah `auditor-akhir` LULUS dan memandu rollback bila
  terjadi error pasca-perubahan. Wajib dipanggil di akhir alur `/tim`. Lihat
  `CP-001` di `.claude/riwayat-versi.md`.
- **Jaring pengaman build** (tindak lanjut T-007): workflow manual
  `build-apk-legacy.yml` membangun APK dengan Capacitor 6 + Kotlin 1.9 + SDK 34
  (konfigurasi yang terbukti compile) memakai **kode aplikasi terkini** — agar uji
  perangkat tidak terblokir saat jalur utama merah. ⛔ Bukan untuk rilis Play.
- **`apply-native.mjs` memilih versi Kotlin secara otomatis** dari Capacitor yang
  benar-benar terpasang (6→1.9.24, 7→2.0.21, 8→2.2.20), menghapus seluruh kelas bug
  "pin versi meleset"; major tak dikenal → gagal dengan pesan eksplisit. Blok Kotlin
  di `strongbox.gradle` kini lintas-versi (`compilerOptions` via tasks, jalan di
  KGP 1.9 maupun 2.2).

### Fixed
- **Build CI gagal pasca-upgrade Capacitor 8** (BUILD FAILED di langkah Gradle):
  dua akar — pin Kotlin 1.9.24 di `apply-native.mjs` (KGP 1.9 tak bisa membaca
  metadata biner Kotlin 2.x milik capacitor-android/androidx; wajib **2.2.20**
  sesuai panduan resmi Cap 8) dan blok `kotlinOptions{}` di `strongbox.gradle`
  yang di Kotlin 2.2 sudah dihapus (melempar error) → diganti
  `kotlin { compilerOptions { jvmTarget } }`. Bonus pengerasan: fallback prepend
  buildscript bila format template berubah, assertion keras anti-gagal-senyap,
  dan `density` di configChanges (wajib Cap 8).
- **Build CI run #2 (getMissingProperty strongbox.gradle)**: sisipan plugin Kotlin
  kini mendukung dua format template (`apply plugin:` legacy DAN `plugins{}` DSL),
  konfigurasi jvmTarget pindah ke `tasks.withType(KotlinCompile)` (resolusi
  ekstensi tak andal di script apply-from), dan kedua format diuji simulasi
  lokal sebelum push. Assertion kini mencetak kepala kedua build.gradle saat
  gagal untuk diagnosis cepat.

### Changed
- **Target API 36 (Android 16)** — memenuhi syarat Play 31 Agt 2026: upgrade ke
  **Capacitor 8** (semua `@capacitor/*` ^8, SDK 36 natif), workflow CI menginstal
  platform android-36, **migrasi SQLCipher** dari android-database-sqlcipher
  (dihentikan, tanpa 16 KB page) ke **sqlcipher-android 4.7.2** (4 file Kotlin:
  paket import, `System.loadLibrary`, signature openOrCreateDatabase 5-arg),
  argon2kt 1.5.0→1.6.0 (16 KB), `enableOnBackInvokedCallback="false"` menjaga
  back-stack LIFO, dan safe-area unlock screen.

### Added
- **Tim subagen berwilayah**: 6 agen pemilik (`kripto-vault`, `data-vault`,
  `antarmuka`, `backup-sinkron`, `native-android`, `rilis-ci`) dengan batas berkas
  tegas (53 berkas terpetakan, nol tak-bertuan/rebutan), penjaga gerbang
  **`auditor-akhir`** (read-only, fokus retakan antar-wilayah, vonis LULUS/TERTAHAN),
  register temuan permanen `.claude/temuan.md` (T-001…T-007 di-backfill dari audit
  terdahulu), serta command `/tim` dan `/temuan`.
- Devkit Claude Code diperluas mengikuti pola everything-claude-code: lima
  **skills** (security-review, native-overlay, crypto-invariants,
  verification-loop, continuous-learning), sistem **instincts** (memori pola
  lintas sesi + confidence), command `/belajar`, hook **SessionStart** pemuat
  instinct, dan **plugin manifest** (`.claude-plugin/`) agar devkit bisa dipasang
  sekali.

### Fixed
- Skill `verification-loop`: metode cek sintaks diganti dari `node --check`
  (memberi false-positive SyntaxError pada sebagian file .ts) ke `import()` nyata
  yang mengabaikan error module-not-found dependensi sandbox. Diabadikan sebagai
  instinct `verify-import-not-check`.
- **Sinkron**: race unlock-vs-pull — tombol unlock/biometrik kini diblokir selama
  pull/konflik menimpa `app.db` (mencegah SQLCipher membuka file yang sedang
  ditulis). Ditemukan lewat `/audit`, diabadikan sebagai instinct `sync-unlock-gate`.
- **Drift command↔skill**: `/verifikasi.md` masih memakai `node --check` lama
  (berpotensi gagal-palsu) padahal skill `verification-loop` sudah memakai
  `import()` nyata sejak instinct `verify-import-not-check` dibuat — kini
  disamakan. Ditemukan lewat audit menyeluruh sesi ini (`CP-001`).
- **Kepatuhan Play — assertion target SDK**: `apply-native.mjs` kini
  memverifikasi keras bahwa `android/variables.gradle` hasil generate benar-benar
  compileSdk/targetSdk ≥ 36 (bukan asumsi dari komentar basi peninggalan
  Capacitor 6/SDK 34). Komentar lama yang menyesatkan dihapus.
- **Kepatuhan Play — versionCode/versionName**: `release-aab.yml` kini
  memverifikasi hasil `sed` inject versi benar-benar berubah sebelum lanjut
  build; sebelumnya kegagalan pola bisa senyap dan menghasilkan AAB dengan
  `versionCode` duplikat (Play Console MENOLAK upload duplikat).
- **Autofill (audit modul lama, 3 bug nyata)**: (1) dialog simpan kredensial tak
  pernah muncul di Android 10+ karena `startActivity` dari service diblokir
  background-activity-launch — kini memakai jalur resmi
  `callback.onSuccess(IntentSender)`; (2) simpan selalu membuat entri duplikat —
  kini MEMPERBARUI password entri yang sudah ada untuk sumber sama; (3) tulisan
  native tidak menandai `sync.lastWrite` sehingga kredensial hasil autofill tak
  pernah tersinkron ke perangkat lain — kini menandainya.
- **Migrasi DB**: tiap migrasi kini dibungkus transaksi (BEGIN IMMEDIATE/COMMIT/
  ROLLBACK) — app terbunuh di tengah migrasi multi-statement tak lagi membuat
  vault macet permanen ("duplicate column name").
- **UX**: membatalkan dialog biometrik / memilih "Gunakan master password" tak
  lagi menampilkan pesan error; dialog BiometricPrompt & teks autofill kini
  mengikuti bahasa perangkat (id/en), sebelumnya hard-coded Indonesia.

## [1.0.0] - 2026-07-10

Rilis perdana **Strongbox Vault** — rancang ulang total dari audit keamanan
aplikasi v2.0 lama.

### Added
- Vault terenkripsi: Argon2id → KEK → AES-GCM membungkus DEK acak; database
  SQLCipher; buka-cepat biometrik via Android Keystore; kunci pemulihan 160-bit;
  reset vault dengan konfirmasi ketik; FLAG_SECURE.
- Autofill Android terikat paket/domain (anti-phishing) dengan verifikasi
  Digital Asset Links.
- Kode 2FA (TOTP) bawaan — RFC 6238, lolos seluruh test vector resmi; cincin
  hitung mundur; dukung secret base32 & URI otpauth.
- Generator 3 mode (CSPRNG): acak, frasa 757-kata, PIN.
- Pemeriksaan keamanan: sandi lemah/dipakai-ulang/bocor (HIBP k-anonymity,
  hanya prefiks hash); skor kesehatan vault.
- Catatan terenkripsi, field kustom, grup, favorit, operasi massal
  (tekan-tahan → pindah grup/hapus), impor CSV (Chrome/Bitwarden/LastPass/generik).
- Backup: ekspor/impor `.strongbox` terenkripsi; **backup lokal otomatis** ke
  folder pilihan (SAF, rotasi 7); Google Drive opsional dengan jadwal
  WorkManager; **sinkron antar perangkat** LWW + penjaga konflik.
- UI "Brass Refined": bottom tab bar, favorit 2-kolom, quick actions, sheet
  pemilih, unlock biometric-first, peringatan pra auto-lock, dwibahasa id/en.
- Tombol Back perangkat: tumpukan handler LIFO menyeluruh (sheet → seleksi →
  sub-layar → tab → cari → minimize).
- Branding lengkap: ikon adaptif+monokrom, splash, logo SVG; paket publikasi
  Play Store (`store/`) + workflow AAB rilis bertanda tangan.
- Konfigurasi Claude Code proyek (`CLAUDE.md`, `.claude/`).

### Fixed
- Dua siklus audit 5-putaran: koneksi DB pasca-migrasi, `finally` terlepas,
  FK ON per koneksi, urutan restore/import, pembersihan recovery prefs, sidecar
  saat wipe, race timer, dan lainnya.
- Autofill tidak lagi bisa keliru mengisi secret TOTP sebagai password
  (kolom `kind` + deteksi `PRAGMA table_info` pra-migrasi).
- Login Google: kode status ApiException diekspos (10/12501/7) + pemulihan
  consent otomatis (`UserRecoverableAuthException` → dialog sistem → retry).

### Security
- Audit mengecualikan secret TOTP dari analisis sandi; clipboard rahasia
  auto-bersih; tanpa analitik/pelacak/iklan.

### Changed
- Rebrand penuh dari codebase lama ke **Strongbox Vault**
  (`com.strongbox.vault`) — nol jejak brand lama di kode maupun nama berkas.

[Unreleased]: https://github.com/thamaago/Strongbox/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/thamaago/Strongbox/releases/tag/v1.0.0
