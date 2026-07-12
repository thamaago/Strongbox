# Register Temuan — Strongbox Vault

Ditulis **hanya** oleh subagen `auditor-akhir`. Agen wilayah memperbaiki, lalu
auditor mengubah status menjadi TERVERIFIKASI. Baris lama tidak pernah dihapus —
ini memori jangka panjang proyek (bug yang pernah ada = kelas bug yang bisa kembali).

Severity: **KRITIS** (kehilangan/kebocoran rahasia, korupsi vault) · **TINGGI**
(fitur inti mati / celah keamanan) · **SEDANG** (bug fungsional) · **RENDAH** (UX/kosmetik).
Status: BARU → DITUGASKAN(agen) → DIPERBAIKI → TERVERIFIKASI / DITOLAK / RISIKO DITERIMA.

## Temuan aktif & riwayat

| ID | Tanggal | Severity | Wilayah/Agen | Berkas | Ringkasan | Perbaikan | Status |
|----|---------|----------|--------------|--------|-----------|-----------|--------|
| T-001 | 2026-07-10 | TINGGI | native-android | StrongboxAutofillService.kt | `startActivity()` dari Service diblokir background-activity-launch (API 29+) → dialog simpan kredensial TIDAK PERNAH muncul, gagal senyap | Ganti ke `callback.onSuccess(IntentSender)` + FLAG_IMMUTABLE | TERVERIFIKASI |
| T-002 | 2026-07-10 | SEDANG | native-android | SaveCredentialActivity.kt | Simpan autofill selalu membuat entri baru → duplikat menumpuk untuk situs yang sama | UPDATE entri yang ada bila domain/paket cocok | TERVERIFIKASI |
| T-003 | 2026-07-10 | SEDANG | native-android ↔ backup-sinkron | SaveCredentialActivity.kt | Tulisan native tak menandai `sync.lastWrite` → kredensial hasil autofill tidak pernah tersinkron ke perangkat lain | `markSyncDirty()` pasca-tulis | TERVERIFIKASI |
| T-004 | 2026-07-10 | SEDANG | data-vault | db.ts | Migrasi multi-statement tanpa transaksi → app terbunuh di tengah migrasi membuat vault macet permanen ("duplicate column name") | Bungkus tiap migrasi: BEGIN IMMEDIATE/COMMIT/ROLLBACK | TERVERIFIKASI |
| T-005 | 2026-07-09 | SEDANG | backup-sinkron ↔ antarmuka | UnlockScreen.tsx | Race unlock-vs-pull: tombol unlock aktif saat pull menimpa `app.db` → risiko korupsi/error SQLCipher | Gerbang `syncBlocking` (checking/conflict/busy) | TERVERIFIKASI |
| T-006 | 2026-07-11 | RENDAH | backup-sinkron | localBackup.ts | Interface TS kehilangan 4 metode auto-backup (patch gagal senyap) → tipe bohong meski runtime jalan | Lengkapi definisi interface | TERVERIFIKASI |
| T-007 | 2026-07-11 | TINGGI | rilis-ci | apply-native.mjs, strongbox.gradle | Build CI gagal: Kotlin 1.9.24 vs Capacitor 8 (Kotlin 2.x) + `kotlinOptions{}` dihapus di Kotlin 2.2; lalu `getMissingProperty` (plugin Kotlin tak ter-apply, regex sisipan tak cocok format template) | Kotlin 2.2.20, `tasks.withType(KotlinCompile).compilerOptions`, dukung 2 format template (teruji simulasi), assertion anti-gagal-senyap | DIPERBAIKI — **memblokir rilis sampai ada bukti build CI hijau** |
| T-008 | 2026-07-12 | SEDANG | kripto-vault | VaultService.ts:85,99,110,250 · VaultCryptoPlugin.kt:91 | **Risiko desain**: `sqlcipherKeyHex` (= DEK dalam hex) melintasi heap JS sebelum diteruskan ke plugin SQLCipher. Klaim "DEK tidak pernah menyentuh JS" di dokumen tidak akurat secara harfiah. Mitigasi yang sudah ada: tidak pernah dipersist (Preferences/localStorage), tidak pernah di-log, tidak disimpan sebagai field, dibuang setelah `Db.open()`, koneksi ditutup saat lock. Sisa risiko: string kunci hidup di heap JS/WebView selama sesi terbuka — dapat terekspos oleh serangan tingkat-proses (root/debugger), yang di luar model ancaman app | (a) Terima risiko + **perbaiki redaksi invarian** jadi "DEK hanya transit sesaat di JS, tak pernah dipersist"; atau (b) hilangkan sama sekali: plugin membuka DB sendiri secara native dan JS hanya menerima handle | RISIKO DITERIMA — redaksi CLAUDE.md perlu dikoreksi agar tidak menyesatkan |
| T-009 | 2026-07-12 | SEDANG | rilis-ci | (seluruh repo) | **Celah jaminan mutu sistemik**: tidak ada test harness otomatis. Seluruh verifikasi bertumpu pada grep/kontrak/`import()` — kuat untuk kontrak & sintaks, tetapi **tidak menangkap regresi perilaku** (mis. TOTP salah hitung, KDF salah parameter, parser CSV salah kolom). Fungsi murni yang mudah diuji sudah ada: totp, passwordGenerator, passwordStrength, importCsv, auditStats | Tambahkan runner uji ringan (vitest/node:test) + uji vektor RFC 6238, round-trip CSV, dan properti generator; jalankan sebagai langkah CI sebelum build | BARU — direkomendasikan sebelum rilis publik |

## Riwayat audit menyeluruh

| Tanggal | Cakupan | Hasil | Vonis |
|---|---|---|---|
| 2026-07-12 | **Seluruh codebase** (53 berkas: 30 TS/TSX, 13 Kotlin, CSS, 2 workflow, manifest) — 5 putaran + 7 kontrak lintas-wilayah + sapuan pengerasan Android | Nol bug fungsional baru. Semua kontrak lintas-wilayah utuh. 2 temuan non-fungsional dicatat (T-008 risiko desain, T-009 celah jaminan mutu) | **LULUS untuk push · TERTAHAN untuk rilis** (T-007 menunggu bukti CI hijau; T-009 direkomendasikan sebelum publik) |

## Belum bisa diverifikasi dari sandbox (butuh CI / perangkat)
- Kompilasi Gradle & runtime pasca-migrasi Capacitor 8 (T-007).
- Perilaku autofill, biometrik, edge-to-edge di perangkat Android 15/16.
- Login Google end-to-end (butuh OAuth client + SHA-1 terdaftar).
