# Changelog

Format mengikuti [Keep a Changelog](https://keepachangelog.com/id/1.1.0/),
versi mengikuti [Semantic Versioning](https://semver.org/lang/id/).

## [Unreleased]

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
