# Strongbox — Blueprint Arsitektur (Rebuild Aman)

Strongbox — rancangan ulang total password manager versi 2.0 lama yang memperbaiki **setiap temuan** dari audit v2.0, dibangun di atas stack **React + Vite + Capacitor** dengan satu **plugin native keamanan**, dan dijamin **backward compatible** (Android lama + migrasi data dari vault v2.0 lama).

---

## 0. Prinsip desain

1. **Master password tidak pernah disimpan, dalam bentuk apa pun.** Ini akar masalah v2.0.
2. **Kunci enkripsi data (DEK) bersifat acak dan independen dari password.** Password hanya "membungkus" DEK. Ganti password = bungkus ulang DEK (murah), bukan re-enkripsi seluruh vault.
3. **DEK hanya hidup di memori native saat terbuka, di-zeroize saat terkunci.** Tidak pernah menyentuh JS/webview, tidak pernah ke disk dalam bentuk mentah.
4. **Biometrik membuka DEK lewat Android Keystore, bukan dengan membaca password tersimpan.**
5. **Least privilege & defense-in-depth**: nol akun/OAuth (sinkron lewat folder SAF pilihan pengguna), FLAG_SECURE, auto-lock, autofill terikat domain, zero logging rahasia.
6. **Degradasi anggun**: fitur keamanan keras menyesuaikan kemampuan perangkat (StrongBox → TEE → software), bukan gagal total.

---

## 1. Hierarki kunci (inti dari semuanya)

```
Master Password (MP)  ──┐  (tidak pernah disimpan)
                        │
              Argon2id  │  KDF (memory-hard); fallback PBKDF2-HMAC-SHA256
        salt (16B,acak) │
                        ▼
                   KEK (32B)  Key-Encryption-Key  ── hidup sesaat saja
                        │
            AES-256-GCM │ encrypt
                        ▼
   wrap_pw = GCM(KEK, DEK)   ── DISIMPAN (blob). Tag GCM = verifier password.
                        ▲
                        │
                   DEK (32B, acak)  Data-Encryption-Key  ── kunci asli vault
                        │
            ┌───────────┴─────────────┐
            │                         │
   SQLCipher key = hex(DEK)   wrap_bio = KeystoreKey.encrypt(DEK)
            │                         │  KeystoreKey: user-auth-required,
            ▼                         ▼  StrongBox jika ada, invalidated
     vault terenkripsi          DISIMPAN (blob) on biometric re-enroll
     (file app.db SQLCipher)
```

**Konsekuensi penting:**
- **Buka via password**: MP → KDF → KEK → unwrap `wrap_pw` → DEK. Jika MP salah, tag GCM gagal → tidak perlu menyimpan password atau hash terpisah.
- **Buka via biometrik**: `BiometricPrompt` mengotorisasi KeystoreKey → decrypt `wrap_bio` → DEK. **Password tidak pernah dibaca.**
- **Ganti password**: derive KEK_baru → tulis ulang `wrap_pw` saja. Vault tidak disentuh.
- **Reset biometrik / sidik jari baru didaftarkan**: `wrap_bio` otomatis invalid (kunci Keystore hangus) → pengguna jatuh ke unlock password. Aman dari serangan "daftarkan sidik jari penyerang".
- **Backup tetap "file terenkripsi"**: karena vault = file SQLCipher berkunci DEK, model salin-blob v2.0 dipertahankan — tapi kuncinya kini acak (bukan password mentah), dan tujuannya folder SAF pilihan pengguna, bukan API Drive (v1.1.0: OAuth dihapus).

---

## 2. Pemetaan stack (sesuai React+Vite+Capacitor)

```
┌─────────────────────────── WebView (React + Vite + TS) ───────────────────────────┐
│  UI: Login/Setup, Dashboard, Generator, Import/Export, Sync settings               │
│  VaultService.ts  ── orkestrasi: setup/unlock/lock/auto-lock/CRUD/migrasi          │
│  vaultCrypto.ts   ── antarmuka plugin (typed)                                       │
│  ❗ DEK & plaintext rahasia TIDAK pernah ada di sini lebih lama dari satu operasi   │
└───────────────────────────────────────┬────────────────────────────────────────────┘
                                         │ Capacitor bridge (JSON)
┌───────────────────────────────────────▼────────────────────────────────────────────┐
│  Native Android (Kotlin)                                                            │
│  VaultCryptoPlugin.kt   ── KDF, Keystore-wrap DEK, AES-GCM, SQLCipher key, migrasi  │
│  StrongboxAutofillService.kt ── AutofillService dengan binding paket/domain (anti-phish)│
│  SecureScreen helper      ── FLAG_SECURE di semua activity sensitif                  │
│  LocalBackup (opsional)   ── tulis file SQLCipher ke folder SAF pilihan pengguna     │
└─────────────────────────────────────────────────────────────────────────────────────┘
```

Alasan: Keystore, SQLCipher, BiometricPrompt, dan AutofillService semuanya **native by nature** (autofill bahkan berjalan di luar webview). Webview murni tidak bisa melakukannya secara aman. Pola ini sama seperti plugin native foreground-service yang sudah pernah kamu buat untuk Simmer.

---

## 3. Bagaimana tiap temuan audit diperbaiki

| Temuan v2.0 | Perbaikan di blueprint |
|---|---|
| #1 Master password plaintext di SharedPreferences | Password **tidak disimpan**. Hanya `salt`, `wrap_pw`, `wrap_bio` (semua tak berguna tanpa MP atau biometrik). |
| #2 Autofill tanpa binding domain/paket | `StrongboxAutofillService` mencocokkan `requesting package` + domain (Digital Asset Links) sebelum menawarkan kredensial. |
| #3 Data vault dilog ke logcat | Kebijakan zero-log untuk rahasia; `BuildConfig.DEBUG`-gated logging non-sensitif saja. |
| #4 Tidak ada FLAG_SECURE | `SecureScreen.apply(activity)` memasang `FLAG_SECURE` di `onCreate` semua activity vault. |
| #5 DevOpenHelper drop tabel saat upgrade | `OpenHelper` produksi + migrasi skema bernomor, tidak pernah `dropAllTables`. |
| #6 Telemetri Firebase/GAID | Analytics/Crashlytics dimatikan secara default (opt-in eksplisit); tidak ada Advertising ID. |
| #7 Tidak ada auto-lock | DEK di-zeroize saat `onPause`/timeout/idle; perlu unlock ulang. |
| #8 restoreDbFile path manual | Restore hanya via `getDatabasePath()`; validasi & verifikasi header SQLCipher sebelum swap. |
| #9 targetSdk/minSdk lama, tak dirawat | Target SDK terbaru; minSdk 23 (full security) dengan mode degradasi terdokumentasi. |

---

## 4. Matriks backward compatibility

| Kapabilitas | API minimum | Perilaku di bawahnya |
|---|---|---|
| AndroidKeyStore AES-GCM (DEK wrap) | 23 | 21–22: **mode password-only** (tanpa kunci biometrik-terikat); password tetap tidak disimpan → tetap aman |
| `setInvalidatedByBiometricEnrollment` | 24 | 23: kunci tetap dibuat; tanpa invalidasi otomatis (didokumentasikan) |
| StrongBox (`setIsStrongBoxBacked`) | 28 | 23–27: TEE-backed Keystore (try/catch fallback ke non-StrongBox) |
| `setUserAuthenticationParameters(BIOMETRIC_STRONG)` | 30 | 23–29: `setUserAuthenticationValidityDurationSeconds(-1)` (per-use auth) |
| BiometricPrompt | 23 (via androidx.biometric) | 21–22: biometrik dinonaktifkan; unlock master password saja |
| AutofillService | 26 | < 26: autofill dinonaktifkan (sistem tidak bind) |
| PBKDF2WithHmacSHA256 | 26 | 21–25: PBKDF2WithHmacSHA1 (deskriptor merekam algo → deterministik) |
| Argon2id | (lib native, semua API) | RAM disetel bertingkat: 64/32/**16 MiB** (perangkat <1.5 GB / low-RAM / lawas) |
| WorkManager (auto-backup) | 14 | — |
| SQLCipher | semua (NDK) | cache 1.5 MB, mmap=0, temp_store=FILE → hemat RAM |

**Rekomendasi**: `minSdk 23` (Android 6.0) — **lantai praktis** karena library
`capacitor-android` (Capacitor 6) mematok minSdk 23, dan AGP 8.2 bawaannya memakai
compileSdk/targetSdk 34. Pada 23+ keamanan penuh (biometrik + Keystore-wrap) selalu
tersedia, jadi tabel degradasi di atas adalah pengaman defensif, bukan jalur aktif.
v2.0 memakai `minSdk 17` tanpa Keystore sama sekali. Untuk turun ke 21–22 perlu
override minSdk library Capacitor (tidak disarankan).

### Backward compatibility DATA (migrasi vault v2.0)

v2.0: `app.db` SQLCipher berkunci **master password mentah**, password ada di prefs.
Migrasi sekali-jalan saat update:

```
1. Baca master password lama dari MY_SHARED_PREF (cara lama membukanya).
   — atau minta pengguna mengetik MP sekali jika prefs sudah dibersihkan.
2. Buka app.db lama: PRAGMA key = '<MP_lama>'.
3. Generate DEK acak baru.
4. PRAGMA rekey = "x'<hex(DEK)>'";  → DB sekarang berkunci DEK acak.
5. Derive KEK dari MP (+salt baru), tulis wrap_pw = GCM(KEK, DEK).
6. (opsional) tawarkan aktifkan biometrik → tulis wrap_bio.
7. HAPUS entri "password" dari MY_SHARED_PREF (overwrite lalu remove).
8. Tandai migrated=true.
```

Hasil: data lama utuh, skema greenDAO tak berubah, tapi kelemahan kunci=password & password-plaintext lenyap. Diimplementasikan di `VaultCryptoPlugin.migrateFromV2()`.

---

## 5. Alur runtime

**Setup pertama**: MP → salt+KEK → DEK acak → buat `app.db` SQLCipher(DEK) → simpan `wrap_pw` → (opsional) biometrik → `wrap_bio`. Verifier = tag GCM `wrap_pw`.

**Unlock**: password atau biometrik → DEK di memori native → buka SQLCipher → UI menerima hanya data yang diminta (bukan DEK).

**Auto-lock**: timer idle (mis. 60–120 dtk konfigurasi) + `onPause`/app background → `lock()` → DEK di-zeroize, koneksi DB ditutup. Autofill yang butuh akses harus memicu BiometricPrompt sendiri (tidak membuka diam-diam seperti v2.0).

**Sinkron antar-perangkat**: konsep v2.0 dipertahankan (memindahkan file `app.db` utuh), tetapi tanpa API Drive/OAuth — app menulis satu berkas ke folder SAF pilihan pengguna; bila folder itu dikelola app cloud, app tsb yang menyinkronkan. File berkunci DEK acak; integritas diverifikasi lewat sha256 di `meta.json` saat restore.

---

## 6. Catatan kriptografi konkret

- **KDF Argon2id** params awal: m=64MiB, t=3, p=1 (sesuaikan via benchmark perangkat; turun anggun untuk perangkat lemah). Fallback **PBKDF2-HMAC-SHA256, iter≥600.000** (OWASP 2023).
- **AES-256-GCM** untuk semua wrap & enkripsi field non-DB; IV 12B acak per operasi, disimpan di depan ciphertext; tag 128-bit. **Jangan** reuse IV.
- **DEK & KEK** = `ByteArray`, `Arrays.fill(key, 0)` setelah pakai (zeroize). Hindari `String` untuk kunci/rahasia (String immutable, tak bisa di-zeroize).
- **SQLCipher** key via `PRAGMA key = "x'<hex>'";` (raw key, melewati KDF SQLCipher karena DEK sudah acak penuh 256-bit) — lebih cepat & deterministik.
- **Verifikasi password** = keberhasilan dekripsi GCM `wrap_pw` (tag valid). Tidak ada hash password tersimpan.

---

## 7. Struktur berkas referensi

```
strongbox/
├─ ARCHITECTURE.md                      ← dokumen ini
├─ android/
│  ├─ VaultCryptoPlugin.kt              ← inti: KDF, Keystore-wrap DEK, AES-GCM, migrasi v2
│  └─ StrongboxAutofillService.kt          ← autofill dengan binding paket/domain
└─ src/services/
   ├─ vaultCrypto.ts                    ← antarmuka plugin (typed)
   └─ VaultService.ts                   ← orkestrasi setup/unlock/lock/auto-lock/CRUD/migrasi
```

File kode menyertakan TODO yang menandai titik integrasi dependensi produksi (Argon2/libsodium, SQLCipher Android, Digital Asset Links verifier).
