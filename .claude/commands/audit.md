---
description: Audit keamanan & bug 5 putaran ala Strongbox
---
Jalankan audit menyeluruh 5 putaran pada kode yang berubah (atau seluruh
`src/services` + `native/` bila diminta penuh). Per putaran, fokus berbeda:

1. **Kebocoran rahasia & kripto**: logging, penyimpanan kunci, CSPRNG, clipboard.
2. **Integritas data**: migrasi, restore/import, transaksi, FK, kehilangan data.
3. **Konkurensi**: race, double-fire listener, timer tak dibersihkan, deadlock.
4. **Injeksi & input**: SQL (termasuk IN-clause), parsing (CSV/otpauth/URI), path.
5. **Lintas-lapisan**: JS↔Kotlin kontrak (nama kolom, prefs key, format file),
   autofill vs skema, worker vs UI.

Untuk tiap temuan: severity, bukti (file:baris), perbaikan konkret, lalu TERAPKAN
perbaikannya dan verifikasi. Akhiri dengan tabel ringkasan + update CHANGELOG
bagian `[Unreleased] > Fixed/Security`.
