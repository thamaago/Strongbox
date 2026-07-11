---
description: Siapkan rilis (changelog, versi, zip, tag)
---
1. Pindahkan isi `[Unreleased]` di CHANGELOG.md ke seksi versi baru
   (SemVer + tanggal), sisakan `[Unreleased]` kosong.
2. Samakan `version` di package.json.
3. Jalankan `/verifikasi` penuh.
4. Re-zip deliverable (exclude node_modules).
5. Beri instruksi: `git tag vX.Y.Z && git push origin vX.Y.Z` → workflow
   `release-aab.yml` menghasilkan AAB bertanda tangan; rujuk
   `store/release-checklist.md` untuk langkah Play Console.
