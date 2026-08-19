# Changelog

Format mengikuti [Keep a Changelog](https://keepachangelog.com/id/1.1.0/),
versi mengikuti [Semantic Versioning](https://semver.org/lang/id/).

## [Unreleased]

### Changed
- **Impor CSV kini mencantumkan Apple/iCloud Keychain (T-049)**: ekspor
  "Passwords" Apple (iOS/macOS) sudah kompatibel lewat jalur impor generik yang
  ada — termasuk kode TOTP (OTPAuth) dan pembedaan beberapa akun pada situs sama
  lewat username. Ditambahkan uji regresi permanen dan disebut di daftar sumber
  impor. Catatan: hanya lewat file CSV; file backup iCloud/Finder tidak dibaca.
- **Daftar kredensial menampilkan username, bukan domain (T-048)**: di bawah
  nama kredensial kini tampil username akun (fallback ke domain bila entri tak
  punya username). Tujuannya agar beberapa akun pada situs yang sama — misalnya
  beberapa akun Instagram — bisa dibedakan sekilas saat memilih mana yang dipakai.
  Username diambil dalam satu query (tanpa memperlambat vault besar) dan dikenali
  dari sifat field, sehingga tetap benar di vault berbahasa apa pun.

### Added
- **Diagnostik autofill in-app (T-051, T-052)**: layar baru (Setelan → Diagnostik
  autofill) untuk melacak masalah 'saran tak muncul'. Bisa mengaktifkan
  perekaman, melihat catatan, lalu menyalinnya untuk dikirim. Catatan hanya
  berisi metadata (bukan sandi, username, atau isi field), jadi aman disalin dan
  dibagikan. Termasuk tombol satu-ketuk untuk menjadikan Strongbox layanan
  isi-otomatis.
- **Passkey — sisi JS jembatan Credential Manager (T-034)**: ditambahkan
  `src/services/passkeyBridge.ts` (`window.strongboxPasskey.create/get`) dan boot
  headless `?passkey` di `main.tsx`. Ini melengkapi rantai passkey yang sudah ada
  (kripto `webauthn.ts` teruji, penyimpanan `passkeyRepository.ts`, native
  `PasskeyActivity.kt`, UI `PasskeysScreen`): jembatan menerjemahkan requestJson
  ↔ responseJson WebAuthn memakai kripto/penyimpanan yang sudah teruji. Kontrak
  native↔JS kini tersambung. Verifikasi end-to-end di Android 14+ dan keputusan
  penyerahan DEK native→JS (prompt biometrik ganda, T-042) masih menunggu uji
  perangkat.

### Fixed
- **Crash saat restore data (T-056)**: memulihkan cadangan bisa membuat aplikasi
  tertutup mendadak karena berkas basis data ditimpa sementara koneksinya masih
  terbuka. Kini basis data ditutup lebih dulu sebelum ditimpa, dan aplikasi
  selalu kembali ke keadaan terkunci setelah restore (buka kunci untuk memuat
  data yang dipulihkan). Verifikasi akhir memerlukan pengujian di perangkat.
- **Autofill: logika deteksi field kini teruji (T-054)**: logika penentu kolom
  username/password dipisahkan menjadi unit mandiri sehingga bisa diuji otomatis,
  dan pengujian unit ditambahkan ke pipeline CI. Ini mengunci perbaikan deteksi
  agar tidak diam-diam rusak lagi. Tanpa perubahan perilaku.
- **Autofill: deteksi field jauh lebih andal (T-053)**: banyak aplikasi (mis.
  Instagram) tidak memasang petunjuk autofill resmi, sehingga Strongbox tidak
  mengenali kolom username/password dan tak menawarkan apa pun. Deteksi kini
  membaca tipe input dan atribut form (inputType/htmlInfo) yang hampir selalu
  tersedia, bukan hanya petunjuk resmi. Ditemukan lewat log diagnostik nyata.
- **Autofill: tawaran simpan untuk form username-saja & login dua-langkah (T-050)**:
  layanan autofill sebelumnya hanya meminta OS menyimpan bila field username DAN
  password terdeteksi bersamaan, sehingga form yang meminta username lebih dulu
  (mis. Instagram) tidak pernah menawarkan menyimpan akun baru ke Strongbox.
  Tipe simpan kini mengikuti field yang benar-benar ada, plus penanganan login
  dua-layar. Deteksi field juga diperluas untuk aplikasi tanpa petunjuk autofill
  resmi. Catatan: autofill tetap harus diaktifkan sekali di Setelan sistem
  Android (Layanan isi otomatis → Strongbox Vault).
- **Build CI gagal: kelas induk Credential Provider salah (T-047)**:
  `StrongboxCredentialProviderService` mewarisi `CredentialProviderService` versi
  framework (`android.service.credentials`), padahal seluruh isinya ditulis untuk
  versi androidx — sehingga `compileDebugKotlin` menolak dengan "overrides
  nothing". Impor kelas induk diarahkan ke
  `androidx.credentials.provider.CredentialProviderService`; tidak ada perubahan
  logika, nama metode, atau manifest.
- **Daftar entri: render bertahap agar hemat memori (T-045)**: daftar sebelumnya
  merender seluruh entri sekaligus ke DOM. Pada vault besar (ribuan entri) itu
  membengkakkan memori WebView dan membuat scroll tersendat. Kini hanya 150 entri
  pertama yang dirender, sisanya menyusul otomatis saat digulir. Hasil pencarian
  dan filter tidak berubah — hanya jumlah baris yang dirender sekaligus.
- **Passkey: prompt biometrik ganda dihapus (T-042)**: `PasskeyActivity`
  sebelumnya meng-unlock vault secara native lalu menutup handle-nya tanpa
  dipakai, sehingga pengguna diminta verifikasi dua kali (native + WebView).
  Unlock native dicabut dari jalur `create` dan `get` — verifikasi pengguna kini
  terjadi sekali saja di dalam WebView, di titik yang memang menghasilkan kunci
  untuk menandatangani. Keamanan tidak berkurang (tidak ada rahasia yang bisa
  diakses sebelum verifikasi) dan penyerahan DEK native→JS tidak digunakan.
  Alur passkey ujung-ke-ujung masih menunggu verifikasi di perangkat Android 14+.
- **Komentar `TODO(db)` menyesatkan di migrasi v2 (T-040, RENDAH)**: komentar di
  `VaultCryptoPlugin.migrateFromV2` menyiratkan rekey DB lama belum dikerjakan,
  padahal implementasinya lengkap di `SqlCipherPlugin.rekey`. Diubah jadi
  rujukan-silang akurat — tanpa perubahan perilaku.
- **Sisa referensi Google Sign-In/Drive di CI (T-041, RENDAH)**: langkah restore
  debug-keystore di `build-apk.yml`/`build-apk-legacy.yml` (dan satu baris di
  register temuan) masih menyebut "login Google"/"kode 10" — basi sejak v1.1.0
  mengganti Drive dengan SAF. Teks dirapikan dan langkah keystore ditandai
  murni opsional; nol perubahan perilaku build.
- **Passkey hilang saat merge (T-035, TINGGI)**: merge tak menangani tabel
  `passkeys`; karena merge selalu diikuti push, passkey dari perangkat lain
  terbuang permanen. Kini ikut digabung lewat `credential_id`, dengan
  `sign_count` diambil nilai tertinggi kedua sisi.
- **`attach()` menerima path sembarang (T-036, TINGGI)**: dibatasi keras ke
  berkas staging milik sendiri via `canonicalPath` — menutup jalur eksfiltrasi
  yang memakai kunci vault, sekaligus path traversal.
- **Kunci vault bisa bocor lewat pesan galat (T-037, TINGGI)**: pesan exception
  SQLite mentah tak lagi diteruskan ke JS; pernyataan ATTACH yang gagal memuat
  kunci di dalamnya.
- **Grup zombie & merge batal total (T-038, TINGGI)**: merge grup kini
  menghormati nisan, dan entri yang grupnya telah dihapus dialihkan ke grup
  cadangan alih-alih melanggar FOREIGN KEY dan me-rollback seluruh merge.
- **Impor CSV tak lagi membuat entri hampa (T-031)**: baris yang hanya berisi
  label kini dilewati; baris ber-URL/catatan/TOTP tetap disimpan.
- **Impor XML gagal anggun pada berkas rusak (T-032)**: `DOMParser` bisa
  MELEMPAR exception (bukan hanya menghasilkan `<parsererror>`), sehingga
  berkas rusak sempat menggagalkan seluruh alur impor.
- **Impor Samsung Pass tak bisa dipilih (T-030)**: `.spass` belum terdaftar di
  `accept` pemilih berkas, sehingga berkasnya ter-grey-out dan seluruh fitur
  dekripsi tak terjangkau. Ditambahkan bersama `application/octet-stream`
  (Android kerap tak mengenali MIME `.spass`); menu impor kini bernama
  "Impor dari file" dengan subteks yang menyebut Samsung Pass di 6 bahasa.
- **Impor CSV/ekspor/pilih folder tak lagi mengunci vault (T-027)**: membuka
  picker berkas sistem membuat app "inactive" sesaat dan kunci-saat-background
  menendang pengguna keluar di tengah alur impor (dilaporkan saat impor backup
  Pocket). Kini ada penjaga `expectSystemPicker()` di 6 titik: background yang
  disengaja diampuni sekali, bersih otomatis saat kembali, timeout 2 menit
  menjaga keamanan bila pengguna benar-benar meninggalkan perangkat.
- **CI gagal `Cannot find module 'react'` (T-026)**: langkah typecheck (T-025)
  tersisip sebelum `npm install` — dipindah ke setelah "Install dependencies"
  di ketiga workflow. Label "Setup Java 17" yang basi ikut dikoreksi.
- **Kompilasi nyata (`tsc --noEmit` + vite build) dijalankan pertama kali — 3
  error sungguhan ditemukan & diperbaiki**: (T-022, KRITIS) import `SyncState`
  hilang di `VaultRepository.ts` → ReferenceError pada setiap mutasi vault;
  (T-024, TINGGI) verifikasi password lama di layar ganti-password memanggil
  `VaultCrypto` mentah dengan properti keliru & 3 argumen hilang → ganti
  password selalu gagal; (T-023, RENDAH) generik `PRAGMA user_version` salah
  tipe. Akar sistemiknya (T-025): CI hanya menjalankan vite/esbuild yang
  MENGUPAS tipe tanpa memeriksanya — langkah `npm run typecheck` kini wajib
  di ketiga workflow sebelum build.
- **Pemilih bahasa bisa tertutup diam-diam (T-021)**: emisi `onUnlockChange(false)`
  saat layar pilih bahasa pertama-buka tampil akan menimpanya dengan UnlockScreen
  sebelum pengguna memilih; kini dijaga lewat functional state update.
- **Build CI gagal — `invalid source release: 21` (T-020)**: template Capacitor 8
  memakai `sourceCompatibility 21`, tetapi ketiga workflow CI masih memasang
  JDK 17. JDK dinaikkan ke 21 di `build-apk.yml`, `build-apk-legacy.yml`,
  `release-aab.yml`; `jvmTarget` Kotlin di `strongbox.gradle` ikut disamakan
  17→21 (bila beda, Gradle menolak: "jvm target compatibility should be set
  to the same Java version").
- **Build CI gagal — `MissingPropertyException: unknown property 'org'` (T-019)**:
  `strongbox.gradle` merujuk kelas `org.jetbrains.kotlin...KotlinCompile` secara
  literal, padahal script yang di-`apply from:` tidak ikut classpath buildscript
  induk → Groovy mengira `org` adalah property project. Diperbaiki tanpa rujukan
  statis apa pun: task dicocokkan lewat nama kelas (string), enum `JvmTarget`
  dimuat lewat classloader milik task saat runtime.
- **Sinkron — urutan entri ZIP (T-013)**: `meta.json` kini ditulis SEBELUM `app.db`.
  Sebelumnya `remoteMeta()` (dipanggil tiap unlock) harus menstream seluruh vault
  hanya untuk membaca metadata — pada folder cloud itu berarti unduh penuh tiap
  buka app. `writeBackupZip` kini mengembalikan `{sha256,ts}` sehingga `push()`
  tak perlu membaca ulang berkas yang baru saja ditulisnya.
- **Sinkron — konflik hantu (T-016)**: `BackupWorker` push berkas sinkron tanpa
  memperbarui `sync.lastTs`/`sync.lastSha`, sehingga unlock berikutnya melihat
  berkas hasil push perangkat SENDIRI sebagai "versi lebih baru dari perangkat
  lain" → dialog konflik palsu. Bug ini sudah ada sejak versi Drive.
- **Sinkron — ZIP korup saat vault menyusut (T-018)**: mode tulis `"wt"` tidak
  didukung semua DocumentsProvider cloud; kini ada fallback hapus-lalu-buat-ulang.
- **Sinkron — status backup palsu (T-015)**: worker menandai `ok` walau tak ada
  berkas ditulis (folder belum dipilih). Kini `fail` + retry.
- **Folder dilepas → sinkron ikut mati (T-014)**: sebelumnya `sync.auto` tetap `'1'`
  sementara toggle-nya hilang dari UI, sehingga tak bisa dimatikan; memilih folder
  baru akan menulis vault ke sana tanpa diminta.
- **Izin yatim dihapus (T-017)**: `ACCESS_NETWORK_STATE` dicabut — satu-satunya
  konsumennya (`NetworkType.CONNECTED`) hilang bersama Drive. `INTERNET` tetap
  (assetlinks.json + HIBP).

### Removed
- **Google Sign-In / OAuth / Drive API dihapus seluruhnya.** Berkas
  `DriveBackupPlugin.kt`, `DriveSync.kt`, dan `src/services/driveBackup.ts`
  dihapus; dependensi `play-services-auth:21.2.0` dicabut dari Gradle. Konsekuensi:
  tidak ada lagi Cloud Console, OAuth client, SHA-1 registration, atau consent
  screen "In production" — **seluruh bagian E checklist rilis (blocker OAuth) lenyap.**
  Ini juga menghapus akar penyebab kegagalan login yang tercatat di `.claude/temuan.md`.

### Changed
- **Sinkron antar-perangkat kini lewat folder SAF, bukan akun Google.** Pengguna
  memilih **satu folder** lewat dialog sistem; app menulis satu berkas terenkripsi
  `strongbox-sync.strongbox` (ZIP: `app.db` SQLCipher + `meta.json` berisi sha256 &
  blob pembungkus DEK). Bila folder itu berada di dalam app cloud yang sudah
  terpasang (Drive/Dropbox/OneDrive/Nextcloud/Syncthing), app cloud itulah yang
  mengantar berkas ke perangkat lain — Strongbox tidak pernah menyentuh jaringan
  untuk ini. Model LWW + penjaga konflik + verifikasi integritas sha256 dipertahankan
  persis seperti sebelumnya; hanya lapisan transport yang diganti.
- `LocalBackupPlugin` kini juga memegang penjadwalan WorkManager (`setAutoBackup`,
  `getBackupState`) dan sinkron (`remoteMeta`, `syncPush`, `syncPull`) — dipindah
  dari `DriveBackupPlugin` yang dihapus. Jalur verifikasi integritas + pemulihan
  kunci disatukan di `applyBackupZip()` (dipakai bersama impor manual & syncPull),
  menghilangkan duplikasi.
- `BackupWorker` tak lagi butuh akun: backup rotasi + push sinkron, keduanya operasi
  file SAF murni. Syarat `NetworkType.CONNECTED` dicabut (tak relevan lagi).
- Keamanan **tidak menurun**: yang keluar dari perangkat tetap hanya `app.db`
  terenkripsi + blob pembungkus DEK (tak berguna tanpa master password). Yang
  berkurang justru permukaan serangan — **tidak ada token OAuth untuk dicuri.**

### Added
- **Passkey (WebAuthn) — fondasi kripto + penyimpanan.** Menutup gap kompetitif
  terbesar. Inti WebAuthn ditulis sendiri di `src/services/webauthn.ts`:
  encoder **CBOR** deterministik (diuji terhadap vektor RFC 8949), **COSE_Key**
  EC2/ES256 dua arah, `authenticatorData` sesuai tata letak W3C §6.1,
  attestation `none`, dan konversi tanda tangan ECDSA raw↔DER — konversi
  terakhir ini wajib, tanpanya setiap verifikasi relying party gagal.
  Kunci P-256 dibuat lewat WebCrypto dan **kunci privatnya disimpan di tabel
  `passkeys` (migrasi v5) di dalam vault SQLCipher**, jadi terlindungi DEK yang
  sama dengan sandi; ia tak pernah dikembalikan ke UI — hanya `signWith()` yang
  menyentuhnya. `UNIQUE(rp_id, user_handle)` menegakkan aturan WebAuthn: daftar
  ulang menimpa, bukan menumpuk. `sign_count` naik tiap assertion agar RP bisa
  mendeteksi authenticator kloningan. **39 uji** termasuk verifikasi tanda
  tangan sungguhan memakai kunci publik hasil decode COSE.
- **Deklarasi Credential Provider Android**: dependensi `androidx.credentials`,
  service ber-permission `BIND_CREDENTIAL_PROVIDER_SERVICE` (hanya sistem yang
  boleh mengikat), dan `res/xml/provider.xml` yang mendeklarasikan kapabilitas
  passkey saja — pengisian sandi tetap lewat Autofill Service terpisah.
- **Sinkron PER-ENTRI — konflik tidak lagi membuang perubahan.** Sebelumnya
  sinkron bekerja di level BERKAS: saat dua perangkat sama-sama berubah,
  pengguna dipaksa memilih satu sisi dan perubahan sisi lain hilang. Kini vault
  remote di-`ATTACH` sebagai skema kedua (kunci sama, ditangani native — DEK
  tak menyeberang ke JS) lalu digabung baris demi baris dalam satu transaksi:
  entri yang ada di dua sisi diselesaikan LWW **per-entri**, entri yang hanya
  ada di satu sisi disalin, dan **nisan (tombstone)** — tabel baru `deleted_entries`
  / `deleted_groups` di migrasi v4 — membuat penghapusan ikut menyebar tanpa
  membangkitkan entri zombie. Nisan hanya menyimpan ID + waktu hapus, tidak
  membocorkan apa pun tentang isi entri. Merge berjalan otomatis setelah unlock
  (butuh kunci aktif); layar kunci kini hanya memberi tahu, tanpa pilihan
  destruktif. Field diganti utuh per-entri — sengaja, agar tidak lahir
  kredensial campuran yang tak pernah ada di perangkat mana pun.
  Diuji dengan **SQLite sungguhan** (sql.js): 11 uji mencakup LWW dua arah,
  anti-zombie, edit-setelah-hapus, idempotensi, dan grup yatim.
- **Test suite otomatis (menutup T-009).** 58 uji vitest di `tests/`: vektor
  resmi **RFC 6238** untuk TOTP (5 vektor + invarian periode), parser CSV
  (dialek Chrome/Bitwarden/LastPass, alias gaya Samsung, kutip RFC-4180, CRLF),
  parser XML Pocket termasuk **uji regresi terhadap berkas backup nyata**
  (90 entri/10 grup), dekripsi `.spass` end-to-end (berkas sintetis dibangun
  dengan skema kripto identik: PBKDF2-SHA256 70k + AES-256-CBC), dan invarian
  generator (pool, lantai panjang, keunikan CSPRNG, distribusi anti-bias
  modulo). `npm test` kini langkah WAJIB di ketiga workflow CI, setelah
  typecheck dan sebelum build. Suite langsung membuktikan nilainya dengan
  menemukan dua bug pada percobaan pertama (T-031, T-032).
- **Impor Samsung Pass (.spass) — dekripsi penuh di perangkat.** Format
  (rekayasa balik komunitas, dikonfirmasi terhadap berkas nyata):
  `Base64(salt[20] ‖ IV[16] ‖ AES-256-CBC)` dengan kunci PBKDF2-HMAC-SHA256
  70.000 iterasi dari **password ekspor** yang pengguna tetapkan di Samsung
  Pass. Diimplementasikan lewat WebCrypto: password ekspor tak pernah keluar
  dari perangkat, payload hasil dekripsi tak pernah ditulis ke disk. Parser
  payload sengaja toleran (multi-tabel, kolom di-base64, tabel kartu/alamat
  dilewati). Entri **aplikasi** ikut didukung: Samsung Pass memakai satu field
  gabungan "nama aplikasi atau alamat web", sehingga nilai `android://<paket>`
  dipetakan ke `packageName` (autofill bekerja di dalam app, bukan cuma
  browser) dengan judul otomatis dari nama paket. Kolom `id` sengaja TIDAK
  diperlakukan sebagai ID pengguna kecuali tak ada kandidat lain — pada tabel
  ekspor, `id` hampir selalu primary key baris. Pesan galat dibedakan: password salah vs tata letak belum
  dikenali — supaya pengguna tak salah menyalahkan passwordnya.
- **Jalur migrasi Samsung Pass + ekspor CSV dua arah.** Berkas `.spass`
  TERENKRIPSI (kunci diturunkan dari Samsung Account + Knox pada perangkat
  asal, tidak ada di dalam berkas — diverifikasi: entropi ~8.0 bit/byte, nihil
  tanda tangan format), jadi mustahil dibaca app mana pun di luar ekosistem
  Samsung. Alih-alih gagal senyap sebagai "CSV rusak", app kini mendeteksinya
  (`looksLikeEncryptedSpass`) lalu meminta password ekspor. Alias kolom importer CSV diperluas jauh (site name/login url/
  user id/password value/memo dll.) agar tahan terhadap variasi penamaan
  header antar aplikasi. Ditambah **Ekspor ke CSV** (`exportCsv.ts`, format
  gaya Chrome yang paling luas diterima) supaya pengguna bisa keluar dari app
  ini juga — field kustom yang tak terpetakan ikut ke kolom catatan agar tidak
  hilang senyap. Peringatan tegas + pengingat hapus berkas karena CSV berisi
  sandi polos. 5 kunci i18n baru × 6 bahasa (total 318 × 6).
- **Paket rilis lengkap**: catatan rilis GitHub (`docs/RELEASE_NOTES_v1.1.0.md`),
  catatan rilis Play Console 6 bahasa ≤500 karakter (`store/release-notes-play.md`,
  tervalidasi skrip), dan 6 screenshot 1080×1920 (`store/screenshots/`) —
  mockup presisi-desain dari palet Brass Refined nyata, ikon vektor murni
  (bebas tofu), dengan README yang jujur menyarankan penggantian dengan
  tangkapan perangkat asli sebelum submit (kebijakan Play).
- **Setup satu-ketukan untuk orang awam.** Plugin native baru (`SetupPlugin.kt`)
  memakai dialog sistem resmi `ACTION_REQUEST_SET_AUTOFILL_SERVICE`: menjadikan
  Strongbox layanan isi-otomatis kini cukup SATU ketukan + konfirmasi, tanpa
  menjelajah Setelan Android yang jalurnya beda-beda antar merek. Kartu nudge
  backup di Dashboard diperluas jadi **Panduan cepat 2 langkah** (isi-otomatis
  → folder cadangan) dengan status ✓ per langkah; baris permanen juga
  ditambahkan di Pengaturan → Keamanan masuk. Status dibaca ulang dari
  `AutofillManager` (bukan resultCode yang tak andal di sebagian OEM).
  6 kunci i18n baru × 6 bahasa (total 312 × 6, paritas terverifikasi).
- **6 bahasa + pemilih bahasa saat pertama buka.** Berdasarkan riset pasar
  password manager (AS 36% dewasa; Eropa ~27% pangsa dgn Jerman/Prancis/
  Spanyol terbesar didorong GDPR; Brasil pasar Android raksasa), ditambahkan
  Deutsch, Français, Español, Português di samping Indonesia & English —
  305 kunci × 6 bahasa, paritas & placeholder terverifikasi otomatis. Saat
  app pertama dibuka, layar pemilih bahasa tampil sebelum setup vault
  (deteksi bahasa perangkat sebagai praseleksi); bisa diubah kapan saja di
  Pengaturan. Daftar bahasa kini terpusat di `LANGS` (strings.ts).
- **Listing Play Store 6 bahasa** (`store/listing.md`): judul (≤30), deskripsi
  singkat (≤80), dan deskripsi lengkap (≤4000) untuk id/en/de/fr/es/pt —
  seluruh batas karakter divalidasi skrip, patuh kebijakan metadata Play
  (tanpa klaim peringkat, tanpa umpan merek pesaing).
- **Impor XML gaya Pocket/eWallet/Handy Safe** (`src/services/importXml.ts`):
  format lama aplikasi ini sendiri sebelum rebrand (`<groups><group><entry>
  <field hidden.../>`). Grup & field kustom asli dipertahankan (bukan
  diratakan ke username/password saja seperti CSV) — cocok untuk pengguna
  yang migrasi dari backup v2.0 lama. Deteksi format otomatis di picker impor
  (`looksLikePocketXml`), tanpa bergantung pada ekstensi file (`.xml`/`.xhtml`
  keduanya diterima, sniff dari isi). Diuji terhadap file backup nyata
  90 entri/10 grup — 0 dilewati.
- Subagen baru **`riwayat-versi`**: penjaga register `.claude/riwayat-versi.md`,
  mencatat checkpoint setelah `auditor-akhir` LULUS dan memandu rollback bila
  terjadi error pasca-perubahan. Wajib dipanggil di akhir alur `/tim`. Lihat
  `CP-001` di `.claude/riwayat-versi.md`.
- **Jaring pengaman build** (tindak lanjut T-007): workflow manual
  `build-apk-legacy.yml` membangun APK dengan Capacitor 6 + Kotlin 1.9 + SDK 34
  (konfigurasi yang terbukti compile) memakai **kode aplikasi terkini** — agar uji
  perangkat tidak terblokir saat jalur utama merah. ⛔ Bukan untuk rilis Play.
- **`apply-native.mjs` memilih versi Kotlin secara otomatis** dari Capacitor yang
  benar-benar terpasang (6→1.9.24, 7→2.0.21, 8→2.2.20), menghapus seluruh kelas bug
  "pin versi meleset"; major tak dikenal → gagal dengan pesan eksplisit. Blok Kotlin
  di `strongbox.gradle` kini lintas-versi (`compilerOptions` via tasks, jalan di
  KGP 1.9 maupun 2.2).

### Fixed
- **Build CI gagal pasca-upgrade Capacitor 8** (BUILD FAILED di langkah Gradle):
  dua akar — pin Kotlin 1.9.24 di `apply-native.mjs` (KGP 1.9 tak bisa membaca
  metadata biner Kotlin 2.x milik capacitor-android/androidx; wajib **2.2.20**
  sesuai panduan resmi Cap 8) dan blok `kotlinOptions{}` di `strongbox.gradle`
  yang di Kotlin 2.2 sudah dihapus (melempar error) → diganti
  `kotlin { compilerOptions { jvmTarget } }`. Bonus pengerasan: fallback prepend
  buildscript bila format template berubah, assertion keras anti-gagal-senyap,
  dan `density` di configChanges (wajib Cap 8).
- **Build CI run #2 (getMissingProperty strongbox.gradle)**: sisipan plugin Kotlin
  kini mendukung dua format template (`apply plugin:` legacy DAN `plugins{}` DSL),
  konfigurasi jvmTarget pindah ke `tasks.withType(KotlinCompile)` (resolusi
  ekstensi tak andal di script apply-from), dan kedua format diuji simulasi
  lokal sebelum push. Assertion kini mencetak kepala kedua build.gradle saat
  gagal untuk diagnosis cepat.

### Changed
- **Target API 36 (Android 16)** — memenuhi syarat Play 31 Agt 2026: upgrade ke
  **Capacitor 8** (semua `@capacitor/*` ^8, SDK 36 natif), workflow CI menginstal
  platform android-36, **migrasi SQLCipher** dari android-database-sqlcipher
  (dihentikan, tanpa 16 KB page) ke **sqlcipher-android 4.7.2** (4 file Kotlin:
  paket import, `System.loadLibrary`, signature openOrCreateDatabase 5-arg),
  argon2kt 1.5.0→1.6.0 (16 KB), `enableOnBackInvokedCallback="false"` menjaga
  back-stack LIFO, dan safe-area unlock screen.

### Added
- **Tim subagen berwilayah**: 6 agen pemilik (`kripto-vault`, `data-vault`,
  `antarmuka`, `backup-sinkron`, `native-android`, `rilis-ci`) dengan batas berkas
  tegas (53 berkas terpetakan, nol tak-bertuan/rebutan), penjaga gerbang
  **`auditor-akhir`** (read-only, fokus retakan antar-wilayah, vonis LULUS/TERTAHAN),
  register temuan permanen `.claude/temuan.md` (T-001…T-007 di-backfill dari audit
  terdahulu), serta command `/tim` dan `/temuan`.
- Devkit Claude Code diperluas mengikuti pola everything-claude-code: lima
  **skills** (security-review, native-overlay, crypto-invariants,
  verification-loop, continuous-learning), sistem **instincts** (memori pola
  lintas sesi + confidence), command `/belajar`, hook **SessionStart** pemuat
  instinct, dan **plugin manifest** (`.claude-plugin/`) agar devkit bisa dipasang
  sekali.

### Fixed
- Skill `verification-loop`: metode cek sintaks diganti dari `node --check`
  (memberi false-positive SyntaxError pada sebagian file .ts) ke `import()` nyata
  yang mengabaikan error module-not-found dependensi sandbox. Diabadikan sebagai
  instinct `verify-import-not-check`.
- **Sinkron**: race unlock-vs-pull — tombol unlock/biometrik kini diblokir selama
  pull/konflik menimpa `app.db` (mencegah SQLCipher membuka file yang sedang
  ditulis). Ditemukan lewat `/audit`, diabadikan sebagai instinct `sync-unlock-gate`.
- **Drift command↔skill**: `/verifikasi.md` masih memakai `node --check` lama
  (berpotensi gagal-palsu) padahal skill `verification-loop` sudah memakai
  `import()` nyata sejak instinct `verify-import-not-check` dibuat — kini
  disamakan. Ditemukan lewat audit menyeluruh sesi ini (`CP-001`).
- **Kepatuhan Play — assertion target SDK**: `apply-native.mjs` kini
  memverifikasi keras bahwa `android/variables.gradle` hasil generate benar-benar
  compileSdk/targetSdk ≥ 36 (bukan asumsi dari komentar basi peninggalan
  Capacitor 6/SDK 34). Komentar lama yang menyesatkan dihapus.
- **Kepatuhan Play — versionCode/versionName**: `release-aab.yml` kini
  memverifikasi hasil `sed` inject versi benar-benar berubah sebelum lanjut
  build; sebelumnya kegagalan pola bisa senyap dan menghasilkan AAB dengan
  `versionCode` duplikat (Play Console MENOLAK upload duplikat).
- **Autofill (audit modul lama, 3 bug nyata)**: (1) dialog simpan kredensial tak
  pernah muncul di Android 10+ karena `startActivity` dari service diblokir
  background-activity-launch — kini memakai jalur resmi
  `callback.onSuccess(IntentSender)`; (2) simpan selalu membuat entri duplikat —
  kini MEMPERBARUI password entri yang sudah ada untuk sumber sama; (3) tulisan
  native tidak menandai `sync.lastWrite` sehingga kredensial hasil autofill tak
  pernah tersinkron ke perangkat lain — kini menandainya.
- **Migrasi DB**: tiap migrasi kini dibungkus transaksi (BEGIN IMMEDIATE/COMMIT/
  ROLLBACK) — app terbunuh di tengah migrasi multi-statement tak lagi membuat
  vault macet permanen ("duplicate column name").
- **UX**: membatalkan dialog biometrik / memilih "Gunakan master password" tak
  lagi menampilkan pesan error; dialog BiometricPrompt & teks autofill kini
  mengikuti bahasa perangkat (id/en), sebelumnya hard-coded Indonesia.

## [1.0.0] - 2026-07-10

Rilis perdana **Strongbox Vault** — rancang ulang total dari audit keamanan
aplikasi v2.0 lama.

### Added
- Vault terenkripsi: Argon2id → KEK → AES-GCM membungkus DEK acak; database
  SQLCipher; buka-cepat biometrik via Android Keystore; kunci pemulihan 160-bit;
  reset vault dengan konfirmasi ketik; FLAG_SECURE.
- Autofill Android terikat paket/domain (anti-phishing) dengan verifikasi
  Digital Asset Links.
- Kode 2FA (TOTP) bawaan — RFC 6238, lolos seluruh test vector resmi; cincin
  hitung mundur; dukung secret base32 & URI otpauth.
- Generator 3 mode (CSPRNG): acak, frasa 757-kata, PIN.
- Pemeriksaan keamanan: sandi lemah/dipakai-ulang/bocor (HIBP k-anonymity,
  hanya prefiks hash); skor kesehatan vault.
- Catatan terenkripsi, field kustom, grup, favorit, operasi massal
  (tekan-tahan → pindah grup/hapus), impor CSV (Chrome/Bitwarden/LastPass/generik).
- Backup: ekspor/impor `.strongbox` terenkripsi; **backup lokal otomatis** ke
  folder pilihan (SAF, rotasi 7); Google Drive opsional dengan jadwal
  WorkManager; **sinkron antar perangkat** LWW + penjaga konflik.
- UI "Brass Refined": bottom tab bar, favorit 2-kolom, quick actions, sheet
  pemilih, unlock biometric-first, peringatan pra auto-lock, dwibahasa id/en.
- Tombol Back perangkat: tumpukan handler LIFO menyeluruh (sheet → seleksi →
  sub-layar → tab → cari → minimize).
- Branding lengkap: ikon adaptif+monokrom, splash, logo SVG; paket publikasi
  Play Store (`store/`) + workflow AAB rilis bertanda tangan.
- Konfigurasi Claude Code proyek (`CLAUDE.md`, `.claude/`).

### Fixed
- Dua siklus audit 5-putaran: koneksi DB pasca-migrasi, `finally` terlepas,
  FK ON per koneksi, urutan restore/import, pembersihan recovery prefs, sidecar
  saat wipe, race timer, dan lainnya.
- Autofill tidak lagi bisa keliru mengisi secret TOTP sebagai password
  (kolom `kind` + deteksi `PRAGMA table_info` pra-migrasi).
- Login Google: kode status ApiException diekspos (10/12501/7) + pemulihan
  consent otomatis (`UserRecoverableAuthException` → dialog sistem → retry).

### Security
- Audit mengecualikan secret TOTP dari analisis sandi; clipboard rahasia
  auto-bersih; tanpa analitik/pelacak/iklan.

### Changed
- Rebrand penuh dari codebase lama ke **Strongbox Vault**
  (`com.strongbox.vault`) — nol jejak brand lama di kode maupun nama berkas.

[Unreleased]: https://github.com/thamaago/Strongbox/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/thamaago/Strongbox/releases/tag/v1.0.0
