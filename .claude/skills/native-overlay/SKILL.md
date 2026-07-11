---
name: native-overlay
description: Cara benar mengubah kode Android native tanpa merusak pipeline overlay CI.
---

# Skill: Native Overlay

Project Android TIDAK disimpan di repo — digenerate `npx cap add android` saat CI,
lalu `scripts/apply-native.mjs` menyalin overlay dari `native/`.

## Aturan
1. **Edit `native/`, jangan `android/`.** Folder `android/` efemeral (dibuang tiap build).
2. Struktur di `native/`:
   - `java/com/strongbox/vault/*.kt` — 13 plugin/aktivitas Kotlin.
   - `AndroidManifest.xml`, `res/` (mipmap ikon, drawable splash, xml), `strongbox.gradle`.
3. Menambah/rename file Kotlin → pastikan paket `com.strongbox.vault` konsisten,
   lalu **cek `apply-native.mjs`**: path paket & rujukan gradle harus cocok.
   Jalankan `node --check scripts/apply-native.mjs`.
4. Menambah resource (mis. ikon densitas) → letakkan di `native/res/...`;
   `apply-native.mjs` menyalin seluruh `res` dan membuang splash default template.
5. Alias Keystore, nama WorkManager, folder Drive: bila muncul di >1 file, ubah
   SEMUA (grep dulu). Ketidakcocokan alias = biometrik/backup diam-diam gagal.

## Verifikasi
- `node --check scripts/apply-native.mjs`
- grep konsistensi paket: `grep -rL "com.strongbox.vault" native/java/.../*.kt`
- Tidak ada `android/` yang di-commit (`.gitignore` mengecualikannya).
