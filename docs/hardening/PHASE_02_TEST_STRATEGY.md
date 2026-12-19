# PHASE 02 — Regression & Verification Test Strategy (CP-040)

**Checkpoint:** `CP-040` (Design Only — No Code Modified)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Test Pyramid & Coverage Matrix

| Layer | Test Suite / Tool | What It Verifies | Environment |
|---|---|---|---|
| **Static Boundary Checks** | `rg` / CI assertion | Zero occurrences of `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, or `SqlCipher.execute` / `SqlCipher.query` in `src/` and `native/`. | Local & CI |
| **TypeScript Typecheck** | `npm run typecheck` (`tsc --noEmit`) | All callers of `VaultCrypto`, `VaultDb`, `VaultRepository`, `VaultService`, `SyncService`, `PasskeyRepository` match the new narrow types. | Local & CI |
| **TS Unit Tests** | `npm test` (`vitest run`) | Existing 127+ tests (TOTP, generator, importers, mergeSync logic, webauthn, entryUsername) + new mocked bridge tests confirming `VaultService` never sends/receives `sqlcipherKeyHex` and handles `vault_locked` cleanly. | Local & CI |
| **Kotlin JVM Unit Tests** | `./gradlew testDebugUnitTest testReleaseUnitTest` | `FieldClassifierTest` (8+ tests), `NativeVaultSessionTest` (lock/unlock state machine, `requireUnlocked()` rejection, zeroization of `ByteArray` buffers), `VaultCryptoUtilTest` (Crockford Base32 recovery normalization, KDF descriptor parsing). | Local & CI |
| **Android Instrumentation Tests** | `androidTest` (SQLCipher native `.so` required) | Real SQLCipher `app.db` open/close/rekey, `VaultSchema` v1→v5 migration, `VaultDao` CRUD + `CASCADE` + tombstones, `NativeMergeEngine` `ATTACH`/LWW/passkey `MAX(sign_count)`/rollback on error, `MY_SHARED_PREF` cleanup on v2 migration. | Device / Emulator |
| **Physical Device E2E** | Manual test matrix | Setup, password/biometric/recovery unlock, auto-lock on background, backup/restore, SAF 2-device sync merge, Autofill, Passkeys (Android 14+). | Physical Android Device |

---

## 2. Specific Security Regression Cases for `CP-041`

1. **Locked-State Enforcement:** Calling any `VaultDb` method or `enableBiometric` / `changePassword` / `createRecoveryKey` while locked must reject with `"vault_locked"`.
2. **Error Sanitization:** Triggering a constraint or SQLite error must return `"db_error"` / `"merge_failed"`, never raw SQL or exception messages.
3. **Concurrent Lock Safety:** Calling `lock()` while a DB operation is in flight must serialize cleanly via `ReentrantLock` without `IllegalStateException: database already closed` or native crash.
4. **v2 Migration Cleanup:** `migrateFromV2()` must remove `"password"` from `MY_SHARED_PREF` (verified via `detectV2() == false` afterward).
5. **No Secret Leakage in `listEntries` / `searchEntries`:** Returned `Entry` objects must never include `secret=1` field values (passwords/TOTP secrets).
6. **Passkey Private Key Isolation:** `listPasskeys()` / `findPasskeyByCredentialId()` must never return `private_key_pkcs8`.

---

## 3. Complexity & Effort Estimate

- **Estimated Scope:** Medium-High (touched files: ~5 Kotlin files created/updated, ~6 TypeScript service files updated, + unit/instrumentation tests).
- **Risk Level:** High if done without staging (touches core vault open/migration/sync paths), mitigated by keeping DB schema, KDF, and `.strongbox` ZIP format 100% unchanged and executing Stage 1–6 incrementally.
