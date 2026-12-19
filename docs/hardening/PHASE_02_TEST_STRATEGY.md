# PHASE 02 — Regression & Verification Test Strategy (CP-040.1 Revised)

**Checkpoint:** `CP-040.1` (Architecture Safety Revision — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Test Pyramid & Coverage Matrix

| Category | Test Suite / Target | What It Verifies |
|---|---|---|
| **Static Boundary Checks** | `rg` / CI check | Zero occurrences of `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `listSecretFieldsForAudit`, `SqlCipher.execute`, `SqlCipher.query`. |
| **Migration Crash-Injection Tests** | `MigrationRecoveryTest` (Kotlin JVM + AndroidTest) | Inject simulated crash at `PRE_BACKUP_VERIFIED`, `REKEY_IN_PROGRESS`, `DB_REKEYED_UNCOMMITTED`, `METADATA_PERSISTED`, `CLEANUP_PENDING`; verify `recoverPendingMigration()` either restores `app.db.v2bak` or promotes journal metadata with zero data loss and clears `MY_SHARED_PREF` only after commit. |
| **Session Concurrency Tests** | `NativeVaultSessionConcurrencyTest` | Multi-threaded stress test: concurrent `withDatabase` reads/writes racing with `lock()`, `createConsistentSnapshot()`, and `mergeRemoteVault()` under `sessionLock`; verify zero use-after-close exceptions and stale `BiometricPrompt` `authGeneration` rejection. |
| **Backup Interruption Tests** | `BackupIntegrityTest` | Simulated `PRAGMA wal_checkpoint(TRUNCATE)` `busy != 0`, truncated ZIP, SHA-256 mismatch, `< 4096B` `app.db.import`, failed `renameTo` (verify `app.db.prerestore` rollback), failed `DETACH` (verify DB close+reopen before deleting `remote.db`), and startup temp-file sweep. |
| **WebAuthn Validation Tests** | `NativeWebAuthnTest` + existing `webauthn.test.ts` (39 tests) | `rpId` vs `origin` validation, `challenge` exact match, `UP|UV` flags, `sign_count` monotonic increment, DER `SHA256withECDSA` signature verification, `deleted_passkeys` tombstone & `MAX(sign_count)` merge. |
| **Secret Leakage Tests** | `SecretMinimizationTest` (Kotlin + Vitest) | `getEntry()` masks `secret=1` fields (`value: null`); `getSecurityAuditSummary()` returns no raw passwords; `getTotpCode()` returns no raw secret; `listPasskeys()` returns no `private_key_pkcs8`; error rejections contain no SQL or key material. |
| **Autofill Regression Tests** | `FieldClassifierTest` + `AutofillSessionTest` | `BiometricVaultOpener` delegates to `NativeVaultSession` under `sessionLock`; no duplicate `SQLiteDatabase` handle; domain/package binding enforced; `FieldClassifierTest` 8/8+ passing. |
| **Native Audit & TOTP Tests** | `NativeTotpTest` & `NativeSecurityAuditTest` | RFC 6238 SHA-1/SHA-256/SHA-512 test vectors in Kotlin; duplicate-password grouping without raw password output; HIBP k-anonymity 5-char prefix extraction & suffix matching. |

---

## 2. Existing Tests Preserved

- All 9 Vitest suites (`127 passed, 1 skipped`) remain intact and are extended with mocked `VaultDb` / `VaultCrypto` contract tests.
- `FieldClassifierTest.kt` (`8/8`) and `ExampleUnitTest` (`1/1`) remain intact in `testDebugUnitTest` and `testReleaseUnitTest`.
