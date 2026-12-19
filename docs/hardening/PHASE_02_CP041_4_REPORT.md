# PHASE 02 — CP-041.4 Report: Native Security Audit, HIBP K-Anonymity & Final Secret Minimization

**Branch:** `hardening/pre-release-recovery`  
**Base Commit:** `23ed63bba5f1cd40f00a38031be59691c34a1cc7`  
**Date:** 2026-12-19  
**Scope:** Native password strength & duplicate detection hardening, native HIBP k-anonymity integration, plugin error sanitization, JS `breachCheck.ts` removal, and secret minimization audit.  
**Remote Push:** Not performed (local commit only).

---

## 1. Initial Audit Findings

| Komponen | Status Sebelum CP-041.4 | Temuan |
|---|---|---|
| `NativeSecurityAudit.kt` | Ada (dari remediasi CP-041.2) | Pengelompokan duplikat memakai plaintext `String` sebagai key `LinkedHashMap`; belum ada `reusedGroupCount`; field kosong ikut dikelompokkan; `breachCheckAvailable = false`. |
| `src/services/breachCheck.ts` | Masih ada di `src/` | Implementasi HIBP berbasis `fetch()` di WebView JavaScript (tidak lagi terpakai, tetapi melanggar prinsip minimasi secret / native-only boundary). |
| `AuditScreen.tsx` & `auditStats.ts` | Dinonaktifkan sementara | Kartu kebocoran HIBP berstatus `(native k-anonymity pending)`; `Dashboard.tsx` masih membaca `getBreachStatus()` dari `@capacitor/preferences`. |
| `LocalBackupPlugin.kt` | Sebagian error tidak disanitasi | 9 panggilan `call.reject("...: ${e.message}")` meneruskan pesan exception mentah ke lapisan JavaScript. |
| `VaultDbPlugin.kt`, `VaultCryptoPlugin.kt`, `NativeTotp.kt`, `NativeClipboard.kt` | Sesuai batas keamanan | Tidak mengembalikan DEK, KEK, `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, maupun secret TOTP; tidak ada jembatan SQL generik. |
| `passkeyBridge.ts` & WebAuthn | Ditahan sesuai batasan | Tidak diubah pada CP-041.4; tetap menunggu persetujuan protokol BE/BS & sign counter terpisah. |

---

## 2. Native Password Strength Evaluation

- `NativeSecurityAudit.estimateStrengthScore(pw)` tetap deterministik dan selaras dengan logika entropi sebelumnya (pool karakter, kata umum, urutan keyboard/alfabet/angka, karakter berulang, pola tahun).
- Seluruh pembacaan field rahasia (`f.secret = 1 AND f.kind <> 'totp'`) dilakukan di dalam `NativeVaultSession.withDatabase` melalui `VaultDao.listAuditCandidatesForNative(ex)`.
- Tidak ada password mentah, hash, maupun skor per-password mentah yang dicatat ke log atau dikembalikan ke WebView selain item metadata kelemahan (`entryId`, `entryTitle`, `label`, `score`).

---

## 3. Native Duplicate / Reused Password Detection

Perbaikan di `native/java/com/strongbox/vault/NativeSecurityAudit.kt`:

- **Ephemeral keyed HMAC-SHA256**: setiap pemanggilan `analyze()` membangkitkan kunci acak 32 byte baru (`SecureRandom`) untuk `HmacSHA256`. Plaintext password **tidak lagi** dijadikan key `LinkedHashMap`, dan tidak ada fingerprint password stabil maupun unsalted hash yang dihasilkan atau dikembalikan.
- Buffer byte password sementara dan kunci epemeral di-zeroize (`Arrays.fill(..., 0)`) di blok `finally`; tag epemeral juga dibersihkan setelah pengelompokan selesai.
- Field kosong (`c.value.isEmpty()`) diabaikan dari pengelompokan duplikat agar tidak memicu false-positive grup duplikat.
- `AuditSummary` kini menyertakan `reusedGroupCount` untuk membedakan jumlah grup duplikat dari jumlah entri/field yang terdampak.
- *Kejujuran memori*: `String` Kotlin/JVM immutable yang berasal dari pembacaan kursor SQLite tidak dapat dijamin terhapus dari memori JVM; klaim zeroization hanya berlaku untuk buffer `ByteArray` / `CharArray` sementara.

---

## 4. HIBP K-Anonymity Implementation

Ditambahkan `native/java/com/strongbox/vault/NativeHibp.kt`:

- Menghitung SHA-1 secara lokal di native Kotlin (`sha1HexUpper`), dengan zeroization buffer `bytes`, `hash`, dan `chars` di blok `finally`.
- Mengirim **hanya** 5 karakter heksadesimal uppercase pertama (`prefix`) ke `https://api.pwnedpasswords.com/range/<prefix5>`.
  - Protokol HTTPS diverifikasi ketat.
  - Header `Add-Padding: true` dan `User-Agent: Strongbox-Android`.
  - Timeout eksplisit: connect `5_000 ms`, read `10_000 ms`.
  - Redirect dinonaktifkan (`instanceFollowRedirects = false`).
  - Batas ukuran respons `1 MiB` untuk mencegah OOM.
- Pencocokan sufiks 35 karakter dilakukan 100% lokal; baris padding `count == 0` diabaikan.
- Deduplikasi prefix 5-char (`LinkedHashSet`) sehingga vault besar dengan prefix yang sama hanya melakukan 1 request per prefix unik.
- **Tidak pernah menganggap kegagalan sebagai aman**: jika ada prefix yang gagal diunduh (offline, timeout, HTTP non-200, respons tidak valid), dan tidak ada kebocoran yang ditemukan, status keseluruhan adalah `unavailable` (bukan `clean`).
- Berjalan pada background `Thread` di `VaultDbPlugin.runHibpBreachCheck()`:
  - Menangkap `startGen = NativeVaultSession.currentGeneration()`.
  - Melepas `sessionLock` segera setelah membaca kandidat dari database (tidak pernah menahan lock DB selama I/O jaringan).
  - Memeriksa `isSessionValid` sebelum/sesudah setiap request prefix dan sebelum menyimpan metadata hasil; jika vault terkunci atau generasi sesi berubah, operasi dibatalkan dengan `vault_locked` tanpa menyimpan hasil parsial.
- Tidak dijalankan otomatis saat render layar; hanya dipicu oleh aksi pengguna eksplisit (`AuditScreen.tsx`).

---

## 5. Final Audit API Inventory

| Method (`VaultDbPlugin`) | Thread / Lock | Request | Response (Metadata Saja) |
|---|---|---|---|
| `getSecurityAuditSummary()` | `NativeVaultSession.withDatabase` | `{}` | `{ total, score, safeCount, issueEntryCount, reusedGroupCount, weak[], reused[], breachCheckAvailable, breachStatus, breachedCount, unavailableCount, lastAuditAt }` |
| `runHibpBreachCheck()` | Background `Thread`; snapshot DB lalu HTTPS tanpa menahan lock DB | `{}` | `{ status, checkedCount, uniquePrefixCount, breachedCount, unavailableCount, breached[], checkedAt }` |

Nilai `status` / `breachStatus`: `not_checked` | `clean` | `breached` | `unavailable`.  
Tidak ada field password, secret TOTP, hash SHA-1 penuh, sufiks, maupun prefix yang dikirim kembali ke JavaScript.

---

## 6. Secret Exposure Audit

- Pemindaian statis di `src/`, `native/`, dan `tests/` mengonfirmasi:
  - `SqlCipherPlugin.kt` tidak ada di `native/java/com/strongbox/vault/` maupun `android/app/src/main/java/com/strongbox/vault/`.
  - `src/services/breachCheck.ts` telah dihapus.
  - Tidak ada referensi kode aktif ke `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `listAuditFieldsLegacy`, atau `getBreachStatus`.
  - Seluruh 9 `call.reject("...: ${e.message}")` di `LocalBackupPlugin.kt` telah disanitasi menjadi kode error stabil (`export_failed`, `auto_failed`, `persist_failed`, `import_failed`, `meta_failed`, `sync_push_failed`, `sync_pull_failed`, `stage_failed`).
  - `VaultDbPlugin.kt` tidak mengembalikan SQL, secret TOTP, plaintext password bulk, maupun private key passkey.
- `tests/vaultDbBoundary.test.ts` diperluas untuk mengunci seluruh batas keamanan di atas (10/10 pass).

---

## 7. Performance Assessment

- `NativeSecurityAuditTest.largeVaultAuditCompletesDeterministically` menguji **1.200 entri** (1 grup duplikat × 12 entri, sisanya unik) secara deterministik dan selesai dalam hitungan milidetik di JVM.
- `NativeHibp` melakukan deduplikasi prefix 5-char sehingga jumlah request HTTPS maksimum dibatasi oleh jumlah prefix unik.
- `sessionLock` dilepas sebelum I/O jaringan dimulai sehingga operasi vault lain tidak terblokir selama pengecekan HIBP.

---

## 8. Test Results

| Pemeriksaan | Status | Hasil |
|---|---|---|
| `npm run typecheck` | PASS | 0 errors |
| `npm test` (Vitest) | PASS | 10 files, **137 passed**, 1 skipped (`importXml.test.ts`) |
| `npm run build` | PASS | Vite production build sukses |
| `npx cap sync android` | PASS | Sinkronisasi aset & plugin Android sukses |
| `node scripts/apply-native.mjs` | PASS | Kotlin sources, unit tests, androidTest tersalin (termasuk `NativeHibp.kt`) |
| `./gradlew testDebugUnitTest --no-daemon` | PASS | **63/63 passed**, 0 failures, 0 errors, 0 skipped (+7 `NativeHibpTest`, +4 `NativeSecurityAuditTest`) |
| `./gradlew testReleaseUnitTest --no-daemon` | PASS | **63/63 passed**, 0 failures, 0 errors, 0 skipped |
| `./gradlew assembleDebug --no-daemon` | PASS | APK debug berhasil dibangun |
| `./gradlew bundleRelease --no-daemon` | PASS | AAB release lokal (unsigned) berhasil dibangun |
| `connectedDebugAndroidTest` | **NOT RUN** | Tidak ada emulator/perangkat terhubung (`adb devices` kosong) |
| GitHub Actions remote | **NOT RUN** | Commit belum di-push |

---

## 9. Changed File Inventory

- **Added:**
  - `native/java/com/strongbox/vault/NativeHibp.kt`
  - `native/test/com/strongbox/vault/NativeHibpTest.kt`
  - `docs/hardening/PHASE_02_CP041_4_REPORT.md`
- **Modified:**
  - `native/java/com/strongbox/vault/NativeSecurityAudit.kt`
  - `native/java/com/strongbox/vault/VaultDbPlugin.kt`
  - `native/java/com/strongbox/vault/LocalBackupPlugin.kt`
  - `native/test/com/strongbox/vault/NativeSecurityAuditTest.kt`
  - `src/services/db.ts`
  - `src/services/VaultRepository.ts`
  - `src/services/auditStats.ts`
  - `src/ui/AuditScreen.tsx`
  - `src/ui/Dashboard.tsx`
  - `tests/vaultDbBoundary.test.ts`
- **Deleted:**
  - `src/services/breachCheck.ts`

---

## 10. Known Limitations & Remaining Security Risks

1. **String JVM Immutable:** `String` password yang berasal dari SQLite cursor tidak dapat dijamin zeroized di memori heap JVM/ART.
2. **Real-Device Verification:** `connectedDebugAndroidTest` dan pengujian jaringan HIBP nyata di perangkat Android belum dijalankan karena sandbox tidak memiliki emulator/perangkat.
3. **WebAuthn Scope:** Implementasi native WebAuthn (`BE`/`BS`, `sign_count`, interoperabilitas Credential Manager) tetap ditahan hingga keputusan protokol terpisah disetujui.
4. **Release Signing:** AAB lokal dibuat unsigned; secret `ANDROID_KEYSTORE_*` belum dikonfigurasi di GitHub Actions.

---

## 11. Rollback Procedure

Untuk membatalkan CP-041.4 secara bersih tanpa menyentuh CP-041.1–CP-041.3:

```bash
git revert --no-commit HEAD
```

Tidak ada perubahan skema database maupun format kriptografi pada checkpoint ini.

---

## 12. CP-041.4 Final Remediation (P1-01 & P1-02)

### P1-01 — Reconcile API Contract
- Memperbarui `docs/hardening/PHASE_02_API_CONTRACT.md` agar 100% sesuai implementasi aktual `getSecurityAuditSummary()` dan `runHibpBreachCheck()`.
- Menghapus seluruh referensi usang: `checkHibpRanges()`, pengambilan range HIBP di JavaScript, dan `hibpPrefixes`.
- Mendokumentasikan kontrak request/response eksak, nilai status, error code (`vault_locked`, `audit_stale`, `audit_in_progress`, `hibp_failed`), syarat unlock, perilaku thread & konkurensi, aturan pembatalan/snapshot, serta batas minimasi secret (tidak ada password, SHA-1 prefix, suffix, atau full hash ke WebView).

### P1-02 — HIBP Secret Lifetime, Snapshot Consistency & Concurrency
1. **Minimasi Lifetime Plaintext (`NativeHibp.kt`):**
   - Menghapus `CandidateHash(candidate: AuditCandidate, ...)` yang sebelumnya menahan referensi `AuditCandidate` berisi password plaintext selama I/O jaringan.
   - Mengganti dengan `CandidateDigest(entryId, entryTitle, label, prefix, suffix)` (dengan `toString()` disamarkan) yang dibuat oleh `prepareDigests(...)` **di dalam** blok `NativeVaultSession.withDatabase` sebelum I/O jaringan dimulai.
   - `prefixResults` dibersihkan di blok `finally`; buffer mutable `bytes`, `hash`, `chars` tetap di-zeroize di `finally`.
   - Tidak ada klaim bahwa `String` JVM/ART immutable dapat dihapus secara aman.
2. **Konsistensi Snapshot (`VaultDao.kt`, `NativeMergeEngine.kt`, `VaultDbPlugin.kt`):**
   - Menambahkan penghitung revisi `AtomicLong auditDataRevision` pada `VaultDao` yang dinaikkan setiap `saveEntry`, `deleteEntry`, `bulkDeleteEntries`, serta `NativeMergeEngine` (saat entri berubah).
   - `runHibpBreachCheck()` menyimpan `(startGen, startDataRevision)` saat snapshot dan memvalidasi ulang `isUnlocked`, `authGeneration`, serta `auditDataRevision` sebelum/sesudah setiap request prefix dan secara atomik di `AuditCoordinator.tryPublish(...)`.
   - Jika data atau sesi berubah di tengah proses, hasil dibuang (`audit_stale` / `vault_locked`) tanpa menimpa status terbaru.
   - `getSecurityAuditSummary()` mereset `breachStatus` ke `not_checked` apabila `dataRevision` atau `authGeneration` yang tersimpan tidak cocok dengan kondisi saat ini.
3. **Konkurensi Single-Flight (`NativeHibp.AuditCoordinator`):**
   - Membatasi maksimum 1 audit HIBP aktif (`inFlight` `AtomicBoolean`); permintaan kedua paralel ditolak dengan `audit_in_progress`.
   - `runId` monotonik mencegah run lama menimpa hasil run baru yang sudah terbit (`STALE_RUN`).
   - Slot `inFlight` selalu dilepas di blok `finally`.

### Hasil Verifikasi Final Remediation

| Pemeriksaan | Status | Hasil |
|---|---|---|
| `npm run typecheck` | PASS | 0 error |
| `npm test` (Vitest) | PASS | 10 files, **137 passed**, 1 skipped (`importXml.test.ts`) |
| `npm run build` | PASS | Vite production build sukses |
| `npx cap sync android` + `apply-native.mjs` | PASS | Tersalin bersih |
| `./gradlew testDebugUnitTest --no-daemon` | PASS | **69/69 passed**, 0 failures, 0 errors, 0 skipped (`NativeHibpTest`: 13/13) |
| `./gradlew testReleaseUnitTest --no-daemon` | PASS | **69/69 passed**, 0 failures, 0 errors, 0 skipped (`NativeHibpTest`: 13/13) |
| `./gradlew assembleDebug --no-daemon` | PASS | APK debug berhasil dibangun |
| `./gradlew bundleRelease --no-daemon` | PASS | AAB release lokal (unsigned) berhasil dibangun |
| Static secret-boundary scan | PASS | 0 referensi kode aktif ke `checkHibpRanges`, `hibpPrefixes`, `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `listAuditFieldsLegacy`, `SqlCipherPlugin`, `getBreachStatus` |
| `connectedDebugAndroidTest` | **NOT RUN** | Tidak ada emulator/perangkat terhubung |
| GitHub Actions remote | **NOT RUN** | Commit belum di-push |

