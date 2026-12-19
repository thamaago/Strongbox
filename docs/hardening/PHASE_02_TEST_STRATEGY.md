# PHASE 02 — Regression & Verification Test Strategy (CP-040.3 Final)

**Checkpoint:** `CP-040.3` (Final SQLite Migration & WebAuthn Protocol Corrections — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Expanded Test Matrix

| Category | Test Suite / Target | Required Scenarios & Vectors |
|---|---|---|
| **Static Boundary Checks** | `rg` / CI check | Zero `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `listSecretFieldsForAudit`, `SqlCipher.execute`, `SqlCipher.query`; zero `android:process` in `AndroidManifest.xml`. |
| **Pre-Migration Snapshot & Crash Recovery** | `MigrationRecoveryTest` | `wal_checkpoint(TRUNCATE)` before `app.db.v2bak` copy; `app.db.v2bak` open with `oldPassword` + `PRAGMA integrity_check == "ok"`; abort on `busy != 0` or `integrity_check != "ok"`; truncated/malformed/tampered HMAC/`version != 1` journal hold; crash at every state (`PRE_BACKUP_VERIFIED`..`CLEANUP_PENDING`). |
| **Backup Snapshot Logical Verification** | `BackupIntegrityTest` | `app.db.snap` opened with `unlockedDek` + `PRAGMA integrity_check == "ok"` + `PRAGMA user_version` + `sqlite_master` tables check; `wal_checkpoint(TRUNCATE)` `busy != 0` / `app.db-wal > 0` abort; failed `renameTo` rollback; failed `DETACH` reopen. |
| **Session Lifecycle & Concurrency** | `NativeVaultSessionConcurrencyTest` | Concurrent `lock()` & backup; restore while Autofill requested; stale `BiometricPrompt` `authGeneration`; Activity recreation; process death during restore/merge; transaction rollback; handle invalidation; all entry points (`MainActivity`, `BackupWorker`, `UnlockAndFillActivity`, `SaveCredentialActivity`, `PasskeyActivity`) serialized via `NativeVaultSession`. |
| **WebAuthn Registration & Assertion Vectors** | `NativeWebAuthnTest` | **Registration vector:** `flags` has `UP|UV|AT|BE` (`AT=1`), `signCount=0`, 16B `aaguid`, `credIdLen`, CBOR `COSE_Key` EC2 ES256, `fmt="none"` attestationObject.<br>**Assertion vector:** `flags` has `UP|UV|BE` (`AT=0`), no `attestedCredentialData`, incremented `signCount`, DER `SHA256withECDSA` verified over `authenticatorData \|\| SHA-256(clientDataJSON)`.<br>**Challenge vectors:** unpadded base64url, padded base64url input → canonical unpadded output, malformed/empty challenge rejection.<br>**BE/BS:** `BE=1` always; `BS=1` iff backup/sync configured. |
| **Secret Minimization & Native Audit/TOTP** | `SecretMinimizationTest`, `NativeTotpTest`, `NativeSecurityAuditTest` | Masked `getEntry()`, no raw passwords in audit, RFC 6238 TOTP vectors, HIBP 5-char prefix only, `FieldClassifierTest` 8/8+. |
