# PHASE 02 — CP-041.4 Report: Native Security Audit, HIBP K-Anonymity & Final Secret Minimization

**Branch:** `hardening/pre-release-recovery`  
**Base Commit (pre-CP-041.4):** `23ed63bba5f1cd40f00a38031be59691c34a1cc7`  
**Implementation Commits:** `113fd95` (CP-041.4), `0143247` (CP-041.4 Final Remediation)  
**Date:** 2026-12-19  
**Scope:** Native password strength & duplicate detection hardening, native HIBP k-anonymity with minimal plaintext lifetime, snapshot consistency & single-flight concurrency, API contract reconciliation, plugin error sanitization, JS `breachCheck.ts` removal, and secret minimization audit.  
**Remote Push:** Not performed (local commits only).

---

## 1. Initial Audit Findings

| Komponen | Status Sebelum CP-041.4 | Temuan |
|---|---|---|
| `NativeSecurityAudit.kt` | Ada (dari remediasi CP-041.2) | Pengelompokan duplikat memakai plaintext `String` sebagai key `LinkedHashMap`; belum ada `reusedGroupCount`; field kosong ikut dikelompokkan; `breachCheckAvailable = false`. |
| `src/services/breachCheck.ts` | Masih ada di `src/` | Implementasi HIBP berbasis `fetch()` di WebView JavaScript (tidak terpakai, tetapi melanggar prinsip minimasi secret / native-only boundary). |
| `AuditScreen.tsx` & `auditStats.ts` | Dinonaktifkan sementara | Kartu kebocoran HIBP berstatus `(native k-anonymity pending)`; `Dashboard.tsx` masih membaca `getBreachStatus()` dari `@capacitor/preferences`. |
| `LocalBackupPlugin.kt` | Sebagian error tidak disanitasi | 9 panggilan `call.reject("...: ${e.message}")` meneruskan pesan exception mentah ke lapisan JavaScript. |
| `docs/hardening/PHASE_02_API_CONTRACT.md` | Usang | Masih merujuk `checkHibpRanges()`, fetch range HIBP di JS, dan `hibpPrefixes`. |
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
- `AuditSummary` menyertakan `reusedGroupCount` untuk membedakan jumlah grup duplikat dari jumlah entri/field yang terdampak.
- *Kejujuran memori*: `String` Kotlin/JVM immutable yang berasal dari pembacaan kursor SQLite tidak dapat dijamin terhapus dari memori heap JVM/ART; klaim zeroization hanya berlaku untuk buffer `ByteArray` / `CharArray` sementara.

---

## 4. HIBP K-Anonymity Implementation (Final Design)

Diimplementasikan di `native/java/com/strongbox/vault/NativeHibp.kt` dan diorkestrasi oleh `VaultDbPlugin.runHibpBreachCheck()`:

1. **Persiapan `CandidateDigest` di Dalam Lock DB (Zero Plaintext Retention During Network I/O):**
   - `NativeHibp.prepareDigests(VaultDao.listAuditCandidatesForNative(ex))` dijalankan **di dalam** `NativeVaultSession.withDatabase { ... }`.
   - Setiap kandidat dikonversi menjadi `CandidateDigest(entryId, entryTitle, label, prefix, suffix)` dengan `toString()` disamarkan (`CandidateDigest(entryId=..., label=...)`). Tidak ada referensi ke `AuditCandidate` maupun plaintext `value` yang ditahan selama I/O jaringan HTTPS.
   - SHA-1 dihitung lokal (`sha1HexUpper`) dengan zeroization buffer mutable `bytes`, `hash`, dan `chars` di blok `finally`.
   - Lock database (`sessionLock`) dilepas segera sebelum request HTTPS pertama dimulai.
   - *Catatan memori:* `String` Kotlin/JVM immutable dari SQLite cursor tidak dapat dijamin terhapus secara aman dari heap JVM/ART.
2. **Protokol Jaringan K-Anonymity:**
   - Mengirim **hanya** 5 karakter heksadesimal uppercase pertama (`prefix`) lewat HTTPS ke `https://api.pwnedpasswords.com/range/<prefix5>`.
   - Header `Add-Padding: true` dan `User-Agent: Strongbox-Android`; connect timeout `5_000 ms`, read timeout `10_000 ms`, redirect dinonaktifkan (`instanceFollowRedirects = false`), batas respons `1 MiB`.
   - Prefix unik dideduplikasi (`LinkedHashSet`); pencocokan sufiks 35 karakter dilakukan 100% lokal; baris padding `count == 0` diabaikan.
   - `prefixResults` dibersihkan pada blok `finally`.
   - **Fail-safe semantics:** setiap kegagalan fetch (offline, timeout, HTTP non-200, respons terlalu besar/tidak valid) menaikkan `unavailableCount` dan menghasilkan `status: "unavailable"` kecuali ada kebocoran yang sudah terkonfirmasi; request gagal **tidak pernah** dilaporkan sebagai `"clean"`.
3. **Validasi `authGeneration` & `auditDataRevision` (Stale Snapshot Rejection):**
   - `VaultDao` memelihara penghitung revisi `AtomicLong auditDataRevision`.
   - Setiap mutasi yang dapat mengubah himpunan secret audit memanggil `bumpAuditDataRevision()` setelah transaksi commit:
     - `VaultDao.saveEntry()` (buat/edit entri & field)
     - `VaultDao.deleteEntry()` (hapus entri tunggal)
     - `VaultDao.bulkDeleteEntries()` (hapus massal)
     - `NativeMergeEngine.executeMergeTransaction()` (saat `entriesFromRemote > 0 || entriesDeleted > 0`)
   - `VaultDao.deleteGroup()` hanya memindahkan entri ke `reassignToId` tanpa menghapus entri/secret sehingga tidak mengubah kandidat audit.
   - Operasi lock, unlock, restore, dan re-key menaikkan `NativeVaultSession.authGeneration++`.
   - `runHibpBreachCheck()` menangkap `(startGen, startDataRevision)` saat snapshot dan memvalidasi ulang `isUnlocked`, `authGeneration`, dan `auditDataRevision` sebelum/sesudah setiap fetch prefix serta saat publikasi.
4. **Single-Flight Coordinator, `runId` Monotonik & Publikasi Atomik:**
   - `NativeHibp.AuditCoordinator` membatasi maksimum **1** audit HIBP aktif (`inFlight: AtomicBoolean`). Permintaan kedua yang datang paralel langsung ditolak dengan `"audit_in_progress"`.
   - Setiap run memperoleh `runId` monotonik (`AtomicLong`).
   - Publikasi hasil dijaga `synchronized(publishLock)` di `AuditCoordinator.tryPublish(...)`, memverifikasi `isUnlocked && currentGen == token.startGen`, `currentDataRevision == token.startDataRevision`, dan `token.runId > latestPublishedRunId`.
   - Jika kondisi gagal, hasil dibuang dan tidak pernah menimpa status audit terbaru. Slot `inFlight` selalu dilepas di blok `finally`.
5. **Semantik Error & Pembatalan Aktual:**
   - `"vault_locked"`: vault terkunci atau `authGeneration` berubah sebelum/selama/setelah scan.
   - `"audit_stale"`: `auditDataRevision` berubah atau run lebih baru sudah terbit (`STALE_DATA` / `STALE_RUN`).
   - `"audit_in_progress"`: sudah ada audit HIBP lain yang sedang berjalan.
   - `"hibp_failed"`: kegagalan tak terduga selain kasus di atas.
   - Tidak otomatis dijalankan saat render layar; hanya dipicu oleh aksi eksplisit pengguna di `AuditScreen.tsx`.

---

## 5. Final Audit API Inventory (Selaras dengan `PHASE_02_API_CONTRACT.md`)

| Method (`VaultDbPlugin`) | Thread / Lock | Request | Response (Metadata Saja) | Error Codes |
|---|---|---|---|---|
| `getSecurityAuditSummary()` | Sinkron di `NativeVaultSession.withDatabase` | `{}` | `{ total, score, safeCount, issueEntryCount, reusedGroupCount, weak[], reused[], breachCheckAvailable, breachStatus, breachedCount, unavailableCount, lastAuditAt }` | `vault_locked`, `db_error`, `invalid_argument`, `not_found` |
| `runHibpBreachCheck()` | Background `Thread`; snapshot digest di DB lock lalu HTTPS di luar lock; single-flight | `{}` | `{ status, checkedCount, uniquePrefixCount, breachedCount, unavailableCount, breached[], checkedAt }` | `vault_locked`, `audit_stale`, `audit_in_progress`, `hibp_failed` |

**Aturan Freshness & Invalidation:**
- `getSecurityAuditSummary()` hanya mengembalikan metadata breach tersimpan apabila `savedDataRevision == VaultDao.currentAuditDataRevision()` **dan** `savedAuthGeneration == NativeVaultSession.currentGeneration()`.
- Jika salah satu tidak cocok, `breachStatus` direset ke `"not_checked"`, `breachedCount = 0`, `unavailableCount = 0`, dan `lastAuditAt = null` sehingga hasil audit basi **tidak pernah** tampil sebagai status terkini.
- Tidak ada referensi ke `checkHibpRanges()`, `hibpPrefixes`, atau fetch HIBP sisi JavaScript.
- Nilai `status` / `breachStatus`: `not_checked` | `clean` | `breached` | `unavailable`.
- Tidak ada password, secret TOTP, fingerprint duplikat stabil, SHA-1 prefix, SHA-1 suffix, maupun hash SHA-1 penuh yang dikirim ke WebView.

---

## 6. Secret Exposure Audit

Pemindaian statis di `src/`, `native/`, dan `docs/hardening/PHASE_02_API_CONTRACT.md` mengonfirmasi:
- **0 referensi kode aktif** ke `checkHibpRanges`, `hibpPrefixes`, `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `listAuditFieldsLegacy`, `SqlCipherPlugin`, maupun `getBreachStatus`.
- `SqlCipherPlugin.kt` tidak ada di `native/java/com/strongbox/vault/` maupun `android/app/src/main/java/com/strongbox/vault/`.
- `src/services/breachCheck.ts` telah dihapus.
- Seluruh 9 `call.reject("...: ${e.message}")` di `LocalBackupPlugin.kt` telah disanitasi menjadi kode error stabil (`export_failed`, `auto_failed`, `persist_failed`, `import_failed`, `meta_failed`, `sync_push_failed`, `sync_pull_failed`, `stage_failed`).
- `tests/vaultDbBoundary.test.ts` (10/10 pass) mengunci seluruh batas keamanan di atas.

---

## 7. Performance Assessment

- `NativeSecurityAuditTest.largeVaultAuditCompletesDeterministically` memverifikasi **1.200 entri** (1 grup duplikat × 12 entri, sisanya unik) secara deterministik.
- `NativeHibp` melakukan deduplikasi prefix 5-char sehingga jumlah request HTTPS dibatasi oleh jumlah prefix unik.
- `sessionLock` dilepas segera setelah `prepareDigests()` selesai sehingga operasi vault lain tidak terblokir selama jaringan HIBP berlangsung.

---

## 8. Test Results (Final Verified)

| Pemeriksaan | Status | Hasil |
|---|---|---|
| `npm run typecheck` | PASS | 0 error |
| `npm test` (Vitest) | PASS | 10 files, **137 passed**, 1 skipped (`importXml.test.ts`) |
| `npm run build` | PASS | Vite production build sukses |
| `npx cap sync android` + `node scripts/apply-native.mjs` | PASS | Kotlin sources, unit tests, dan androidTest tersalin bersih |
| `./gradlew testDebugUnitTest --no-daemon` | PASS | **69/69 passed**, 0 failures, 0 errors, 0 skipped (`NativeHibpTest`: 13/13, `NativeSecurityAuditTest`: 6/6) |
| `./gradlew testReleaseUnitTest --no-daemon` | PASS | **69/69 passed**, 0 failures, 0 errors, 0 skipped (`NativeHibpTest`: 13/13, `NativeSecurityAuditTest`: 6/6) |
| `./gradlew assembleDebug --no-daemon` | PASS | APK debug berhasil dibangun |
| `./gradlew bundleRelease --no-daemon` | PASS | AAB release lokal (unsigned) berhasil dibangun |
| Static secret-boundary scan | PASS | 0 referensi kode aktif ke simbol usang/terlarang |
| `connectedDebugAndroidTest` | **NOT RUN** | Tidak ada emulator/perangkat terhubung (`adb devices` kosong) |
| GitHub Actions remote | **NOT RUN** | Commit belum di-push |

---

## 9. Changed File Inventory (CP-041.4 + Final Remediation: `23ed63b..0143247`)

- **Added:**
  - `native/java/com/strongbox/vault/NativeHibp.kt`
  - `native/test/com/strongbox/vault/NativeHibpTest.kt`
  - `docs/hardening/PHASE_02_CP041_4_REPORT.md`
- **Modified:**
  - `native/java/com/strongbox/vault/NativeSecurityAudit.kt`
  - `native/java/com/strongbox/vault/VaultDao.kt`
  - `native/java/com/strongbox/vault/NativeMergeEngine.kt`
  - `native/java/com/strongbox/vault/VaultDbPlugin.kt`
  - `native/java/com/strongbox/vault/LocalBackupPlugin.kt`
  - `native/test/com/strongbox/vault/NativeSecurityAuditTest.kt`
  - `src/services/db.ts`
  - `src/services/VaultRepository.ts`
  - `src/services/auditStats.ts`
  - `src/ui/AuditScreen.tsx`
  - `src/ui/Dashboard.tsx`
  - `tests/vaultDbBoundary.test.ts`
  - `docs/hardening/PHASE_02_API_CONTRACT.md`
  - `docs/hardening/strongbox-hardening-reports.zip`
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

Untuk membatalkan seluruh CP-041.4 dan remediasinya tanpa menyentuh CP-041.1–CP-041.3:

```bash
git revert --no-commit 23ed63b..HEAD
```

Tidak ada perubahan skema database maupun format kriptografi pada checkpoint ini.
