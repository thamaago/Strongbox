# Konvensi Proyek

1. **Bahasa Indonesia** untuk respons, komentar kode, string commit.
2. **i18n paritas**: kunci baru wajib ada di kamus `id` DAN `en`
   (`src/i18n/strings.ts`). Sebelum selesai: grep tiap kunci baru = 2.
3. **CHANGELOG.md wajib diperbarui** (Keep a Changelog, SemVer) untuk fitur,
   perbaikan, audit, atau perubahan build/CI. Entri masuk `[Unreleased]` dulu.
4. **Kerjakan bertahap**: fitur dipecah tahap kecil yang bisa diverifikasi;
   tiap tahap diakhiri verifikasi (bukan menumpuk lalu berdoa).
5. **Overlay native**: edit `native/`, bukan `android/`. Ubah struktur native →
   sinkronkan `scripts/apply-native.mjs` + `node --check`.
6. UI mengikuti sistem "Brass Refined": token di `theme.css`, ikon stroke 1.8 di
   `kit.tsx`, layar baru wajib daftar `useBack`, target sentuh ≥ 44px.
7. Jangan tambah dependensi tanpa persetujuan; jangan refactor besar tanpa diminta.
