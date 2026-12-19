# CP-041.2 — `VaultDao`, Structured Native Database API & Remediation Report

**Checkpoint:** `CP-041.2` + `CP-041.2 Remediation`  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`  
**Remediation Commit Message:** `fix(security): close CP-041.2 secret exposure gaps`

---

## 1. Summary of Remediation

Closed all secret-exposure contract gaps identified in CP-041.2 without rewriting the architecture or beginning CP-041.3:

- **Native TOTP (`getTotpCode`)**: Added `NativeTotp.kt` (RFC 6238 SHA-1/SHA-256/SHA-512, raw Base32 + `otpauth://totp/...` URI parsing, buffer zeroization). `VaultDbPlugin.getTotpCode` returns **only** `{ code, period, remainingSeconds, digits }`. Updated `EntryEditor.tsx` (`TotpCode` & `copyTotp`) to use native `getTotpCode` without calling `revealField()`.
- **Native Clipboard (`copyFieldToClipboard`)**: Added `NativeClipboard.kt` writing directly to Android `ClipboardManager` with `EXTRA_IS_SENSITIVE = true` and fingerprint/token-guarded auto-clear (stores monotonic `copyToken` + SHA-256 fingerprint, never plaintext). `VaultDbPlugin.copyFieldToClipboard` returns **only** `{ ok: true }`. Updated `Dashboard.tsx` and `EntryEditor.tsx` to copy secret fields natively.
- **Removed Plaintext Bulk Audit Exposure**: Completely deleted `listAuditFieldsLegacy()` from `VaultDao.kt`, `VaultDbPlugin.kt`, `src/services/db.ts`, and `src/services/VaultRepository.ts`. Added `NativeSecurityAudit.kt` returning **metadata only** (`total`, `score`, `safeCount`, `issueEntryCount`, `weak`, `reused`, `breachCheckAvailable: false`). Updated `AuditScreen.tsx` to show weak/reused metadata and clearly disable HIBP breach checking until CP-041.4 implements native hash-prefix verification.
- **Merge Path Validation**: Removed the `path` parameter from `mergeRemoteVault()` in both TypeScript and Kotlin. `VaultDbPlugin.mergeRemoteVault` actively rejects any call with a `path` option (`path_not_allowed`). `NativeMergeEngine.mergeRemoteIntoLocal(context)` enforces canonical path validation strictly to internal `filesDir/merge/remote.db` and locks the session if `DETACH` fails.

---

## 2. Updated API Inventory (`VaultDbPlugin`)

- **Lifecycle / Sync:** `isOpen`, `flush`, `mergeRemoteVault()` *(no `path` parameter)*
- **Groups:** `listGroups`, `listGroupsWithCounts`, `createGroup`, `renameGroup`, `deleteGroup`
- **Entries & Fields:** `listEntries`, `listFavorites`, `searchEntries`, `getEntry` *(masked)*, `revealField` *(explicit user action only)*, `copyFieldToClipboard`, `getTotpCode`, `saveEntry`, `deleteEntry`, `setFavorite`, `bulkMoveEntries`, `bulkDeleteEntries`
- **Audit:** `getSecurityAuditSummary` *(metadata only; `listAuditFieldsLegacy` deleted)*
- **Passkeys (metadata only):** `listPasskeys`, `findPasskeyByCredentialId`, `countPasskeys`, `deletePasskey`

---

## 3. Data-Flow Verification

| Flow | Data Returning Over Capacitor Bridge | Plaintext Secret Exposure |
|---|---|---|
| `getTotpCode({ entryId, fieldId, timestampMs? })` | `{ code, period, remainingSeconds, digits }` | **None** (TOTP secret stays native) |
| `copyFieldToClipboard({ entryId, fieldId, clearAfterMs? })` | `{ ok: true }` | **None** (copied directly via Android `ClipboardManager` + `EXTRA_IS_SENSITIVE`) |
| `getSecurityAuditSummary()` | `{ total, score, safeCount, issueEntryCount, weak, reused, breachCheckAvailable: false }` | **None** (weak/reused computed natively) |
| `mergeRemoteVault()` | `MergeReport` counts only | **None** (WebView cannot pass arbitrary paths) |

---

## 4. Test & Build Results (Actual Counts)

| Check | Status | Actual Result |
|---|---|---|
| `npm run typecheck` | **PASS** | 0 errors |
| `npm test` (`vitest run`) | **PASS** | 10 test files, **135 passed**, 1 skipped (`importXml.test.ts`), 0 failed |
| `npm run build` | **PASS** | `dist/` built cleanly |
| `npx cap sync android && node scripts/apply-native.mjs` | **PASS** | Synced cleanly |
| `./gradlew testDebugUnitTest --no-daemon` | **PASS** | **28/28 passed** (0 skipped): `ClipboardClearPolicyTest` 1/1, `FieldClassifierTest` 8/8, `MergePathValidationTest` 1/1, `NativeSecurityAuditTest` 2/2, `NativeTotpTest` 5/5, `NativeVaultSessionConcurrencyTest` 4/4, `VaultDaoTest` 6/6, `ExampleUnitTest` 1/1 |
| `./gradlew testReleaseUnitTest --no-daemon` | **PASS** | **28/28 passed** (0 skipped): exact same 8 suites |
| `./gradlew assembleDebug --no-daemon` | **PASS** | `app-debug.apk` built cleanly |
| `./gradlew bundleRelease --no-daemon` | **PASS (unsigned)** | `app-release.aab` built cleanly (unsigned local build) |
| Static scan (`listAuditFieldsLegacy`, `listSecretFields`, `openKeyHex`, `sqlcipherKeyHex`, `rekeyToHex`) | **PASS** | **0 code references** (only documentation comments and internal `NativeVaultSession`/`VaultDao` SQLCipher helper class names) |
| Android SQLCipher instrumentation tests (real encrypted DB) | **NOT RUN** | Requires Android emulator/physical device with native `.so`; JVM tests above use `FakeDbExecutor` / pure Kotlin helpers |
| GitHub Actions (remote) | **NOT VERIFIED** | Branch not pushed |

---

## 5. Remaining Risks & Limitations

1. **Device Instrumentation Tests Pending:** `VaultDaoTest`, `NativeVaultSessionConcurrencyTest`, `ClipboardClearPolicyTest`, and `MergePathValidationTest` are JVM unit tests; real encrypted SQLCipher `androidTest` execution requires an Android device/emulator.
2. **HIBP Breach Check Temporarily Disabled:** Intentionally disabled in `AuditScreen.tsx` (`breachCheckAvailable: false`) until CP-041.4 implements native SHA-1 prefix preparation and suffix matching.
3. **Passkey Registration / Signing Withheld:** `PasskeyRepository.register()` and `signWith()` remain gated pending WebAuthn protocol decision approval (`BE`/`BS` per-credential and multi-device counter).
4. **CP-041.3 Not Started:** Crash-safe v2 migration journal and WAL-safe backup snapshot verification remain deferred to CP-041.3.

---

## 6. Rollback Procedure

Revert the remediation commit (`git revert <commit-sha>`) on `hardening/pre-release-recovery` and re-run `npx cap sync android && node scripts/apply-native.mjs`.
