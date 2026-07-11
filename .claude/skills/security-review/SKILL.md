---
name: security-review
description: Audit keamanan 5-putaran khusus password manager Android. Dipanggil oleh /audit atau subagent security-reviewer.
---

# Skill: Security Review (Strongbox Vault)

Definisi workflow audit. Domain: password manager — bukti, bukan niat.

## Prasyarat
Baca `CLAUDE.md` (arsitektur kripto) dan `.claude/rules/keamanan.md`.

## Lima putaran (masing-masing menghasilkan temuan + patch + verifikasi)

### Putaran 1 — Kebocoran rahasia & kripto
- Grep `console.log`, `Log.[dive](`, `print(`, toast/error yang memuat nilai field.
- DEK/KEK/recovery HANYA di native; JS tak menyimpan/menurunkan materi kunci.
- Alias Keystore identik di semua file pemakainya (`strongbox_dek_bio_v1`).
- CSPRNG di semua titik acak (tak ada `Math.random`).
- Clipboard rahasia lewat `{ secret: true }`.

### Putaran 2 — Integritas data
- Migrasi hanya `ALTER ADD COLUMN`/CREATE, kolom baru ber-DEFAULT.
- restore/import atomik (tmp → rename), verifikasi sha256.
- Transaksi & `PRAGMA foreign_keys=ON` per koneksi; `finally` melepas koneksi.
- Backup/restore kompatibel lintas versi skema.

### Putaran 3 — Konkurensi
- Timer (auto-lock, TOTP tick, lock-warn) dibersihkan di unmount/lock.
- Listener tidak double-fire (unlock/lock, appState, backButton LIFO).
- Worker latar (backup) vs UI: tak ada tulisan DB bentrok.
- Sinkron: pull hanya saat terkunci; push aman saat terkunci.

### Putaran 4 — Injeksi & input
- SQL terparametrisasi penuh, termasuk IN-clause (placeholder dinamis).
- Parser tahan malформ: CSV (RFC-4180), otpauth/base32, path traversal SAF.
- Batas ukuran: impor CSV besar, backup besar.

### Putaran 5 — Lintas-lapisan
- Kontrak JS↔Kotlin: nama kolom, prefs key, format file `.strongbox`, appProperties.
- Autofill membaca DB langsung → aman terhadap skema baru (deteksi PRAGMA).
- Nama kelas/paket native ↔ path `apply-native.mjs`.

## Output
Tabel: `severity | file:baris | bukti | perbaikan`. Terapkan patch. Update
`CHANGELOG.md [Unreleased] > Fixed/Security`. Jangan tutup dengan approval kosong —
tunjukkan perintah/baris yang diperiksa.
