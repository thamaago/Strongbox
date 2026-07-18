## CP-016 — 2026-07-14 — Fix T-027: picker sistem tak lagi mengunci vault
- Wilayah tersentuh: kripto-vault/antarmuka (VaultService.ts, Settings.tsx,
  Dashboard.tsx)
- Ringkasan: laporan pengguna — impor CSV Pocket memaksa unlock ulang. Akar:
  kunci-saat-background menyala saat picker sistem dibuka dari dalam app.
  Penjaga expectSystemPicker() dipasang di 6 titik (impor CSV/XML, ekspor,
  impor .strongbox, folder SAF, dialog autofill ×2). Keamanan dijaga: hanya
  SATU background berikutnya yang diampuni, auto-bersih saat resume, timeout
  2 menit. Import VaultService di Dashboard dipulihkan. tsc exit 0 + vite
  build sukses.
- Titik rollback: non-git — `strongbox-CP-016-2026-07-14.zip`. Sebelumnya: CP-015.
- Risiko rollback: kembalinya T-027 (UX impor rusak). Tanpa dampak data.
- Verifikasi pasca-rollback: alur impor CSV di perangkat → akan terkunci lagi.
- Status: AMAN UNTUK ROLLBACK (tapi tidak disarankan — regresi UX nyata)
## CP-015 — 2026-07-14 — Fix urutan langkah CI: typecheck pindah ke setelah npm install
- Wilayah tersentuh: rilis-ci (3 workflow)
- Ringkasan: run CI gagal massal `Cannot find module 'react'` karena langkah
  typecheck (ditambahkan di CP-013) tersisip SEBELUM `npm install` — regex
  penyisipan salah mencocokkan "Install SDK packages". Dipindah ke setelah
  "Install dependencies" di ketiga workflow; urutan final diverifikasi grep;
  YAML valid; `tsc --noEmit` lokal dgn dependensi terpasang exit 0. Label
  "Setup Java 17" basi → 21.
- Titik rollback: non-git — `strongbox-CP-015-2026-07-14.zip`. Sebelumnya: CP-014
  (typecheck CI pasti gagal di CP-014/CP-013).
- Risiko rollback: CI kembali gagal di langkah typecheck.
- Verifikasi pasca-rollback: run workflow — gagal persis seperti log 2026-07-14.
- Status: TIDAK DISARANKAN rollback
## CP-014 — 2026-07-13 — Paket rilis: catatan GitHub+Play (6 bahasa) & 6 screenshot
- Wilayah tersentuh: rilis-ci (docs/RELEASE_NOTES_v1.1.0.md,
  store/release-notes-play.md, store/screenshots/ 6 PNG + README)
- Ringkasan: catatan rilis GitHub komprehensif v1.1.0 (dari CHANGELOG, termasuk
  catatan pembaruan utk pengguna Drive lama); "What's new" Play 6 bahasa,
  semua tervalidasi ≤500 char (410/379/411/451/465/453); 6 screenshot 1080×1920
  9:16 sesuai spek Play, dirender PIL dari palet theme.css nyata, revisi kedua
  mengganti seluruh emoji dgn ikon vektor (revisi pertama menghasilkan tofu
  pada bendera/ikon — diverifikasi visual). README screenshots menyatakan
  eksplisit: ini mockup desain, kebijakan Play menuntut tangkapan asli —
  ganti setelah build terpasang. Belum ada: feature graphic 1024×500.
- Titik rollback: non-git — `strongbox-CP-014-2026-07-13.zip`. Sebelumnya: CP-013.
- Risiko rollback: hanya kehilangan materi rilis. Tanpa dampak kode/data.
- Verifikasi pasca-rollback: —
- Status: AMAN UNTUK ROLLBACK
## CP-013 — 2026-07-13 — Kompilasi nyata: 3 error diperbaiki (1 KRITIS), typecheck masuk CI
- Wilayah tersentuh: data-vault (VaultRepository, db.ts), antarmuka
  (ChangePasswordScreen), rilis-ci (3 workflow + langkah typecheck)
- Ringkasan: pertama kalinya `tsc --noEmit` + `vite build` dijalankan sungguhan
  (dependensi dipasang di sandbox). Ditemukan T-022 (KRITIS: import SyncState
  hilang → crash tiap mutasi vault), T-024 (TINGGI: ganti password selalu gagal
  — panggilan VaultCrypto mentah salah properti + 3 argumen hilang), T-023
  (RENDAH: generik user_version). Ketiganya lolos SEMUA pemeriksaan grep/import()
  sebelumnya — bukti telak T-009. Akar sistemik T-025 ditutup: `npm run
  typecheck` kini langkah wajib sebelum build di ketiga workflow. Pasca-fix:
  tsc exit 0, vite build sukses (330 kB / 98 kB gzip), YAML valid.
- Titik rollback: non-git — `strongbox-CP-013-2026-07-13.zip`. Sebelumnya: CP-012
  (JANGAN rollback ke CP-012 ke belakang untuk rilis: mengandung T-022 crash
  mutasi & T-024 ganti-password mati — dua-duanya sudah ada sejak sebelum CP-001).
- Risiko rollback: kembalinya crash mutasi vault (T-022). TIDAK DISARANKAN.
- Verifikasi pasca-rollback: `npm run typecheck` — akan gagal dengan 10 error.
- Status: TIDAK DISARANKAN rollback
## CP-012 — 2026-07-13 — Setup satu-ketukan (autofill) + panduan cepat 2 langkah
- Wilayah tersentuh: native-android (SetupPlugin.kt baru, MainActivity),
  antarmuka (Dashboard, Settings, i18n 312×6), data kontrak (setup.ts)
- Ringkasan: aktivasi isi-otomatis kini via dialog sistem resmi
  ACTION_REQUEST_SET_AUTOFILL_SERVICE (1 ketukan) dari kartu Panduan cepat di
  Dashboard atau baris di Pengaturan. Status sumber-kebenaran dari
  AutofillManager.hasEnabledAutofillServices (resultCode OEM tak dipercaya).
  Kontrak TS↔Kotlin Setup 2/2 cocok; paritas i18n 312×6; UI bersih.
  Tanpa izin manifest baru.
- Titik rollback: non-git — `strongbox-CP-012-2026-07-13.zip`. Sebelumnya: CP-011.
- Risiko rollback: kembali ke instruksi manual setup autofill. Tanpa dampak data.
- Verifikasi pasca-rollback: /verifikasi; pastikan SetupPlugin tak terdaftar
  lagi di MainActivity bila di-rollback.
- Status: AMAN UNTUK ROLLBACK
## CP-011 — 2026-07-13 — Audit 5 putaran pasca-6-bahasa: 1 bug UX diperbaiki
- Wilayah tersentuh: antarmuka (App.tsx), auditor-akhir (temuan.md)
- Ringkasan: audit 5 putaran atas perubahan CP-007..CP-010. Ditemukan &
  diperbaiki T-021 (SEDANG: emisi onUnlockChange bisa menutup layar pilih
  bahasa pertama-buka secara diam-diam). Verifikasi lulus semua: cakupan
  per-kamus 305 kunci × 6 SEMPURNA (tanpa ganda/hilang/ekstra — pemeriksaan
  per-kamus, lebih ketat dari paritas agregat yang bisa tertipu duplikat),
  runtime strings 6 bahasa termuat + placeholder utuh, initLang tervalidasi
  whitelist LANGS (pref korup tak bisa inject), kontrak TS↔Kotlin 11/11,
  nol regresi T-019/T-020 (nol rujukan statis gradle, JDK 21 konsisten,
  ketiga YAML valid), kurung seimbang di semua .tsx/.kt/.gradle, nol import
  mati, nol console.log/Math.random di jalur rahasia, gerbang sinkron-unlock
  utuh, native nol logging.
- Titik rollback: non-git — `strongbox-CP-011-2026-07-13.zip`. Sebelumnya: CP-010.
- Risiko rollback: kembalinya T-021 (UX pertama-buka). Tanpa dampak data.
- Verifikasi pasca-rollback: /verifikasi.
- Status: AMAN UNTUK ROLLBACK
## CP-010 — 2026-07-13 — 6 bahasa + pemilih bahasa pertama-buka + listing Play
- Wilayah tersentuh: antarmuka (utama: strings.ts, i18n.ts, App.tsx, Settings.tsx),
  rilis-ci (store/listing.md, /verifikasi paritas 2→6)
- Ringkasan: riset pasar → tambah de/fr/es/pt (total 6 bahasa, 305 kunci × 6,
  paritas + konsistensi placeholder {x} diverifikasi otomatis). Layar pilih
  bahasa saat pertama buka (sebelum setup vault; praseleksi dari bahasa
  perangkat; tersimpan via setLang; tetap bisa diubah di Pengaturan). LANGS
  terpusat di strings.ts (Settings tak lagi hardcode). Command /verifikasi
  diperbarui: paritas kini wajib 6× per kunci + regex terima kutip ganda.
  Listing Play 6 bahasa dgn validasi batas karakter (judul ≤30, singkat ≤80,
  lengkap ≤4000 — semua lolos).
- Titik rollback: non-git — `strongbox-CP-010-2026-07-13.zip`. Sebelumnya: CP-009.
- Risiko rollback: kembali ke 2 bahasa; pengguna yang sudah memilih de/fr/es/pt
  akan jatuh ke fallback id (kunci pref app.lang tak dikenal versi lama —
  aman, tanpa crash, karena initLang memvalidasi terhadap LANGS).
- Verifikasi pasca-rollback: /verifikasi (ingat: angka paritas harus
  dikembalikan ke 2 bila rollback).
- Status: AMAN UNTUK ROLLBACK
## CP-009 — 2026-07-13 — Review menyeluruh seluruh agen (pasca CP-005..CP-008)
- Wilayah tersentuh: auditor-akhir (temuan.md), kripto-vault (redaksi agen) —
  tanpa perubahan kode fungsional
- Ringkasan: tiap agen memverifikasi wilayahnya dgn pemeriksaan nyata.
  kripto-vault: zeroize di finally, error AEAD generik, wrapBio tak pernah ikut
  berkas sinkron; tindak lanjut T-008 dieksekusi (redaksi invarian DEK di
  agents/kripto-vault.md dikoreksi — kalimat lama kontradiktif). data-vault:
  migrasi transaksional utuh, SyncState.touch() lengkap di 8/8 mutasi.
  antarmuka: paritas i18n 298, nol kunci hilang, nol import mati. backup-sinkron:
  kontrak TS↔Kotlin 11/11, kunci pref sinkron identik TS vs worker Kotlin.
  native-android: izin minimal (2), autofill fail-closed + FLAG_IMMUTABLE,
  FLAG_SECURE, nol logging. rilis-ci: 3 workflow konsisten (JDK 21/Node 22/
  cap add → apply-native → build), assertion SDK 36 & versi aktif.
  Terbuka: T-009 (test harness, rekomendasi pra-publik), T-010/T-011 (impor,
  non-blocker), T-012 (risiko diterima). Vonis: LULUS.
- Titik rollback: non-git — `strongbox-CP-009-2026-07-13.zip`. Sebelumnya: CP-008.
- Risiko rollback: hanya kehilangan koreksi redaksi + catatan review. Tanpa
  dampak fungsional/data.
- Verifikasi pasca-rollback: `/verifikasi`.
- Status: AMAN UNTUK ROLLBACK
## CP-008 — 2026-07-13 — Fix build CI: JDK 17→21 (invalid source release: 21)
- Wilayah tersentuh: rilis-ci (.github/workflows/build-apk.yml, build-apk-legacy.yml,
  release-aab.yml, native/strongbox.gradle)
- Ringkasan perubahan: error CI kedua pasca-fix T-019. Template Capacitor 8
  memakai sourceCompatibility 21; CI masih JDK 17 → javac menolak `-source 21`.
  JDK dinaikkan ke 21 di ketiga workflow; jvmTarget Kotlin di strongbox.gradle
  disamakan 17→21 (wajib identik dengan Java, kalau tidak Gradle gagal dengan
  error jvm target compatibility). Grep menyeluruh: tak ada referensi versi
  Java lain yang bentrok. CATATAN JUJUR: build penuh tetap tak bisa diuji di
  sandbox (tanpa Android SDK) — bukti final = run CI berikutnya.
- Titik rollback: non-git — `strongbox-CP-008-2026-07-13.zip`. Sebelumnya: CP-007
  (build PASTI gagal di CP-007: JDK mismatch).
- Risiko bila di-rollback: build CI kembali gagal 100% di tahap compile Java.
- Cara verifikasi setelah rollback: workflow build-apk gagal dgn error persis
  log 2026-07-13 kedua.
- Status: TIDAK DISARANKAN rollback (CP-007 mengandung build breaker)
## CP-007 — 2026-07-13 — Fix build CI: MissingPropertyException 'org' di strongbox.gradle
- Wilayah tersentuh: rilis-ci (native/strongbox.gradle)
- Ringkasan perubahan: build GitHub Actions gagal di baris 11 strongbox.gradle —
  rujukan kelas statis `org.jetbrains.kotlin.gradle.tasks.KotlinCompile` tidak
  bisa diresolusi di script `apply from:` (tak ikut classpath buildscript induk),
  Groovy mengira `org` property → MissingPropertyException. Fix: pencocokan task
  via nama kelas (string) + muat JvmTarget lewat classloader task saat runtime.
  Diverifikasi: nol rujukan statis tersisa, kurung seimbang. CATATAN JUJUR: build
  Gradle penuh tidak bisa dijalankan di sandbox ini (tanpa Android SDK) — bukti
  final tetap run CI berikutnya.
- Titik rollback: non-git — `strongbox-CP-007-2026-07-13.zip`. Sebelumnya: CP-006
  (build PASTI gagal di CP-006 — jangan rollback ke sana untuk keperluan rilis).
- Risiko bila di-rollback: build CI kembali gagal 100% di tahap compile Kotlin.
- Cara verifikasi setelah rollback: jalankan workflow build-apk — akan gagal
  dengan error persis seperti log 2026-07-13.
- Status: TIDAK DISARANKAN rollback (CP-006 mengandung build breaker)
## CP-006 — 2026-07-13 — Audit 5 putaran: 6 bug diperbaiki (2 TINGGI)
- Wilayah tersentuh: backup-sinkron (utama), native-android, antarmuka, auditor-akhir
- Ringkasan perubahan: audit 5 putaran atas kode pasca-penghapusan Google Sign-In.
  Ditemukan & diperbaiki: T-013 (TINGGI, urutan entri ZIP → remoteMeta menstream
  seluruh vault tiap unlock), T-016 (TINGGI, konflik hantu — worker push tanpa
  update sync.lastTs; bug ini sudah ada sejak versi Drive), T-018 (SEDANG, mode
  "wt" tak universal → ZIP korup saat vault menyusut), T-014 (SEDANG, lepas folder
  tak mematikan sinkron), T-015 (SEDANG, status backup palsu), T-017 (RENDAH,
  izin ACCESS_NETWORK_STATE yatim). Verifikasi: kontrak TS↔Kotlin cocok 11/11,
  paritas i18n 298 kunci, nol import mati, nol console.log, kurung Kotlin seimbang.
  DIPASTIKAN AMAN: berkas sinkron tidak pernah memuat plaintext (app.db terenkripsi
  SQLCipher + wrapPw yang tak berguna tanpa master password); wrapBio sengaja
  TIDAK ikut (kunci Keystore per-perangkat); gerbang unlock-vs-pull masih utuh;
  autofill service exported terjaga BIND_AUTOFILL_SERVICE; nol logging native.
- Titik rollback:
  - git: tidak tersedia di sandbox ini
  - non-git: `strongbox-CP-006-2026-07-13.zip`. Sebelumnya: CP-005.
- Risiko bila di-rollback: mengembalikan 6 bug di atas, dua di antaranya TINGGI.
  T-018 khususnya berisiko KORUPSI berkas sinkron. **Format berkas sinkron BERUBAH
  lagi di checkpoint ini** (urutan entri ZIP: meta.json duluan). Berkas lama tetap
  BISA DIBACA (applyBackupZip iterasi semua entri, tak bergantung urutan), jadi
  rollback dari CP-006 ke CP-005 aman dari sisi baca. Skema app.db tidak berubah.
- Cara verifikasi setelah rollback: `/verifikasi`; cek `writeBackupZip` kembali
  bertipe String dan `putNextEntry(ZipEntry(FILE))` muncul sebelum `meta.json`.
- Status: AMAN UNTUK ROLLBACK (kompatibilitas baca dua arah terjaga)
## CP-005 — 2026-07-13 — Google Sign-In/OAuth DIHAPUS → sinkron folder SAF
- Wilayah tersentuh: backup-sinkron (utama), native-android, antarmuka, rilis-ci, data-vault
- Ringkasan perubahan: Google Sign-In/OAuth/Drive API dicabut total. Dihapus:
  `DriveBackupPlugin.kt`, `DriveSync.kt`, `src/services/driveBackup.ts`, dependensi
  `play-services-auth`. Penggantinya: sinkron lewat folder SAF pilihan pengguna —
  app menulis satu berkas `strongbox-sync.strongbox` ke folder itu; bila folder
  berada di app cloud (Drive/Dropbox/dll.), app cloud tsb yang menyinkronkan.
  Penjadwalan WorkManager + sinkron dipindah ke `LocalBackupPlugin`. Jalur
  integritas disatukan di `applyBackupZip()`. Kontrak TS↔Kotlin diverifikasi
  cocok 11/11 metode; paritas i18n 298 kunci OK; nol import mati.
- Titik rollback:
  - git: tidak tersedia di sandbox ini
  - non-git: `strongbox-CP-005-2026-07-13.zip`. Titik rollback SEBELUMNYA (masih
    punya Google Sign-In) = CP-004.
- Risiko bila di-rollback: mengembalikan Google Sign-In berarti mengembalikan
  SELURUH blocker OAuth rilis (Cloud Console, 3 OAuth client, consent screen
  "In production") + akar penyebab kegagalan login yang tercatat di temuan.
  **Risiko data**: format berkas sinkron BERUBAH (dulu file `app.db` telanjang di
  Drive folder "Strongbox Backups"; kini ZIP `strongbox-sync.strongbox` di folder
  SAF). Rollback kode TIDAK otomatis mengembalikan berkas lama di cloud — pengguna
  yang sudah sinkron dengan v1.1.0 harus ekspor manual dulu sebelum rollback.
  Skema DB app.db sendiri TIDAK berubah (aman).
- Cara verifikasi setelah rollback: `/verifikasi`; pastikan `play-services-auth`
  kembali ada di `native/strongbox.gradle` dan `DriveBackupPlugin` terdaftar di
  `MainActivity.kt`; siapkan ulang OAuth client sebelum uji login.
- Status: BERSYARAT — aman untuk kode, TAPI pengguna yang sudah memakai sinkron
  folder wajib ekspor `.strongbox` manual sebelum rollback (format transport beda).
## CP-004 — 2026-07-13 — Review tim agen atas fitur impor XML (pro/kontra)
- Wilayah tersentuh: auditor-akhir (temuan.md) — tidak ada perubahan kode fungsional
- Ringkasan perubahan: seluruh agen wilayah diminta meninjau kerja sesi
  sebelumnya (CP-003, impor XML). Ditemukan 3 celah non-kritis baru (T-010
  duplikasi saat re-import, T-011 dialog konfirmasi tak konsisten desain, T-012
  parsing sinkron tanpa batas ukuran) — semua SEDANG/RENDAH, tidak memblokir.
  Verdict: LULUS DENGAN CATATAN.
- Titik rollback: non-git — `strongbox-CP-004-2026-07-13.zip` (setara CP-003
  + tiga baris temuan baru di `.claude/temuan.md`)
- Risiko bila di-rollback: hanya kehilangan catatan temuan T-010..T-012 —
  tidak ada dampak fungsional/data.
- Cara verifikasi setelah rollback: baca `.claude/temuan.md`, pastikan T-010
  s/d T-012 ada/tidak sesuai tujuan rollback.
- Status: AMAN UNTUK ROLLBACK
## CP-003 — 2026-07-13 — Impor XML gaya Pocket/eWallet/Handy Safe
- Wilayah tersentuh: data-vault (importXml.ts baru), antarmuka (Settings.tsx, i18n)
- Ringkasan perubahan: tambah parser `src/services/importXml.ts` untuk format
  backup lama aplikasi ini sendiri (skema groups>entry>field, atribut hidden).
  Grup & field kustom dipertahankan utuh (bukan diratakan seperti CSV). Picker
  impor di Settings kini menerima `.xml/.xhtml` sekaligus `.csv`, format
  dideteksi dari isi file (`looksLikePocketXml`), bukan ekstensi — supaya file
  sejenis dengan nama/ekstensi ganjil (mis. `*_xml.xhtml`) tetap terbaca.
  Diuji dengan xmldom sementara (dev-only, sudah dibersihkan) terhadap file
  backup nyata pengguna: 90 entri di 10 grup terbaca, 0 dilewati.
- Titik rollback:
  - git: tidak tersedia di sandbox ini
  - non-git: `strongbox-CP-003-2026-07-13.zip`
- Risiko bila di-rollback: kehilangan opsi impor XML lama; tidak ada migrasi
  skema DB baru di checkpoint ini (fields/groups memakai kolom yang sudah ada).
- Cara verifikasi setelah rollback: `/verifikasi`; pastikan grep
  `import.csvSub` di `strings.ts` kembali ke teks tanpa "XML" bila memang
  tujuan rollback-nya menghapus fitur ini.
- Status: AMAN UNTUK ROLLBACK (tidak menyentuh data vault yang sudah ada,
  hanya menambah jalur impor baru)
## CP-002 — 2026-07-12 — Audit kepatuhan Google Play (target API, versioning, permission)
- Wilayah tersentuh: rilis-ci (apply-native.mjs, release-aab.yml, CHANGELOG.md)
- Ringkasan perubahan: audit menyeluruh source code vs standar minimum Google
  Play (target API level, 16 KB page size, permission, data safety, signing).
  Ditemukan & diperbaiki 2 bug nyata: (1) `apply-native.mjs` tidak memverifikasi
  compileSdk/targetSdk hasil generate — hanya berasumsi dari komentar basi;
  (2) `release-aab.yml` inject versionCode/versionName lewat `sed` tanpa
  verifikasi keberhasilan, berisiko upload AAB dengan versionCode duplikat
  (ditolak Play). Item lain (16KB page size, permission minimal, allowBackup=false,
  scope Drive `drive.file`, tanpa dependensi analytics/ads) sudah SESUAI standar
  dan tidak perlu diubah. Privacy policy masih berisi placeholder
  `[ISI TANGGAL PUBLISH]`/`[EMAIL ANDA]` — ini tugas konten, bukan kode, sudah
  ditandai ⛔ di `store/release-checklist.md`.
- Titik rollback:
  - git: tidak tersedia di sandbox ini
  - non-git: `strongbox-CP-002-2026-07-12.zip`
- Risiko bila di-rollback: kembali kehilangan 2 assertion di atas — risiko
  praktis: rilis AAB berikutnya bisa gagal submit ke Play tanpa peringatan dini
  di CI. Tidak ada perubahan skema DB/kripto/data pengguna di checkpoint ini.
- Cara verifikasi setelah rollback: jalankan `/verifikasi`; jalankan
  `node scripts/apply-native.mjs` setelah `npx cap add android` dan pastikan
  baris assertion compileSdk/targetSdk muncul di log.
- Status: AMAN UNTUK ROLLBACK (murni perbaikan CI/tooling, tanpa dampak data)
# Riwayat Versi & Titik Rollback

Register ini dikelola **hanya** oleh subagen `riwayat-versi`. Jangan dihapus —
ini memori jangka panjang untuk kembali ke versi sebelumnya bila terjadi error.

## CP-001 — 2026-07-12 — Baseline analisis menyeluruh + penambahan agen riwayat-versi
- Wilayah tersentuh: rilis-ci (devkit), riwayat-versi (baru)
- Ringkasan perubahan: analisis sistematis seluruh kode (src/, native/, .claude/,
  CI); ditemukan drift `/verifikasi.md` (masih pakai `node --check` lama, bukan
  `import()` sesuai skill `verification-loop` + instinct `verify-import-not-check`)
  dan diperbaiki; ditambahkan subagen `riwayat-versi` untuk checkpoint & rollback.
- Titik rollback:
  - git: tidak tersedia di sandbox ini (deliverable berupa zip, tanpa riwayat `.git`)
  - non-git: `strongbox-CP-001-2026-07-12.zip` (state sebelum sesi ini disebut
    v1.0.0 di CHANGELOG/plugin.json — itulah titik rollback bila diperlukan)
- Risiko bila di-rollback: kehilangan perbaikan drift `/verifikasi.md` dan agen
  `riwayat-versi` ini sendiri; tidak ada perubahan skema DB/kripto di sesi ini
  sehingga rollback kode = rollback penuh, tanpa risiko data.
- Cara verifikasi setelah rollback: jalankan `/verifikasi`; pastikan agen yang
  ada kembali ke 8 agen semula (tanpa `riwayat-versi`) bila memang itu tujuannya.
- Status: AMAN UNTUK ROLLBACK
