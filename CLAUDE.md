# CLAUDE.md — Strongbox Vault

Konfigurasi proyek untuk Claude Code. Baca ini dulu sebelum menyentuh kode.
Bahasa kerja: **Bahasa Indonesia** (respons, komentar kode, pesan commit).

## Apa ini

Password manager Android **100% offline secara default**. Stack: React 18 + Vite +
Tailwind-less CSS kustom (`src/ui/theme.css`) + Capacitor 6 + plugin native Kotlin.
Nama produk: **Strongbox Vault** · appId `com.strongbox.vault` · repo `thamaago/Strongbox`.

## Realitas build — PENTING

- **Tidak ada Android SDK/Gradle di lingkungan lokal.** Jangan pernah mengklaim
  "build berhasil" dari sandbox. Sumber kebenaran build = **GitHub Actions**
  (`build-apk.yml` debug, `release-aab.yml` rilis bertanda tangan).
- Yang BISA diverifikasi lokal: `npm run build` (web), sintaks service via
  `node --experimental-strip-types --check`, paritas i18n, grep konsistensi.
  Jalankan `/verifikasi` sebelum menyerahkan perubahan.
- Project Android digenerate `npx cap add android`, lalu **overlay** diterapkan:
  `scripts/apply-native.mjs` menyalin `native/` (Kotlin, manifest, res, gradle)
  ke project hasil generate. **Jangan pernah mengedit folder `android/`** —
  editlah `native/` dan `scripts/apply-native.mjs`.

## Arsitektur kunci (jangan dilanggar)

- Hierarki kripto: master password → **Argon2id** → KEK → membungkus **DEK acak**
  (`wrap_pw`); DEK juga dibungkus kunci Keystore biometrik (`wrap_bio`);
  vault = SQLCipher `app.db` dikunci DEK. **DEK tidak pernah DIPERSIST di JS**:
  hex kunci DB hanya transit sesaat (plugin → `Db.open()` → dibuang), tak pernah
  masuk Preferences/localStorage, tak pernah di-log, tak disimpan sebagai field.
  `changePassword` hanya re-wrap (DEK tetap) — biometrik & recovery tetap valid.
- Recovery key 160-bit base32 Crockford membungkus DEK (prefs `recSalt/recWrap/recKdf`).
- Skema DB bermigrasi bernomor di `src/services/db.ts` (`PRAGMA foreign_keys=ON`).
  Migrasi baru = fungsi baru di array, **hanya `ALTER ADD COLUMN` / CREATE** —
  tidak pernah merusak data lama. Kolom baru harus punya DEFAULT agar INSERT
  native lama tetap valid.
- Autofill native membaca DB langsung — kalau menambah kolom yang memengaruhi
  pemilihan field, deteksi kolom via `PRAGMA table_info` (autofill bisa berjalan
  SEBELUM migrasi JS pasca-update).
- Sinkron antar perangkat: LWW level-file dengan penanda `sync.lastWrite`
  (di-set SEMUA mutasi `VaultRepository`) + `sync.lastTs/lastSha`. Mutasi baru
  di repository **wajib** memanggil `SyncState.touch()`.
- Tombol Back perangkat: tumpukan LIFO (`src/services/backButton.ts` + hook
  `useBack`). Layar/panel baru **wajib** mendaftarkan handler-nya; fallback akar
  = minimize, bukan exit.

## Konvensi wajib

- **i18n paritas id/en**: setiap kunci baru di `src/i18n/strings.ts` harus ada
  di KEDUA kamus. Verifikasi: `grep -c "'kunci'"` harus = 2.
- **CHANGELOG.md** (Keep a Changelog + SemVer): setiap fitur/perbaikan/audit
  besar dicatat. Alur lengkap di CONTRIBUTING.md.
- Tanpa dependensi runtime baru tanpa persetujuan eksplisit (audit ukuran+keamanan).
- Rahasia tidak pernah di-log (JS maupun Kotlin). Clipboard rahasia lewat
  `ClipboardSvc.copy(v, { secret: true })`.
- Deliverable ke pengguna: re-zip `/mnt/user-data/outputs/strongbox-project.zip`
  (exclude `node_modules`).

## Peta cepat

| Area | Lokasi |
|---|---|
| Kripto/vault service | `src/services/VaultService.ts`, `vaultCrypto.ts` |
| DB & repository | `src/services/db.ts`, `VaultRepository.ts` |
| Sinkron & backup | `src/services/sync.ts`, `driveBackup.ts`, `localBackup.ts` |
| Layar (tab shell) | `src/ui/Dashboard.tsx` (navigasi + back model) |
| Native Kotlin | `native/java/com/strongbox/vault/*.kt` (13 file) |
| CI | `.github/workflows/build-apk.yml`, `release-aab.yml` |
| Materi Play Store | `store/` (listing, privasi, checklist) |

## Tim subagen — kepemilikan wilayah (batas tegas)

Setiap berkas punya **tepat satu** agen pemilik. Agen lain boleh MEMBACA, tapi
perubahan lintas-wilayah harus lewat permintaan eksplisit ke pemiliknya.

| Agen | Wilayah (boleh diubah) | Menjaga |
|---|---|---|
| `kripto-vault` | vaultCrypto.ts, VaultService.ts, VaultCryptoPlugin.kt, BiometricVaultOpener.kt | DEK tak dipersist di JS (transit sesaat), re-wrap saat ganti password, KDF deterministik, zeroize |
| `data-vault` | db.ts, VaultRepository.ts, importCsv.ts, SqlCipherPlugin.kt | migrasi aman-mundur + transaksional, SQL terparametrisasi, `SyncState.touch()` |
| `antarmuka` | src/ui/**, main.tsx, i18n/**, backButton.ts, util fitur (totp, generator, strength, breach, audit, clipboard) | paritas i18n, model Back LIFO, token Brass Refined, tanpa render rahasia |
| `backup-sinkron` | sync.ts, syncState.ts, driveBackup.ts, localBackup.ts, DriveSync/DriveBackupPlugin/LocalBackupPlugin/BackupWorker.kt | hanya file terenkripsi keluar, pull saat terkunci, konflik tak ditimpa diam-diam |
| `native-android` | Autofill*, *Activity, StrongboxApp, MainActivity, AndroidManifest, res/**, strongbox.gradle | anti-phishing autofill, PRAGMA pra-migrasi, IntentSender dari Service, FLAG_SECURE |
| `rilis-ci` | workflows, apply-native.mjs, package.json, capacitor.config, store/**, README, CHANGELOG | rantai versi selaras, 16 KB page, assertion patch gradle, CI = kebenaran build |
| **`auditor-akhir`** | **hanya `.claude/temuan.md`** (TIDAK menambal kode) | penjaga gerbang: audit hasil gabungan, fokus retakan antar-wilayah, vonis LULUS/TERTAHAN |
| **`riwayat-versi`** | **hanya `.claude/riwayat-versi.md`** (TIDAK menambal kode) | penjaga riwayat: checkpoint setelah vonis LULUS, register titik rollback, memandu kembali ke versi sebelumnya bila error |

Alur standar: `/tim` (delegasi berwilayah → audit akhir wajib → checkpoint
`riwayat-versi` wajib). Register bug/celah keamanan permanen: `.claude/temuan.md`
(`/temuan`). Riwayat versi & titik rollback: `.claude/riwayat-versi.md`. Dua agen
lama tetap ada sebagai spesialis panggilan: `security-reviewer` (audit mendalam
satu wilayah) dan `ci-log-resolver` (diagnosis log CI).

## Devkit Claude Code (`.claude/`)

Diadaptasi dari pola [everything-claude-code](https://github.com/WorldFlowAI/everything-claude-code):

- **rules/** — selalu berlaku: `keamanan.md`, `konvensi.md`.
- **commands/** — `/tim` (delegasi berwilayah + audit wajib), `/temuan` (register
  bug), `/audit` (5 putaran), `/fitur` (bertahap+checklist), `/verifikasi`,
  `/rilis`, `/belajar` (ekstrak instinct).
- **skills/** — workflow yang dirujuk command/agent: security-review,
  native-overlay, crypto-invariants, verification-loop, continuous-learning.
- **agents/** — 6 pemilik wilayah (`kripto-vault`, `data-vault`, `antarmuka`,
  `backup-sinkron`, `native-android`, `rilis-ci`), penjaga gerbang `auditor-akhir`,
  plus spesialis `security-reviewer` & `ci-log-resolver`.
- **instincts/** — pola tersimpan lintas sesi (confidence 0.3–0.9); dimuat ringkas
  oleh hook SessionStart. Tambah via `/belajar`.
- **hooks/** — `check-edit.cjs` (PostToolUse: peringatan rahasia/brand),
  `session-start.cjs` (muat instinct + invarian). Ekstensi `.cjs` wajib karena
  package.json bertipe module.
- **.claude-plugin/** — manifest agar devkit bisa dipasang sebagai plugin.

Sebelum menyerahkan perubahan: jalankan `/verifikasi`. Setelah menyelesaikan
sesuatu yang non-trivial: jalankan `/belajar` agar pelajarannya tak hilang.
