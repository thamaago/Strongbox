## CP-041 — 2026-08-02 — Spec desain backup efisien (dedup + VACUUM) — dokumen saja
- Wilayah: docs/ — HANYA dokumentasi. NOL perubahan kode/perilaku.
- Isi: docs/DESAIN-backup-efisien.md — desain teknis efisien untuk menghentikan
  penumpukan backup:
  • A. Dedup skip-if-unchanged (kunci = sha256(app.db)+salt+wrapPw+kdf; hindari
    upload SAF identik; memakai sha256File yang sudah ada; menetralkan gejala T-058).
  • B. Kompaksi VACUUM (B2 in-place terjamin terenkripsi default; B1 VACUUM INTO
    hanya setelah device-verify output terenkripsi — PERINGATAN plaintext).
  • C. Retensi bertingkat GFS (pelengkap).
  • Testability via unit murni BackupPolicy (pola FieldClassifier) + rencana uji
    + kompatibilitas format (.strongbox tak berubah).
- Berbasis riset praktik KeePass (backup-on-change, GFS) + inspeksi kode aktual.
- Titik rollback: `strongbox-CP-041-2026-08-02.zip`. Sebelumnya: CP-040.
- Status: SPEC — menunggu urutan penerapan (bug restore → CI hijau → implement).

## CP-040 — 2026-08-02 — Instrumentasi diagnostik jalur restore/folder (T-058)
- Wilayah: native-android (MainActivity, LocalBackupPlugin) — logging saja.
- Pemicu: pengguna pilih (B) — konfirmasi bug restore dgn bukti dulu.
- Ditambahkan (metadata-saja, via logger yang ada):
  • [boot] recreated=<bool> → deteksi process-death saat picker (login-ulang).
  • [folder] masuk onFolderPicked → pilih-folder = aktifkan backup, BUKAN restore.
  • [backup] ukuran app.db ditulis (kecil=kosong) + jumlah berkas dihapus rotasi.
  • [restore] syncPull: SYNC_FILE ada/tidak + ukuran dipulihkan.
- TIDAK menyentuh logika restore/backup — hanya menambah baris log. Nol rahasia
  (redact/present tak perlu; hanya ukuran/boolean/nama berkas).
- VERIFIKASI: struktural brace/paren OK (2 berkas) · tsc exit 0 · 127 uji.
- BELUM TERVERIFIKASI: Kotlin tak dikompilasi di sandbox → menambah tumpukan
  native yg menunggu CI (T-047/50/51/52/53/54 + T-056 + T-058). Logging = risiko
  rendah, tapi CI tetap gerbang.
- Titik rollback: `strongbox-CP-040-2026-08-02.zip`. Sebelumnya: CP-039.
- Risiko rollback: hilang instrumentasi; nol dampak fungsi.
- Status: MENUNGGU CI + pembacaan log perangkat.

## CP-039 — 2026-08-02 — Fix P0: crash "app keluar" saat restore (T-056)
- Wilayah: kripto-vault/data-vault (VaultService.restoreFromSync — TS).
- Pemicu: laporan pengguna — app keluar/crash saat restore data.
- Akar (dari kode): restore menimpa app.db saat koneksi SQLCipher masih terbuka
  → abort SQLite native (SIGABRT) tak tertangkap try/catch → proses mati.
- Fix: closeDatabase() SEBELUM syncPull menimpa; try/finally → selalu terkunci
  pasca operasi (unlock berikutnya membuka DB yang benar). Pola sama dgn
  unlockWithRecovery. Pure TS.
- VERIFIKASI: tsc exit 0 · 127 lolos/1 skip. TIDAK device-confirmed — crash-nya
  native, jadi bukti hilangnya butuh logcat/perangkat. Fix ini benar secara
  higiene DB apa pun penyebab pastinya (correct-regardless).
- CATATAN keyakinan: `tmp` sedirektori dgn `dbFile` → renameTo biasanya sukses
  (fallback copyTo in-place jarang), jadi keyakinan "swap-file = penyebab" SEDANG,
  bukan tinggi. Bukti definitif = logcat saat crash.
- Terkait: T-057 (importLocal risiko laten sama; belum diperbaiki — terkendala
  picker-cancel; butuh fix native/picker-aware).
- Titik rollback: `strongbox-CP-039-2026-08-02.zip`. Sebelumnya: CP-038.
- Risiko rollback: kembali ke overwrite-saat-terbuka (crash muncul lagi).
- Status: DIPERBAIKI (kode) — menunggu konfirmasi perangkat/logcat.

## CP-038 — 2026-08-02 — CI release gate hardening (T-055, hanya workflow)
- Wilayah: rilis-ci — HANYA .github/workflows/. NOL perubahan source produksi
  (Kotlin/TS/crypto/SQLCipher/autofill/passkey/skema DB tak disentuh).
- Tujuan: AAB rilis tak boleh diproduksi bila unit test native gagal.
- Perubahan:
  • release-aab.yml: + step "Android unit tests (release variant) — GATE RILIS"
    (`./gradlew testReleaseUnitTest`) SEBELUM decode keystore & bundleRelease.
  • build-apk-legacy.yml: + `testDebugUnitTest` sebelum assembleDebug (jalur
    cadangan uji-perangkat tetap aktif → layak diberi gate yang konsisten).
  • build-apk.yml: TIDAK diubah (sudah punya testDebugUnitTest; varian debug
    cocok utk build debug-nya).
- Debug vs Release verification: build-apk.yml membangun assembleDebug →
  testDebugUnitTest (varian debug). release-aab.yml membangun bundleRelease →
  testReleaseUnitTest (varian yang benar-benar dirilis). Unit test JVM tak
  terpengaruh R8/minify.
- Legacy: BUKAN obsolete (dipicu manual utk APK uji-perangkat Cap6/SDK34, eksplisit
  bukan jalur Play). Tak dihapus; diberi gate. Rekomendasi: pensiunkan bila jalur
  Cap8 sudah device-verified.
- VERIFIKASI LOKAL: YAML valid ×3; nol secret dicetak; task test valid (config
  Gradle ada). testReleaseUnitTest TAK dijalankan lokal (tanpa Android SDK/Gradle
  di sandbox — dl.google.com diblokir). Uji yang dijalankannya (FieldClassifier)
  sudah terbukti lolos via kotlinc (Phase-1).
- GITHUB EXECUTION: NOT RUN — butuh eksekusi GitHub Actions sisi repo.
- Titik rollback: `strongbox-CP-038-2026-08-02.zip`. Sebelumnya: CP-037.
- Risiko rollback: kembali ke rilis tanpa gate native; nol dampak fungsi app.
- Status: WORKFLOW PREPARED — actual GitHub execution pending.

## CP-037 — 2026-08-02 — Autofill: ekstrak deteksi field jadi logika teruji (T-054)
- Wilayah: native-android (FieldClassifier.kt baru + delegasi di
  StrongboxAutofillService + FieldClassifierTest.kt + strongbox.gradle +
  build-apk.yml). Cermin TS: tests/fieldClassifier.logic.test.ts.
- Pemicu: 'perbaiki autofill'. Perbaikan akar (T-053) sudah menargetkan
  inputType/htmlInfo tapi belum terbukti & belum punya uji.
- Keputusan JUJUR: daripada menumpuk kode native buta lagi, memindahkan
  KEPERCAYAAN — ekstrak logika keputusan ke unit murni yang BISA diuji.
- Perubahan: FieldClassifier (murni) memutuskan USERNAME/PASSWORD/NONE dari
  sinyal; parseStructure hanya baca node → delegasi. Nol perubahan perilaku
  vs T-053, hanya struktur agar teruji.
- Bukti nyata: 8 uji logika (cermin TS) LOLOS di sandbox — termasuk kasus
  Instagram. Total 127 uji. + FieldClassifierTest.kt & langkah CI
  `testDebugUnitTest` agar Kotlin diuji di gerbang sesungguhnya.
- BELUM TERVERIFIKASI: Kotlin tetap tak dikompilasi/dijalankan di sandbox.
  Tapi kini CI akan MENJALANKAN uji-nya (bukan hanya assemble) → verifikasi
  Kotlin nyata pertama kali utk logika ini.
- Menumpuk: masih ada 5 perubahan native menunggu CI hijau (T-047/50/51/52/53).
- Titik rollback: `strongbox-CP-037-2026-08-02.zip`. Sebelumnya: CP-036.
- Risiko rollback: kembali ke deteksi tak-teruji; aman secara data.
- Status: MENUNGGU KONFIRMASI CI (kini termasuk uji unit Kotlin)

## CP-036 — 2026-07-23 — Autofill: deteksi field via inputType/htmlInfo (T-053)
- Wilayah: native-android (StrongboxAutofillService.parseStructure).
- Pemicu: LOG DIAGNOSTIK dari pengguna — bukti pertama berbasis data nyata.
- Bukti: ~19 panggilan onFillRequest, hampir semua userField=tidak passField=tidak.
  Service DIPANGGIL benar; masalahnya murni DETEKSI FIELD. Dugaan package_name/
  DAL (T-050 arah investigasi) terbantah — alur tak pernah sampai pencocokan.
- Akar: parseStructure hanya baca autofillHints + tebak teks. Aplikasi nyata
  (Instagram dll) sering tak set hint tapi SELALU set inputType/htmlInfo — yang
  diabaikan total. Itu sebab hampir semua form gagal.
- Perbaikan: deteksi ditulis ulang — inputType (varian PASSWORD/EMAIL/WEB) &
  htmlInfo (type=password, autocomplete, name) jadi sinyal utama; teks jadi
  cadangan. Log [parse] ditambah utk verifikasi lanjutan di perangkat.
- Tak menyentuh anti-phishing: resolveMatchKey + DAL utuh.
- VERIFIKASI: struktural brace/paren OK · simbol fully-qualified (tanpa import
  baru) · tsc exit 0 · 119 uji. Kotlin TAK dikompilasi di sandbox → CI gerbang.
- Titik rollback: `strongbox-CP-036-2026-07-23.zip`. Sebelumnya: CP-035.
- Risiko rollback: kembali ke deteksi lemah (autofill nyaris tak jalan). Jangan
  di-rollback.
- Status: MENUNGGU KONFIRMASI CI + verifikasi log perangkat

## CP-035 — 2026-07-22 — Diagnosa autofill: akses in-app (lihat/salin/bagikan) (T-052)
- Wilayah: native-android (DiagnosticsPlugin + daftar di MainActivity),
  antarmuka (diagnostics.ts, DiagnosticsScreen.tsx, wiring Dashboard/Settings,
  i18n 14×6).
- Pemicu: pengguna ingin log lebih mudah diakses & disalin utk dikirim analisa.
- Perubahan: layar Diagnostik in-app (Setelan → Diagnostik autofill) — lihat log,
  tombol Salin/Kosongkan, dan aktifkan autofill satu-ketuk (SetupPlugin). Tak
  perlu adb lagi (jalur adb lama tetap ada).
- Keamanan (penting): log tetap HANYA metadata (redact/present). Walau kini
  mudah keluar dari sandbox (disalin/dibagikan), nol rahasia yang bisa bocor.
  Ditegaskan: salin via ClipboardSvc TANPA secret-flag (memang bukan sandi).
- VERIFIKASI: tsc exit 0 · 119 lolos/1 skip · i18n parity 350×6 · struktural
  Kotlin OK (DiagnosticsPlugin, MainActivity).
- BELUM TERVERIFIKASI: Kotlin tak dikompilasi di sandbox — CI gerbang nyata.
  (Catatan: masih menumpuk dgn T-047/T-050/T-051 yang juga menunggu CI hijau.)
- Titik rollback: `strongbox-CP-035-2026-07-22.zip`. Sebelumnya: CP-034.
- Risiko rollback: membuang layar diagnostik in-app; nol dampak fitur inti. Aman.
- Status: MENUNGGU KONFIRMASI CI

## CP-034 — 2026-07-22 — Pencatat diagnosa autofill terkontrol (T-051)
- Wilayah: native-android (3 berkas baru + instrumentasi 2 berkas + manifest).
- Pemicu: permintaan pengguna — logger khusus utk melacak 'autofill tak muncul',
  yang hanya bisa diakses dengan cara tertentu.
- Desain (aman utk manajer sandi):
  • MATI default; aktif hanya via adb broadcast ber-TOKEN (DiagnosticsReceiver).
  • Tulis ke penyimpanan PRIVAT aplikasi (filesDir/diag), BUKAN Logcat → tak
    terbaca aplikasi lain / alat logcat.
  • HANYA metadata (redact=panjang+sidik, present=ada/tidak). TAK PERNAH
    username/password/isi field/domain penuh/judul.
  • Auto-off 24 jam, batas 64 KB, hapus jejak saat dimatikan.
- Titik log menjawab langsung keluhan: apakah service DIPANGGIL, field terdeteksi,
  matchKey apa, dan berapa kandidat cocok (langsung/DAL/total).
- VERIFIKASI: brace/paren OK di 5 berkas · manifest XML valid · audit grep: nol
  nilai mentah ke log (redact/present dipaksa) · tsc + 119 uji hijau.
- BELUM TERVERIFIKASI: Kotlin tak dikompilasi di sandbox — CI gerbang nyata.
- CATATAN RILIS (T-051): idealnya dikompilasi-keluar via BuildConfig.DEBUG
  sebelum Play Store. Aman sekarang, tapi jadikan follow-up.
- Titik rollback: `strongbox-CP-034-2026-07-22.zip`. Sebelumnya: CP-033.
- Risiko rollback: membuang alat diagnosa; nol dampak fitur. Aman.
- Status: MENUNGGU KONFIRMASI CI

## CP-033 — 2026-07-22 — Autofill: perbaiki tawaran simpan & deteksi field (T-050)
- Wilayah: native-android (StrongboxAutofillService.kt).
- Pemicu: laporan pengguna — autofill tak muncul saat isi username & tak
  menawarkan simpan akun baru (dibanding Samsung Pass/LastPass).
- Diagnosa: dua akar terpisah.
  (A) BUKAN bug — Autofill klasik harus DIAKTIFKAN manual di Setelan → Sistem →
      Layanan isi otomatis. Ini jalur berbeda dari Credential Provider passkey.
  (B) BUG — SaveInfo selalu USERNAME|PASSWORD → OS hanya memicu save bila kedua
      field ada; form username-saja / login dua-langkah tak pernah menawarkan
      simpan. Heuristik deteksi field juga sempit.
- Perbaikan (B): tipe SaveInfo diturunkan dari field yg terdeteksi +
  FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE utk login dua-layar; heuristik diperluas
  (phone/username/account + varian ID + AUTOFILL_TYPE_TEXT). Nol perubahan
  jalur anti-phishing (resolveMatchKey/DAL tetap).
- VERIFIKASI: keseimbangan brace/paren OK · simbol via import lama · tsc exit 0 ·
  119 lolos/1 skip. Kotlin TIDAK dikompilasi di sandbox — CI gerbang sesungguhnya.
- Titik rollback: `strongbox-CP-033-2026-07-22.zip`. Sebelumnya: CP-032.
- Risiko rollback: kembali ke save-hanya-jika-dua-field. Aman.
- Status: MENUNGGU KONFIRMASI CI + uji perangkat

## CP-032 — 2026-07-22 — Kunci kompatibilitas impor iCloud Keychain (T-049)
- Wilayah tersentuh: tes (importCsv.test.ts), antarmuka (i18n subtitle impor),
  docs (README). NOL perubahan kode parser.
- Pemicu: pertanyaan pengguna soal data dari iPhone.
- Temuan: ekspor "Passwords" Apple (header Title/URL/Username/Password/Notes/
  OTPAuth) sudah ter-parse benar oleh jalur generik importCsv yang ada — termasuk
  OTPAuth→TOTP & pembedaan multi-akun via username. Tak perlu perbaikan.
- Perubahan: uji Apple dijadikan PERMANEN (cegah regresi bila parser diubah);
  'Apple' ditambahkan ke subtitle impor 6 bahasa (parity 335×6 terjaga) & README.
- VERIFIKASI: tsc exit 0 · 119 lolos/1 skip (8 berkas) · i18n parity OK.
- Batas jujur: diuji thd FORMAT ekspor Apple terdokumentasi, bukan file asli
  perangkat; Apple bisa ubah kolom antar versi iOS. Hanya CSV — file backup
  iCloud/Finder & blob Keychain terenkripsi di luar jangkauan (tak ada app iOS).
- Titik rollback: `strongbox-CP-032-2026-07-22.zip`. Sebelumnya: CP-031.
- Risiko rollback: hanya membuang 1 uji + label dokumentasi; nol dampak fungsi.
- Status: AMAN

## CP-031 — 2026-07-22 — Daftar: tampilkan username (bukan domain) utk bedakan akun (T-048)
- Wilayah tersentuh: data-vault (VaultRepository.ts), antarmuka (Dashboard.tsx),
  tes (tests/entryUsername.test.ts). Pemicu: permintaan pengguna.
- Perubahan: baris kedua tiap entri kini menampilkan USERNAME, fallback ke domain
  bila kosong — agar beberapa akun pada situs sama (mis. banyak Instagram) bisa
  dibedakan saat memilih kredensial.
- Keputusan desain penting: username diambil via subquery berkorelasi (satu query,
  BUKAN N+1 — selaras dgn render bertahap CP-029), dan dikenali dari SIFAT field
  (non-secret, bukan totp, position terkecil), BUKAN dari label 'Username' yang
  bergantung bahasa. Ini menutup bug lintas-bahasa sebelum terjadi.
- VERIFIKASI: tsc exit 0 · 118 lolos/1 skip (8 berkas, +4 uji sql.js nyata yang
  menjalankan subquery persis, termasuk kasus label 'Nama pengguna').
- CATATAN: perubahan murni TS/UI — gerbang sandbox penuh berlaku di sini
  (berbeda dgn lapisan Kotlin). Tak ada caveat perangkat untuk fitur ini.
- Titik rollback: `strongbox-CP-031-2026-07-22.zip`. Sebelumnya: CP-030.
- Risiko rollback: baris kedua kembali menampilkan domain; nol dampak data. Aman.
- Status: AMAN

## CP-030 — 2026-07-22 — Fix build CI: kelas induk CredentialProviderService (T-047)
- Wilayah tersentuh: native-android (StrongboxCredentialProviderService.kt —
  SATU baris impor). Register: temuan.md, riwayat-versi.md.
- Pemicu: `compileDebugKotlin` GAGAL di CI dengan 4 error (1× "not abstract",
  3× "overrides nothing").
- Akar: kelas meng-extends CredentialProviderService versi FRAMEWORK
  (`android.service.credentials`) sementara seluruh isinya — nama metode,
  tipe request/response, exception — ditulis untuk versi ANDROIDX
  (`androidx.credentials.provider`). Framework menuntut `onBeginCreateCredential`,
  androidx memakai `onBeginCreateCredentialRequest`. Hanya impor induk yang salah.
- Perbaikan: impor diganti ke `androidx.credentials.provider.CredentialProviderService`.
  Dependensi `androidx.credentials:credentials:1.3.0` sudah ada sejak awal;
  aksi manifest tetap `android.service.credentials.CredentialProviderService`
  (benar — kelas androidx meng-extends kelas framework).
- Tinjauan proaktif (agar tak bolak-balik CI): CreateEntry, PublicKeyCredentialEntry,
  BeginGet/BeginCreateCredentialResponse, PendingIntent FLAG_MUTABLE, kovarians
  List<PublicKeyCredentialEntry> → List<CredentialEntry> — semua sesuai 1.3.0.
  Nol sisa impor `android.service.credentials` di seluruh .kt.
- PELAJARAN (penting, diabadikan): gerbang sandbox (tsc + vitest) TIDAK BISA
  melihat Kotlin sama sekali. Klaim "kontrak native↔JS cocok" di CP-025 hanya
  mencakup kunci parameter, BUKAN konformansi API Android. Untuk lapisan Kotlin,
  CI adalah gerbang pertama yang sesungguhnya — bukan audit sandbox.
- VERIFIKASI: pemeriksaan API manual + grep konsistensi. TIDAK ada kompilasi
  Kotlin di sandbox — konfirmasi sesungguhnya HARUS dari CI run berikutnya.
- Titik rollback: `strongbox-CP-030-2026-07-22.zip`. Sebelumnya: CP-029.
- Risiko rollback: mengembalikan build gagal. Jangan di-rollback tanpa alasan.
- Status: MENUNGGU KONFIRMASI CI

## CP-029 — 2026-07-22 — Audit memori/RAM + render bertahap daftar (T-045, T-046)
- Wilayah tersentuh: antarmuka (Dashboard.tsx). Register: temuan.md, riwayat-versi.
- Pemicu: permintaan pengguna memastikan app tidak boros RAM/memori perangkat.
- SUDAH BAIK (terverifikasi dari kode, bukan asumsi):
  • Argon2id bertingkat menurut RAM perangkat: 64 MiB (≥3 GB) / 32 MiB (1.5–3 GB)
    / 16 MiB (low-RAM via `isLowRamDevice`) — dan hanya TRANSIEN saat unlock.
  • SQLCipher disetel hemat: `cache_size=-1500` (~1.5 MB), `mmap_size=0` (tak
    memetakan DB ke memori), `temp_store=FILE` (temp ke disk, bukan RAM).
  • Backup/sinkron mengalirkan `app.db` (buffer 8 KB) + SHA-256 streaming —
    DB tak pernah ditahan utuh di memori.
  • Nol kebocoran timer: kedua `setInterval` (App.tsx, EntryEditor.tsx) punya
    `clearInterval` di cleanup. WebView passkey di-`destroy()` saat selesai.
- DIPERBAIKI (T-045): daftar entri dirender sekaligus tanpa virtualisasi →
  kini bertahap 150/tahap via IntersectionObserver + cleanup disconnect.
  Menekan jumlah node DOM pada vault besar tanpa mengubah hasil filter.
- RISIKO DITERIMA (T-046): impor membaca berkas utuh ke RAM + DOMParser penuh
  (dimensi memori dari T-012). Aksi sekali-jalan; ambang ukuran belum dipasang.
- VERIFIKASI: tsc exit 0 · 114 lolos/1 skip · hooks sebelum early-return (174 vs 189).
- BELUM TERVERIFIKASI (jujur): tak ada profiling nyata — sandbox tanpa Android.
  Angka RSS/heap sesungguhnya HARUS diukur dgn Android Studio Profiler di
  perangkat, terutama puncak saat unlock (Argon2) dan scroll vault besar.
- Titik rollback: `strongbox-CP-029-2026-07-22.zip`. Sebelumnya: CP-028.
- Risiko rollback: mengembalikan render sekaligus; nol dampak data. Aman.
- Status: AMAN

## CP-028 — 2026-07-22 — Passkey: hapus prompt biometrik ganda (T-042 diperbaiki)
- Wilayah tersentuh: native-android (PasskeyActivity.kt), kripto-vault
  (passkeyBridge.ts — komentar). Register: temuan.md, riwayat-versi.md.
- Pemicu: permintaan "perbaiki hal yang membebani" dari penilaian kompetitif —
  T-042 satu-satunya beban yang ada di ranah kode.
- Revisi penilaian sendiri (JUJUR): T-042 sebelumnya kutandai "keputusan
  device-only". Pembacaan kode membatalkan itu — unlock native memanggil
  `BiometricVaultOpener` lalu LANGSUNG `db.close()` tanpa memakai handle-nya;
  komentar aslinya sendiri menyatakan "DB Kotlin tak dipakai utk kripto". Jadi
  satu opsi jelas didominasi, tak perlu perangkat untuk memutuskan.
- Perubahan: unlock native dicabut dari kedua jalur (create & get) → UV kini
  SATU KALI di WebView via `passkeyBridge.ensureUnlocked()` (yang memang
  menghasilkan DEK). `promptSubtitle()` yang jadi yatim ikut dihapus; komentar
  header + komentar bridge diperbarui. OPSI A (penyerahan DEK native→JS, sensitif)
  TIDAK dipakai.
- Keamanan: tidak berkurang. Memuat bundel app di WebView tak mendekripsi apa
  pun, jadi tak ada rahasia terakses sebelum UV. Yang hilang hanya prompt
  seremonial yang hasilnya dibuang.
- VERIFIKASI: tsc exit 0 · 114 lolos/1 skip (7 berkas) · keseimbangan brace/paren
  Kotlin OK · nol sisa referensi ke yang dihapus.
- BELUM TERVERIFIKASI (jujur): Kotlin TIDAK dikompilasi di sandbox (tanpa Android
  SDK) — pemeriksaan hanya struktural, bukan bukti kompilasi. Alur passkey
  ujung-ke-ujung tetap menunggu perangkat Android 14+.
- Konsekuensi tercatat: T-044 (passkey kini butuh biometrik aktif; bukan regresi).
- Titik rollback: `strongbox-CP-028-2026-07-22.zip`. Sebelumnya: CP-027.
- Risiko rollback: mengembalikan prompt ganda; nol dampak pada fitur lain. Aman.
- Status: AMAN (kode); passkey tetap menunggu verifikasi perangkat.

## CP-027 — 2026-07-22 — Verifikasi kelengkapan backup (T-043, tanpa perubahan kode)
- Wilayah tersentuh: HANYA register (temuan.md) — tidak ada perubahan kode.
- Pemicu: pertanyaan pengguna "apakah semuanya terbackup otomatis?".
- Hasil verifikasi (dari kode, bukan ingatan):
  • Backup (auto/ekspor/push) = salinan `app.db` terenkripsi UTUH via
    `writeBackupZip` (stream berkas), bukan serialisasi tabel → SEMUA tabel
    termasuk `passkeys`/`deleted_passkeys` otomatis ikut; mustahil "tabel baru
    terlupa".
  • `meta.json` membawa salt/wrapPw/kdf → restore master-password jalan di HP baru.
  • `mergeSync` mencakup jalur passkey (passkeysFromRemote/Deleted).
  • Dua wrap SENGAJA per-perangkat & DIVERIFIKASI dibersihkan saat restore:
    biometrik (`wrapBio` dihapus native) + kunci pemulihan (`clearRecoveryPrefs`
    di importLocal:347 & restoreFromSync:315). `hasRecoveryKey()` benar-benar
    false pasca-restore → tak menyesatkan. BUKAN cacat.
- VERIFIKASI: tinjauan kode; gerbang tak berubah sejak CP-026 (tsc/uji hijau).
- Titik rollback: `strongbox-CP-027-2026-07-22.zip`. Sebelumnya: CP-026.
- Risiko rollback: nol — hanya entri register. Aman.
- Status: AMAN — dokumentasi keputusan, nol perubahan kode.

## CP-026 — 2026-07-22 — Passkey: sambung sisi JS jembatan (T-034 → kode lengkap)
- Wilayah tersentuh: kripto-vault (passkeyBridge.ts baru), antarmuka (main.tsx —
  boot `?passkey`). Register: auditor (temuan.md), riwayat-versi.
- Konteks: menindaklanjuti "perbaikan kelemahan" dari penilaian kompetitif —
  passkey adalah gap terbesar vs Bitwarden/Proton/NordPass/KeePassDX.
- Temuan proses (JUJUR): premis awal "PasskeyActivity hilang" SALAH — akibat
  perintah `find` cacat (short-circuit `-o`). Kenyataannya PasskeyActivity.kt
  (200 baris, jembatan WebView OPSI A) & UI kelola passkey SUDAH ada. Nyaris
  menimpa berkas nyata; `create_file` menolak, lalu diperiksa. Satu-satunya
  bagian yang benar-benar hilang: sisi JS `window.strongboxPasskey`.
- Perubahan: `passkeyBridge.ts` (terjemah requestJson↔responseJson via
  PasskeyRepository/webauthn.ts yang sudah teruji) + boot `?passkey` di main.tsx.
  Kontrak native↔JS kini nyambung.
- VERIFIKASI: tsc exit 0 · 114 lolos/1 skip (7 berkas) · i18n 325×6 parity utuh.
- BELUM TERVERIFIKASI (device-only): registrasi/login end-to-end di Android 14+;
  seam prompt biometrik ganda / penyerahan DEK native→JS (T-042).
- Titik rollback: `strongbox-CP-026-2026-07-22.zip`. Sebelumnya: CP-025.
- Risiko rollback: hanya membuang jembatan JS baru (passkey kembali ke keadaan
  "native memanggil bridge yang absen"). Nol dampak pada fitur lain. Aman.
- Status: AMAN (kode); passkey menunggu verifikasi perangkat.

## CP-025 — 2026-07-22 — Audit ulang + rapikan 2 komentar basi (T-040, T-041)
- Wilayah tersentuh: kripto-vault (VaultCryptoPlugin.kt — komentar), rilis-ci
  (build-apk.yml, build-apk-legacy.yml), auditor (temuan.md)
- Ringkasan: audit menyeluruh dijalankan ulang di sandbox atas basis CP-024.
  Gerbang otomatis hijau; kontrak JS↔native dicocokkan ulang (semua cocok,
  perbaikan T-024 tetap terpasang); rantai migrasi v2 ditelusuri ujung-ke-ujung
  dan terbukti LENGKAP (rekey nyata di SqlCipherPlugin.rekey). Nol temuan
  KRITIS/TINGGI. Dua temuan RENDAH kelas komentar-basi diperbaiki: T-040
  (`TODO(db)` menyesatkan di migrateFromV2) & T-041 (sisa referensi Google
  Sign-In/Drive di 2 workflow + register).
- Konfirmasi tambahan: blocker Play lama (targetSdk 36 via assertion di
  apply-native.mjs, AAB via release-aab.yml, signing rilis bukan debug) sudah
  terpenuhi di basis ini — tidak lagi jadi blocker.
- VERIFIKASI: tsc exit 0 · 114 lolos/1 skip (7 berkas) · i18n 325×6 parity ·
  YAML 3 workflow valid · nol sisa referensi Google · nol sisa `TODO(db)`.
- BELUM TERVERIFIKASI (jujur): build Gradle→AAB & uji migrasi v2 di perangkat
  (butuh Android SDK); kompatibilitas SQLCipher DB v2 lama saat `rekey`.
- Titik rollback: non-git — `strongbox-CP-025-2026-07-22.zip`. Sebelumnya: CP-024.
- Risiko rollback: hanya mengembalikan 2 komentar basi — nol dampak fungsional.
  Aman bila perlu.
- Status: AMAN

## CP-024 — 2026-07-20 — Audit 5 putaran atas kode baru: 5 bug (4 TINGGI)
- Wilayah tersentuh: backup-sinkron (mergeSync.ts), native-android
  (SqlCipherPlugin.kt, AndroidManifest.xml), rilis-ci (tests)
- Ringkasan: audit menyasar kode CP-022/CP-023 yang belum pernah diaudit.
  T-035 passkey hilang permanen saat merge; T-036 attach menerima path
  sembarang (eksfiltrasi berkunci vault); T-037 pesan galat bisa membocorkan
  DEK; T-038 grup zombie + merge batal total karena FK; T-039 komentar basi.
  Semua diperbaiki + 7 uji regresi baru.
- VERIFIKASI AKHIR: tsc exit 0 · 115/115 uji lolos (7 berkas) · vite build
  sukses (352 kB/105 kB gzip) · kontrak TS↔Kotlin 13/9/2/12 cocok · 13 file
  Kotlin seimbang · i18n 325×6 · UI bersih (nol import mati/kunci hilang) ·
  3 workflow urutan install→typecheck→test benar · XML valid · izin tetap 2.
- BELUM TERVERIFIKASI (tetap jujur): kompilasi Gradle/Kotlin penuh & jalur
  ATTACH nyata (butuh Android SDK); PasskeyActivity belum dibuat (T-034).
- Titik rollback: non-git — `strongbox-CP-024-2026-07-20.zip`. Sebelumnya: CP-023.
- Risiko rollback: mengembalikan 4 bug TINGGI termasuk kehilangan passkey
  permanen dan potensi kebocoran kunci. SANGAT tidak disarankan.
- Status: TIDAK DISARANKAN rollback
## CP-023 — 2026-07-20 — Tahap 3: fondasi passkey (WebAuthn) — SEBAGIAN
- Wilayah tersentuh: kripto-vault (webauthn.ts, passkeyRepository.ts baru),
  data-vault (db.ts migrasi v5), native-android (gradle, manifest,
  res/xml/provider.xml, StrongboxCredentialProviderService.kt)
- Ringkasan: inti WebAuthn ditulis & DIVERIFIKASI — CBOR (vektor RFC 8949),
  COSE dua arah, authenticatorData (§6.1), attestation none, ECDSA raw↔DER.
  Kunci privat disimpan di tabel passkeys dalam vault SQLCipher (migrasi v5),
  UNIQUE(rp_id,user_handle), sign_count naik tiap assertion. Deklarasi
  Credential Provider Android disiapkan (permission BIND_CREDENTIAL_PROVIDER_
  SERVICE = hanya sistem yang boleh mengikat).
- DIUJI: 39 uji webauthn — puncaknya assertion diverifikasi oleh kunci publik
  hasil decode COSE (bukti kripto benar ujung ke ujung). Suite total 108/108
  lolos; tsc exit 0; build sukses; 13 file Kotlin seimbang; XML valid.
- BELUM SELESAI (jujur, T-034): PasskeyActivity sebagai jembatan
  sistem→unlock→WebView→hasil. Tanpa itu passkey BELUM bisa dipakai dari
  aplikasi/browser lain. Juga belum ada UI daftar passkey di Setelan.
- Titik rollback: non-git — `strongbox-CP-023-2026-07-20.zip`. Sebelumnya: CP-022.
- Risiko rollback: migrasi v5 SEARAH (tabel passkeys). Vault yang sudah
  di-upgrade tetap dibaca versi lama tanpa crash, tapi passkey tersimpan akan
  TIDAK TERLIHAT dan bisa hilang bila vault kemudian ditimpa sinkron.
- Status: BERSYARAT — jangan rollback bila sudah ada passkey tersimpan.
## CP-022 — 2026-07-20 — Tahap 2: sinkron per-entri + nisan (T-033 ditutup)
- Wilayah tersentuh: backup-sinkron (mergeSync.ts baru, sync.ts), data-vault
  (db.ts migrasi v4, VaultRepository nisan), native-android (SqlCipherPlugin
  attach/detach + retensi kunci, LocalBackupPlugin stageRemoteDb/clearStagedDb),
  antarmuka (UnlockScreen, App.tsx, i18n 325×6)
- Ringkasan: konflik tak lagi memaksa membuang satu sisi. Vault remote di-ATTACH
  (kunci tetap di native), digabung per-entri dalam satu transaksi dgn nisan
  untuk penghapusan. Merge dijalankan setelah unlock (butuh kunci); penanda
  `sync.pendingMerge` menjaga agar kegagalan dicoba ulang, bukan hilang.
  Salinan vault remote SELALU dibersihkan di blok finally.
- DIUJI: 11 uji merge terhadap SQLite nyata (sql.js) — perubahan dua sisi
  selamat, LWW per-entri dua arah, anti-zombie, edit-setelah-hapus menang,
  idempoten, grup baru terbawa, remote kosong tak menghapus apa pun.
  Total suite 69/69 lolos; tsc exit 0; build sukses; kontrak TS↔Kotlin
  13/9/2/12 cocok; 12 file Kotlin seimbang.
- BELUM TERVERIFIKASI (jujur): jalur ATTACH nyata di perangkat (butuh SQLCipher
  Android). Logika SQL-nya identik dgn yang diuji, tapi bukti akhir = uji di HP.
- Titik rollback: non-git — `strongbox-CP-022-2026-07-20.zip`. Sebelumnya: CP-021.
- Risiko rollback: migrasi v4 SEARAH — vault yang sudah di-upgrade punya tabel
  nisan; versi lama akan MENGABAIKANNYA (tidak crash, tapi penghapusan berhenti
  menyebar). Data entri sendiri aman.
- Status: BERSYARAT (kode aman di-rollback; data tetap utuh, tapi nisan jadi mati)
## CP-021 — 2026-07-20 — Test suite otomatis (T-009 DITUTUP) + 2 bug temuan uji
- Wilayah tersentuh: rilis-ci (vitest.config.ts, tests/, package.json, 3
  workflow), data-vault (importCsv.ts, importXml.ts)
- Ringkasan: prioritas #1 dari penilaian kompetitif dieksekusi. 58 uji vitest
  dalam 5 berkas: totp (vektor RFC 6238), importCsv, importXml (+ regresi
  berkas Pocket nyata 90/10), importSpass (berkas sintetis berskema kripto
  identik), generator/strength. `npm test` jadi langkah wajib CI setelah
  typecheck. Suite menemukan 2 bug nyata di percobaan pertama: T-031 (entri
  hampa dari baris CSV berisi label saja) dan T-032 (parser XML melempar
  exception pada berkas rusak). Keduanya diperbaiki + diberi uji regresi.
  Verifikasi: tsc exit 0, 58/58 uji lolos, vite build sukses, dist bersih
  dari kode uji.
- Titik rollback: non-git — `strongbox-CP-021-2026-07-20.zip`. Sebelumnya: CP-020.
- Risiko rollback: kehilangan seluruh jaring pengaman regresi + kembalinya
  T-031/T-032. SANGAT tidak disarankan.
- Verifikasi pasca-rollback: `npm test` tidak akan ada.
- Status: TIDAK DISARANKAN rollback
## CP-020 — 2026-07-20 — Fix T-030: titik masuk impor .spass + label menu
- Wilayah tersentuh: antarmuka (Settings.tsx accept, i18n 323×6)
- Ringkasan: laporan pengguna "opsi impor Samsung Pass belum ada" — benar:
  `.spass` tak terdaftar di `accept` file picker sehingga berkas ter-grey-out;
  kode dekripsi CP-018/CP-019 tak pernah bisa dijangkau. Ditambahkan `.spass`
  + `application/octet-stream`. Label menu diubah "Impor dari CSV" → "Impor
  dari file" dengan subteks menyebut Samsung Pass/CSV/XML (6 bahasa).
  Bonus kebersihan: 88 escape \\uXXXX peninggalan json.dumps dinormalkan ke
  karakter asli agar terjemahan mudah disunting manual. Rantai lengkap
  diverifikasi: tombol → accept → deteksi → importSpassText → parser.
  tsc exit 0, build sukses, paritas 323×6.
- Titik rollback: non-git — `strongbox-CP-020-2026-07-20.zip`. Sebelumnya: CP-019.
- Risiko rollback: impor Samsung Pass kembali tak terjangkau.
- Verifikasi pasca-rollback: cek `accept=` di Settings.tsx memuat `.spass`.
- Status: AMAN UNTUK ROLLBACK (tapi tak disarankan — mematikan fitur)
## CP-019 — 2026-07-20 — Parser .spass disesuaikan skema Samsung Pass nyata
- Wilayah tersentuh: data-vault (importSpass.ts), antarmuka (Settings.tsx)
- Ringkasan: foto layar "Tambahkan info masuk" dari pengguna mengungkap skema
  Samsung Pass: SATU field gabungan (nama aplikasi ATAU alamat web), ID
  Pengguna, Kata sandi, Catatan. Dua penyesuaian: (1) nilai `android://<paket>`
  kini dipetakan ke kolom `package_name` yang memang sudah ada di skema DB —
  autofill jadi bekerja untuk entri APLIKASI, bukan hanya situs; judul
  otomatis dari nama paket (com.whatsapp → Whatsapp). (2) kolom `id`
  dikeluarkan dari daftar utama kandidat ID pengguna (jadi cadangan terakhir)
  karena pada tabel ekspor `id` hampir selalu primary key baris — risiko
  salah-petakan nyata. Diuji dgn .spass sintetis berisi jebakan kolom `id`
  + entri android://: 3 entri terpetakan benar (domain vs paket terpisah),
  tabel kartu dilewati. tsc exit 0, build sukses.
- Titik rollback: non-git — `strongbox-CP-019-2026-07-20.zip`. Sebelumnya: CP-018.
- Risiko rollback: entri aplikasi Samsung kehilangan packageName (autofill
  in-app tak cocok) + risiko kolom id salah jadi username.
- Verifikasi pasca-rollback: npm run typecheck.
- Status: AMAN UNTUK ROLLBACK
## CP-018 — 2026-07-19 — Impor Samsung Pass (.spass): dekripsi penuh di perangkat
- Wilayah tersentuh: data-vault (importSpass.ts baru), antarmuka (Settings.tsx,
  i18n 323×6), auditor-akhir (T-029 koreksi analisis)
- Ringkasan: koreksi kesimpulan salah sesi sebelumnya (T-029). Format .spass
  terkonfirmasi Base64(salt20+IV16+AES-256-CBC), PBKDF2-HMAC-SHA256 70k dari
  password ekspor pengguna — bukan Knox. Implementasi WebCrypto lokal penuh.
  DIUJI NYATA dengan .spass sintetis berskema identik: 2 entri kredensial
  terbaca benar (title/domain/username/password/notes), tabel kartu dilewati,
  password salah ditolak kode `bad_password`, file cacat ditolak `bad_file`.
  Berkas ASLI pengguna divalidasi strukturnya (menghasilkan bad_password, bukan
  bad_file = salt/IV/blok VALID) tanpa pernah didekripsi — password pengguna
  tidak pernah diminta ke sini.
- BELUM TERVERIFIKASI (jujur): tata letak DALAM payload .spass asli. Parser
  toleran dan dibuat dari dokumentasi komunitas + uji sintetis; bila versi
  Samsung Pass pengguna berbeda, akan muncul pesan `spass.unknownLayout`
  (bukan crash, bukan "password salah") sebagai sinyal untuk iterasi.
- Titik rollback: non-git — `strongbox-CP-018-2026-07-19.zip`. Sebelumnya: CP-017.
- Risiko rollback: hilangnya impor .spass; pesan menyesatkan versi lama kembali.
- Verifikasi pasca-rollback: npm run typecheck.
- Status: AMAN UNTUK ROLLBACK
## CP-017 — 2026-07-19 — Migrasi Samsung Pass (deteksi .spass) + ekspor CSV
- Wilayah tersentuh: data-vault (importCsv.ts, exportCsv.ts baru), antarmuka
  (Settings.tsx, i18n 318×6)
- Ringkasan: analisis berkas .spass pengguna membuktikan berkas TERENKRIPSI
  (base64 → entropi 7.998 bit/byte, tanpa signature PK/gzip/SQLite) — kunci
  ada di Samsung Account+Knox, bukan di berkas; dekripsi di luar Samsung
  mustahil secara arsitektur. Solusi: deteksi + arahan ke ekspor CSV Samsung
  Pass; alias kolom CSV diperluas; ekspor CSV dua arah ditambahkan. Diuji
  nyata: deteksi .spass true, CSV normal tidak salah-deteksi (false),
  parse 301 entri, alias ala Samsung terpetakan benar. T-028 (union type)
  ditemukan & diperbaiki lewat tsc — vite build sempat lolos membawanya.
  tsc exit 0, build sukses.
- Titik rollback: non-git — `strongbox-CP-017-2026-07-19.zip`. Sebelumnya: CP-016.
- Risiko rollback: hilangnya ekspor CSV + arahan .spass. Tanpa dampak data.
- Verifikasi pasca-rollback: /verifikasi + npm run typecheck.
- Status: AMAN UNTUK ROLLBACK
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
