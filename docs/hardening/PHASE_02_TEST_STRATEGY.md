# PHASE 02 — Regression & Verification Test Strategy (CP-040.2 Final)

**Checkpoint:** `CP-040.2` (Final Architecture Safety Clarifications — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Expanded Test Matrix

| Category | Test Suite / Target | Required Scenarios |
|---|---|---|
| **Static Boundary Checks** | `rg` / CI check | Zero `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `listSecretFieldsForAudit`, `SqlCipher.execute`, `SqlCipher.query`. |
| **Migration Crash & Journal Integrity** | `MigrationRecoveryTest` | Truncated/malformed/tampered HMAC/`version != 1` journal (verify **no** auto-delete of journal or `app.db.v2bak`); `backupSha256` mismatch halt; crash at `PRE_BACKUP_VERIFIED`, `REKEY_IN_PROGRESS`, `DB_REKEYED_UNCOMMITTED`, `METADATA_PERSISTED`, `CLEANUP_PENDING`; partial `CapacitorStorage` commit retry; journal/DB disagreement halt. |
| **Session Lifecycle & Concurrency** | `NativeVaultSessionConcurrencyTest` | 1. Concurrent `lock()` and backup snapshot.<br>2. Restore (`syncPull`/`import`) while Autofill is requested.<br>3. Stale `BiometricPrompt` callback arriving after `lock()`/`cancel` (`authGeneration` mismatch).<br>4. Activity recreation (session survives config change without handle leak).<br>5. Process death during restore (`app.db.prerestore` recovery).<br>6. Process death during merge (`filesDir/merge/remote.db` sweep + rollback).<br>7. Transaction failure & `ROLLBACK`.<br>8. Database handle invalidation (`withDatabase` rejects after `lock()`).<br>9. Multiple entry points (`MainActivity`, `BackupWorker`, `UnlockAndFillActivity`, `SaveCredentialActivity`, `PasskeyActivity`) serialized via `NativeVaultSession`. |
| **WAL & Backup Safety** | `BackupIntegrityTest` | `wal_checkpoint(TRUNCATE)` `busy != 0` abort (no partial backup); `checkpointed < log` abort; non-empty `app.db-wal` abort; `app.db.snap` size/SHA-256 verification; failed `renameTo` rollback; failed `DETACH` reopen. |
| **WebAuthn Compliance & Interop** | `NativeWebAuthnTest` + `webauthn.test.ts` | Web `https` + `PublicSuffixDatabase` RP ID validation; Android DAL + `apk-key-hash` origin; challenge preservation; `clientDataJSON`; `authenticatorData` (`UP=1, UV=1, BE=0, BS=0`); COSE ES256 key; DER `SHA256withECDSA` verification; `sign_count` increment & `MAX` merge; `deleted_passkeys` tombstone. |
| **Secret Minimization** | `SecretMinimizationTest` | `getEntry()` masks `secret=1` fields; `getSecurityAuditSummary()` returns no raw passwords; `getTotpCode()` returns no raw secret; `listPasskeys()` returns no `private_key_pkcs8`; error rejections contain no SQL/key material. |
| **Native Audit & TOTP** | `NativeTotpTest`, `NativeSecurityAuditTest` | RFC 6238 SHA-1/SHA-256/SHA-512 vectors; duplicate password grouping; HIBP 5-char prefix & suffix matching. |
| **Autofill Regression** | `FieldClassifierTest` + `AutofillSessionTest` | `FieldClassifierTest` 8/8+ passing; `BiometricVaultOpener` serialized via `NativeVaultSession`; domain/package binding. |
