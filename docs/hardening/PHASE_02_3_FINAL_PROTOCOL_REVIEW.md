# PHASE 02.3 — Final SQLite Migration & WebAuthn Protocol Review (CP-040.3)

**Checkpoint:** `CP-040.3` (Documentation & Test Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Corrections from `CP-040.2`

1. **SQLCipher Pre-Migration Snapshot Consistency (`P0`):** Replaced raw `open`/`close`/`copy` with a verified snapshot pipeline: `PRAGMA wal_checkpoint(TRUNCATE)` validation → close + `app.db-wal == 0` check → copy + `fd.sync()` to `app.db.v2bak` → reopen `app.db.v2bak` with `oldPassword` + `PRAGMA integrity_check == "ok"` + SHA-256 verification before any `PRAGMA rekey`.
2. **WebAuthn Registration vs. Assertion Data (`P1`):** Explicitly separated Registration `authenticatorData` (`AT=1`, `aaguid`, `credIdLen`, `credentialId`, CBOR `COSE_Key`, `fmt="none"` attestationObject) from Assertion `authenticatorData` (`AT=0`, no `attestedCredentialData`), with independent test vectors for both.
3. **WebAuthn `BE` / `BS` Re-Evaluation (`P1`):** Changed from `BE=0, BS=0` to **`BE=1`** (since `.strongbox` backups and SAF sync make credentials multi-device / backup-eligible) and **`BS=1` when backup/sync is configured / `BS=0` when local-only**, with `MAX(sign_count)` merge and `deleted_passkeys` tombstones.
4. **Binary Challenge Serialization (`P1`):** Enforced strict base64url binary decoding, malformed/empty challenge rejection, canonical unpadded base64url output in `clientDataJSON`, and DER ECDSA verification over `authenticatorData || SHA-256(clientDataJSON)`.
5. **Logical Backup Snapshot Verification (`P1`):** Added mandatory SQLCipher readability, `PRAGMA integrity_check == "ok"`, `PRAGMA user_version`, and `sqlite_master` schema checks on `app.db.snap` (file length + SHA-256 alone are insufficient).
6. **Android Process Coordination (`P1`):** Verified `native/AndroidManifest.xml` has zero `android:process` declarations; all components share one process and coordinate via `NativeVaultSession.sessionLock`.

---

## 2. Android Process Coordination Assumptions

- Verified in `native/AndroidManifest.xml`: `MainActivity`, `UnlockAndFillActivity`, `SaveCredentialActivity`, `PasskeyActivity`, `StrongboxAutofillService`, `StrongboxCredentialProviderService`, `DiagnosticsReceiver`, and `BackupWorker` all run in the default `com.strongbox.vault` process.
- Guardrail: Adding `android:process` to any component in the future is prohibited unless cross-process `FileLock` + Binder/ContentProvider coordination is implemented.

---

## 3. Final Implementation Acceptance Criteria (`CP-041`)

`CP-041` is ready for approval and will be verified against:
1. All static boundary checks (zero `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `execute`, `query`, `listSecretFieldsForAudit`, `android:process`).
2. `npm run typecheck`, `npm test`, `./gradlew testDebugUnitTest`, `./gradlew testReleaseUnitTest`, `./gradlew assembleDebug`, `./gradlew bundleRelease`.
3. All new Kotlin unit tests (`MigrationRecoveryTest`, `BackupIntegrityTest`, `NativeVaultSessionConcurrencyTest`, `NativeWebAuthnTest`, `SecretMinimizationTest`, `NativeTotpTest`, `NativeSecurityAuditTest`, `FieldClassifierTest`).
4. Full backward compatibility with existing v3+ vaults, v2.0 vaults, recovery keys, biometric unlock, and `.strongbox` backups.
