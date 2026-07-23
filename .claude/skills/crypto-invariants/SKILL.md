---
name: crypto-invariants
description: Invarian kriptografi yang tidak boleh dilanggar saat menyentuh vault/backup/sinkron.
---

# Skill: Crypto Invariants

Rujukan cepat sebelum mengubah `VaultService`, `vaultCrypto`, `db`, backup, sinkron.

## Rantai kunci (hafalkan)
```
master password --Argon2id--> KEK --AES-GCM--> membungkus DEK (acak)
DEK --membuka--> SQLCipher app.db
DEK juga dibungkus: kunci Keystore biometrik (wrap_bio) + recovery key (wrap_rec)
```
- **DEK acak & stabil.** Ganti password = turunkan KEK baru, bungkus ulang DEK.
  DEK TIDAK berubah → biometrik & recovery tetap valid, vault tak di-reenkripsi.
- **DEK tidak pernah ke JS.** JS menerima hex kunci DB dari plugin untuk membuka
  SQLCipher; tak menyimpannya di Preferences/state persist.

## Saat menambah fitur
- Butuh membaca rahasia untuk fitur baru? Ambil dari DB via repository (sudah
  di balik DEK), jangan tambah penyimpanan kunci baru.
- Backup = SALIN FILE `app.db` terenkripsi + metadata pembungkus (salt/wrapPw/kdf).
  Tak ada plaintext yang keluar. Restore memasang file + prefs pembungkus, lalu
  reset `wrap_bio` (biometrik di-setup ulang — sengaja, demi keamanan).
- Sinkron antar perangkat aman karena yang berpindah hanya file terenkripsi +
  metadata; master password sama membuka di perangkat lain.

## Larangan
- Menyimpan/mlog DEK, KEK, master password, recovery key.
- Re-enkripsi vault saat ganti password (tak perlu & berisiko kehilangan data).
- Kunci turunan dari sumber non-CSPRNG.
