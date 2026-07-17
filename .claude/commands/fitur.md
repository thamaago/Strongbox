---
description: Implementasi fitur bertahap (alur standar proyek)
---
Implementasikan fitur yang diminta secara BERTAHAP:

1. Rancang: sebutkan tahapan (maks 3-4), dampak skema/native/i18n/back-button.
2. Per tahap: implementasi → verifikasi lokal (sintaks, grep, paritas i18n) →
   baru lanjut tahap berikutnya.
3. Checklist penutup wajib:
   - [ ] Mutasi repository baru memanggil `SyncState.touch()`?
   - [ ] Layar/panel baru punya handler `useBack`?
   - [ ] Kunci i18n paritas id/en?
   - [ ] Migrasi DB aman-mundur (ADD COLUMN + DEFAULT)?
   - [ ] CHANGELOG `[Unreleased]` diperbarui?
   - [ ] Re-zip deliverable?
4. Jelaskan cara mengujinya di APK (CI adalah sumber kebenaran build).
