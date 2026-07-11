# Panduan Kontribusi — Strongbox Vault

## Alur kerja perubahan

1. **Rancang bertahap** — pecah menjadi tahap kecil yang bisa diverifikasi.
   Untuk sesi Claude Code, gunakan `/fitur` (alur standar) atau `/audit`.
2. **Edit di tempat yang benar** — kode Android native di `native/` (bukan
   `android/`, yang digenerate CI). Ubah struktur native → sinkronkan
   `scripts/apply-native.mjs` dan jalankan `node --check` padanya.
3. **Verifikasi lokal** sebelum push (tidak ada Gradle lokal — CI adalah sumber
   kebenaran build): jalankan `/verifikasi` atau minimal: sintaks service
   (`node --experimental-strip-types --check`), paritas i18n id/en, dan
   `npm run build`.
4. **Perbarui CHANGELOG.md** di bagian `[Unreleased]` — kategori
   Added/Changed/Fixed/Security. Ini WAJIB untuk fitur, perbaikan, audit,
   dan perubahan build/CI.
5. Commit berbahasa Indonesia, imperatif singkat
   (mis. `tambah sinkron antar perangkat (LWW + penjaga konflik)`).
6. Push → pantau GitHub Actions; log CI adalah bukti build, bukan asumsi.

## Aturan yang tidak bisa ditawar

- Rahasia tidak pernah di-log; DEK tidak pernah menyentuh JS.
- Migrasi DB hanya aman-mundur (ADD COLUMN + DEFAULT).
- Mutasi `VaultRepository` baru memanggil `SyncState.touch()`.
- Layar/panel baru mendaftarkan handler `useBack`.
- Kunci i18n selalu berpasangan id+en.
- Tanpa dependensi baru tanpa diskusi.

## Rilis

`/rilis` merangkum: pindahkan `[Unreleased]` → versi baru, samakan
`package.json`, tag `vX.Y.Z` → workflow `release-aab.yml` menghasilkan AAB
bertanda tangan. Langkah Play Console: `store/release-checklist.md`.
