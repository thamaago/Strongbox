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
| T-007 | 2026-07-11 | TINGGI | rilis-ci | apply-native.mjs, strongbox.gradle | Build CI gagal: Kotlin 1.9.24 vs Capacitor 8 (Kotlin 2.x) + `kotlinOptions{}` dihapus di Kotlin 2.2; lalu `getMissingProperty` (plugin Kotlin tak ter-apply, regex sisipan tak cocok format template) | Kotlin 2.2.20, `tasks.withType(KotlinCompile).compilerOptions`, dukung 2 format template (teruji simulasi), assertion anti-gagal-senyap | DIPERBAIKI + **mitigasi**: `build-apk-legacy.yml` (Cap 6/SDK 34) memberi APK uji perangkat selagi jalur utama diverifikasi; versi Kotlin kini terdeteksi otomatis sehingga kelas bug ini tak terulang. Tetap **memblokir RILIS** sampai build Cap 8 hijau |
| T-008 | 2026-07-12 | SEDANG | kripto-vault | VaultService.ts:85,99,110,250 · VaultCryptoPlugin.kt:91 | **Risiko desain**: `sqlcipherKeyHex` (= DEK dalam hex) melintasi heap JS sebelum diteruskan ke plugin SQLCipher. Klaim "DEK tidak pernah menyentuh JS" di dokumen tidak akurat secara harfiah. Mitigasi yang sudah ada: tidak pernah dipersist (Preferences/localStorage), tidak pernah di-log, tidak disimpan sebagai field, dibuang setelah `Db.open()`, koneksi ditutup saat lock. Sisa risiko: string kunci hidup di heap JS/WebView selama sesi terbuka — dapat terekspos oleh serangan tingkat-proses (root/debugger), yang di luar model ancaman app | (a) Terima risiko + **perbaiki redaksi invarian** jadi "DEK hanya transit sesaat di JS, tak pernah dipersist"; atau (b) hilangkan sama sekali: plugin membuka DB sendiri secara native dan JS hanya menerima handle | RISIKO DITERIMA — redaksi SUDAH dikoreksi (CLAUDE.md & agents/kripto-vault.md, 2026-07-13) |
| T-026 | 2026-07-14 | TINGGI | rilis-ci | .github/workflows/*.yml | Langkah typecheck (perbaikan T-025) tersisip di posisi SALAH — sebelum `npm install` (regex penyisipan mencocokkan step "Install" pertama = Install SDK packages) → CI gagal massal `Cannot find module 'react'`. Pelajaran: perbaikan pipeline via regex WAJIB diverifikasi urut-langkahnya, bukan hanya validitas YAML. | Langkah dipindah ke setelah "Install dependencies" di ketiga workflow; label "Setup Java 17" basi ikut dikoreksi ke 21; urutan final digrep & YAML divalidasi; `tsc` lokal exit 0. | DIPERBAIKI |
| T-022 | 2026-07-13 | KRITIS | data-vault | src/services/VaultRepository.ts | **Import `SyncState` HILANG** padahal dipakai 8× — ReferenceError runtime pada SETIAP mutasi vault (simpan/hapus entri, grup, favorit). Lolos semua grep & cek `import()` (kode di dalam metode tak dieksekusi saat import modul); hanya tertangkap `tsc --noEmit` NYATA. Bukti telak untuk T-009. | Tambah `import { SyncState } from './syncState'`. | DIPERBAIKI |
| T-023 | 2026-07-13 | RENDAH | data-vault | src/services/db.ts | Generik `all<{v:number}>` tapi diindeks `['user_version']` — error tipe (runtime kebetulan benar karena nama kolom nyata `user_version`). | Generik disamakan `{user_version:number}`. | DIPERBAIKI |
| T-024 | 2026-07-13 | TINGGI | antarmuka/kripto-vault | src/ui/ChangePasswordScreen.tsx | Verifikasi password lama memanggil `VaultCrypto.unlockWithPassword({masterPassword})` — nama properti KELIRU dan 3 argumen wajib (salt/wrapPw/kdf) HILANG → verifikasi selalu gagal di runtime, ganti password tak pernah bisa dilakukan. | Diarahkan ke `VaultService.unlockWithPassword(cur)` yang mengambil salt/wrapPw/kdf dari Preferences. | DIPERBAIKI |
| T-025 | 2026-07-13 | TINGGI | rilis-ci | .github/workflows/*.yml | **CI tak pernah menjalankan typecheck** — vite/esbuild hanya strip tipe tanpa memeriksa, sehingga T-022/T-024 bisa lolos ke produksi. | Langkah `npm run typecheck` (tsc --noEmit) ditambahkan SEBELUM build di ketiga workflow. | DIPERBAIKI |
| T-021 | 2026-07-13 | SEDANG | antarmuka | src/ui/App.tsx | Layar pilih bahasa pertama-buka bisa DITUTUP DIAM-DIAM: callback `onUnlockChange` menimpa view tanpa syarat (`setView(u?'unlocked':'locked')`) — emisi status-kunci apa pun saat picker tampil melempar pengguna ke UnlockScreen sebelum sempat memilih bahasa. | Functional update: `setView(v => u?'unlocked' : v==='langpick' ? v : 'locked')` — unlock sungguhan tetap menang, emisi 'terkunci' tak menutup picker. | DIPERBAIKI |
| T-020 | 2026-07-13 | TINGGI | rilis-ci | .github/workflows/*.yml, strongbox.gradle | **Build CI GAGAL**: `invalid source release: 21` — template Capacitor 8 men-generate `sourceCompatibility JavaVersion.VERSION_21`, CI masih JDK 17. Rantai T-019→T-020 menunjukkan celah sistemik: konfigurasi build tak pernah diuji terhadap template Capacitor 8 nyata (sandbox tanpa Android SDK). | JDK CI 17→21 (3 workflow); jvmTarget Kotlin ikut 17→21 (wajib sama persis dgn Java). | DIPERBAIKI |
| T-019 | 2026-07-13 | TINGGI | rilis-ci | native/strongbox.gradle | **Build CI GAGAL total**: rujukan kelas statis `org.jetbrains.kotlin.gradle.tasks.KotlinCompile` di script `apply from:` → `MissingPropertyException 'org'` (classpath KGP tak tersedia utk resolusi statis di script eksternal). Komentar file itu sendiri sudah memperingatkan pola ini utk `kotlin{}` tapi jatuh ke lubang sama via nama kelas literal. | Cocokkan task via `t.class.name.contains(...)` (string); muat `JvmTarget` via `t.class.classLoader.loadClass(...)` saat runtime. Nol rujukan statis tersisa (diverifikasi grep). | DIPERBAIKI |
| T-013 | 2026-07-13 | TINGGI | backup-sinkron | LocalBackupPlugin.kt (writeBackupZip) | **Urutan entri ZIP salah**: `app.db` ditulis sebelum `meta.json`. ZipInputStream membaca berurutan, jadi `remoteMeta()` — yang dipanggil **setiap unlock** oleh `SyncService.decide()` — harus menstream SELURUH vault hanya untuk membaca metadata. Pada folder yang di-back app cloud, ini = unduh penuh vault tiap kali buka app. | `meta.json` ditulis DULUAN; sha256 dihitung satu pass lokal sebelum entri ditulis. `writeBackupZip` kini mengembalikan `{sha256,ts}` sehingga `push()` tak perlu baca ulang berkas. | DIPERBAIKI |
| T-014 | 2026-07-13 | SEDANG | antarmuka/backup-sinkron | Settings.tsx (disableLocalFolder) | **State yatim**: melepas folder cadangan tidak mematikan `sync.auto`/jadwal. Toggle sinkron ikut hilang dari UI (render digerbangi `localAuto.configured`) sehingga pengguna TIDAK BISA mematikannya. Bila kemudian memilih folder lain, vault langsung tertulis ke folder baru itu tanpa diminta — kejutan privasi. | `disableLocalFolder()` kini mematikan sinkron + jadwal secara eksplisit. | DIPERBAIKI |
| T-015 | 2026-07-13 | SEDANG | backup-sinkron | BackupWorker.kt | Worker menandai `lastBackupStatus=ok` walau `runAutoSyncPush` tak menulis apa pun (folder belum dipilih). UI melaporkan backup berhasil padahal nihil. | Return type dibuat nullable; `null` → status `fail` + `Result.retry()`. | DIPERBAIKI |
| T-016 | 2026-07-13 | TINGGI | backup-sinkron | BackupWorker.kt | **Konflik hantu**: worker push berkas sinkron (ts/sha baru) tanpa memperbarui `sync.lastTs`/`sync.lastSha` yang dibaca `SyncService.decide()`. Unlock berikutnya melihat berkas hasil push perangkat SENDIRI sebagai "versi lebih baru dari perangkat lain" → dialog konflik palsu, atau pull sia-sia atas berkasnya sendiri. Bug ini SUDAH ADA sejak versi Drive (worker upload tanpa update lastTs) — bukan regresi baru. | Worker kini menulis `sync.lastTs`/`sync.lastSha` ke SharedPreferences yang sama setelah push sukses. | DIPERBAIKI |
| T-017 | 2026-07-13 | RENDAH | native-android | AndroidManifest.xml | `ACCESS_NETWORK_STATE` menjadi izin **yatim** — satu-satunya konsumennya (`NetworkType.CONNECTED` di WorkManager) dicabut bersama Drive. Melanggar least-privilege & menambah baris tak perlu di Data Safety Play. | Izin dihapus. `INTERNET` tetap dipertahankan (masih dipakai assetlinks.json + HIBP). | DIPERBAIKI |
| T-018 | 2026-07-13 | SEDANG | backup-sinkron | LocalBackupPlugin.kt (runAutoSyncPush) | Menimpa berkas sinkron memakai mode `"wt"` (truncate). Tidak semua DocumentsProvider cloud mendukungnya; sebagian diam-diam memakai mode `"w"` biasa sehingga vault yang **menyusut** meninggalkan ekor byte lama → **ZIP KORUP**. | Coba `"wt"`; bila ditolak, hapus dokumen lama lalu buat ulang dari nol. | DIPERBAIKI |
| T-010 | 2026-07-13 | SEDANG | data-vault | src/services/importXml.ts, Settings.tsx | **Tanpa deteksi duplikat**: impor XML/CSV yang sama dijalankan 2x akan membuat entri ganda (title+field identik) di grup yang sama — tidak ada pengecekan title/field sebelum `saveEntry`. | Tambahkan pengecekan ringan (title sama + jumlah field sama dalam grup sama → tanya konfirmasi timpa/lewati) sebelum insert. | BARU — DITUGASKAN(data-vault) |
| T-011 | 2026-07-13 | RENDAH | antarmuka | Settings.tsx (importXmlText, onCsvPicked) | Dialog konfirmasi impor pakai `confirm()`/`alert()` bawaan browser, bukan komponen Brass Refined — tidak konsisten sistem desain dan tidak masuk tumpukan `useBack` LIFO (tombol Back perangkat berperilaku beda dari sheet kustom lain). | Ganti dengan sheet/modal kustom yang mendaftar ke `useBack`, konsisten dgn pola konfirmasi lain di app (mis. reset vault). | BARU — DITUGASKAN(antarmuka) |
| T-012 | 2026-07-13 | RENDAH | data-vault/antarmuka | importXml.ts, importCsv.ts | `parseImportXml`/`parseImportCsv` jalan sinkron di main thread tanpa batas ukuran — file ekspor sangat besar (ribuan entri) berpotensi nge-freeze UI sesaat. Tidak terjadi pada file yang diuji (90 entri), tapi tak ada guard untuk kasus ekstrem. | Tambahkan batas wajar (mis. peringatan/potong di >2000 entri) atau pindahkan parsing ke web worker bila kelak jadi keluhan nyata. | BARU — RISIKO DITERIMA(prioritas rendah, belum ada laporan nyata) |

## Riwayat audit menyeluruh

| Tanggal | Cakupan | Hasil | Vonis |
|---|---|---|---|
| 2026-07-12 | **Seluruh codebase** (53 berkas: 30 TS/TSX, 13 Kotlin, CSS, 2 workflow, manifest) — 5 putaran + 7 kontrak lintas-wilayah + sapuan pengerasan Android | Nol bug fungsional baru. Semua kontrak lintas-wilayah utuh. 2 temuan non-fungsional dicatat (T-008 risiko desain, T-009 celah jaminan mutu) | **LULUS untuk push · TERTAHAN untuk rilis** (T-007 menunggu bukti CI hijau; T-009 direkomendasikan sebelum publik) |

## Bukti dari artefak CI (APK debug, dibongkar 2026-07-12)

Analisis biner `app-debug.apk` (build 5 Juli, 12,5 MB) **mengonfirmasi dua dugaan**
yang sebelumnya hanya berbasis dokumentasi:

1. **T-007 (16 KB page size) TERBUKTI**: `libsqlcipher.so` & `libargon2jni.so` di APK
   ini ber-`p_align=0x1000` (**4 KB**) → akan **DITOLAK Play** pada target 35+.
   Dex memuat kelas `net/sqlcipher/database` (lib lawas, 42 rujukan) dan **nol**
   `net/zetetic/database/sqlcipher`. Migrasi ke sqlcipher-android bukan kehati-hatian
   berlebihan — ia wajib.
2. **Kegagalan login Google TERJELASKAN**: sertifikat penanda tangan APK ini
   *Valid from* = **waktu build itu sendiri** (Sun Jul 05 10:14:31 UTC 2026) → debug
   keystore memang **dibuat ulang tiap run CI**, sehingga SHA-1 berubah setiap build
   dan tak mungkin cocok dengan OAuth client mana pun. Perbaikan (secret
   `ANDROID_DEBUG_KEYSTORE_B64`) menyasar akar yang benar.
   SHA-1 APK ini: `19:A5:64:25:12:41:97:CA:7E:B1:35:A6:7E:19:66:1C:FA:6D:C0:41`
   (hanya berlaku untuk APK ini — jangan didaftarkan ke Cloud Console).

## Belum bisa diverifikasi dari sandbox (butuh CI / perangkat)
- Kompilasi Gradle & runtime pasca-migrasi Capacitor 8 (T-007).
- Perilaku autofill, biometrik, edge-to-edge di perangkat Android 15/16.
- Login Google end-to-end (butuh OAuth client + SHA-1 terdaftar).
