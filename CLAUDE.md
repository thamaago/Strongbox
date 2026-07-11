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
  vault = SQLCipher `app.db` dikunci DEK. **DEK tidak pernah menyentuh JS.**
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

## Devkit Claude Code (`.claude/`)

Diadaptasi dari pola [everything-claude-code](https://github.com/WorldFlowAI/everything-claude-code):

- **rules/** — selalu berlaku: `keamanan.md`, `konvensi.md`.
- **commands/** — `/audit` (5 putaran), `/fitur` (bertahap+checklist),
  `/verifikasi` (loop pengganti build), `/rilis`, `/belajar` (ekstrak instinct).
- **skills/** — workflow yang dirujuk command/agent: security-review,
  native-overlay, crypto-invariants, verification-loop, continuous-learning.
- **agents/** — `security-reviewer`, `ci-log-resolver`.
- **instincts/** — pola tersimpan lintas sesi (confidence 0.3–0.9); dimuat ringkas
  oleh hook SessionStart. Tambah via `/belajar`.
- **hooks/** — `check-edit.cjs` (PostToolUse: peringatan rahasia/brand),
  `session-start.cjs` (muat instinct + invarian). Ekstensi `.cjs` wajib karena
  package.json bertipe module.
- **.claude-plugin/** — manifest agar devkit bisa dipasang sebagai plugin.

Sebelum menyerahkan perubahan: jalankan `/verifikasi`. Setelah menyelesaikan
sesuatu yang non-trivial: jalankan `/belajar` agar pelajarannya tak hilang.
