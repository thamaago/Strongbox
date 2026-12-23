# CP-041.1 — `NativeVaultSession` Implementation Report

**Checkpoint:** `CP-041.1`  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Summary

Implemented native-owned DEK and SQLCipher connection lifecycle (`NativeVaultSession` + `VaultSchema`), initialized at `StrongboxApp` scope, eliminated `sqlcipherKeyHex`, `rekeyToHex`, and `openKeyHex` across the Capacitor bridge, added `authGeneration` validation against stale `BiometricPrompt` callbacks, and unified `BiometricVaultOpener` (Autofill) onto `NativeVaultSession`.

---

## 2. Changed File Inventory

| File | Change |
|---|---|
| `native/java/com/strongbox/vault/VaultSchema.kt` | **Added.** Native SQLCipher low-memory pragmas, `PRAGMA foreign_keys = ON`, and atomic v1..v5 migrations. |
| `native/java/com/strongbox/vault/NativeVaultSession.kt` | **Added.** Process-scoped singleton owning `unlockedDek: ByteArray?`, `dbHandle`, `ReentrantLock` (`sessionLock`), `authGeneration`, `withDatabase`, `withEphemeralAutofillDb`, `attachRemote`/`detachRemote`, `rekeyFromV2`, `lock`, and `wipe`. |
| `native/java/com/strongbox/vault/StrongboxApp.kt` | **Modified.** Calls `NativeVaultSession.init(this)` in `onCreate()` without opening any DB. |
| `native/java/com/strongbox/vault/VaultCryptoPlugin.kt` | **Modified.** Delegates DEK/DB lifecycle to `NativeVaultSession`; validates `authGeneration` in `unlockWithBiometric`/`enableBiometric`; removed `sqlcipherKeyHex` and `rekeyToHex` from all JS responses; sanitized error rejections. |
| `native/java/com/strongbox/vault/SqlCipherPlugin.kt` | **Modified.** Removed `openKeyHex`, `open()`, and `rekey()`; routed `close`, `isOpen`, `flush`, `attach`, `detach`, `execute`, `query` through `NativeVaultSession`. |
| `native/java/com/strongbox/vault/BiometricVaultOpener.kt` | **Modified.** Captures `expectedGen = currentGeneration()` and executes Autofill DB access inside `NativeVaultSession.withEphemeralAutofillDb`. |
| `native/java/com/strongbox/vault/UnlockAndFillActivity.kt` | **Modified.** Removed manual `db.close()` (handle lifecycle owned by `NativeVaultSession`). |
| `native/java/com/strongbox/vault/SaveCredentialActivity.kt` | **Modified.** Removed manual `db.close()` (handle lifecycle owned by `NativeVaultSession`). |
| `src/services/vaultCrypto.ts` | **Modified.** Removed `sqlcipherKeyHex` and `rekeyToHex` from `SetupResult`, `UnlockResult`, `MigrateResult`. |
| `src/services/db.ts` | **Modified.** Removed `Db.open(keyHex)` and `Db.rekey(oldPassword, newKeyHex)` from `SqlCipherPlugin` and `Db`. |
| `src/services/VaultService.ts` | **Modified.** Removed `openDatabase(...)` and `rekeyDatabase(...)` calls; relies on native session open/rekey. |
| `native/test/com/strongbox/vault/NativeVaultSessionConcurrencyTest.kt` | **Added.** 4 JVM unit tests covering lock/unlock handle invalidation, stale `authGeneration`, exception cleanup, and 6-thread concurrent read/lock/unlock stress testing. |

---

## 3. Test & Build Results

| Check | Status | Evidence |
|---|---|---|
| `npm run typecheck` | **PASS** | 0 errors |
| `npm test` (`vitest run`) | **PASS** | 9 files, 127 passed, 1 skipped |
| `npm run build` | **PASS** | `dist/` built cleanly |
| `npx cap sync android && node scripts/apply-native.mjs` | **PASS** | Native sources & tests synced cleanly |
| `./gradlew testDebugUnitTest` | **PASS** | `NativeVaultSessionConcurrencyTest` **4/4**, `FieldClassifierTest` **8/8**, `ExampleUnitTest` **1/1** |
| `./gradlew testReleaseUnitTest` | **PASS** | `NativeVaultSessionConcurrencyTest` **4/4**, `FieldClassifierTest` **8/8**, `ExampleUnitTest` **1/1** |
| `./gradlew assembleDebug` | **PASS** | `app-debug.apk` built cleanly |
| `./gradlew bundleRelease` (local unsigned) | **PASS (unsigned)** | `app-release.aab` built cleanly (not Play Store signed) |
| GitHub Actions (remote) | **NOT VERIFIED** | Local branch not pushed |

---

## 4. Security Boundary Verification

- `rg -n "sqlcipherKeyHex|rekeyToHex|openKeyHex" src/ native/`: **0 code references** (only 4 documentation comment lines).
- `NativeVaultSession` is the sole owner of `unlockedDek` and `SQLiteDatabase`; `withDatabase` throws `VaultLockedException` immediately after `lock()`.
- `BiometricPrompt` callbacks validate `authGeneration` under `sessionLock`.

---

## 5. Compatibility Results

- Preserves v3+ `app.db` (`x'<hex>'` raw key, Argon2id/PBKDF2 KDF, AES-GCM wrap), recovery keys, biometric unlock, v1..v5 schema, and `.strongbox` backups.
- Note: `SqlCipher.execute`/`query` removal, crash-safe v2 migration journal, and secret minimization (`getSecurityAuditSummary`, native TOTP) are intentionally staged in `CP-041.2`–`CP-041.4`.

---

## 6. Known Risks & Rollback Procedure

- **Known Risks:**
  - `SqlCipher.execute`/`query` still exist until `CP-041.2` replaces them with `VaultDao`/`VaultDbPlugin`.
  - Crash-safe v2 migration journal (`migration_v2_journal.json`) and WAL-validated backup snapshots are scheduled for `CP-041.3`.
  - Physical-device Autofill & SQLCipher instrumentation verification remains pending.
- **Rollback Procedure:** Revert the `CP-041.1` commit (`git revert <commit-sha>`) on `hardening/pre-release-recovery` and re-run `npx cap sync android && node scripts/apply-native.mjs`.
