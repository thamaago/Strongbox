# PHASE 02.1 — Cryptographic Architecture Safety Review (CP-040.1)

**Checkpoint:** `CP-040.1` (Architecture Safety Revision — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Revision Change Log

| Area | Revision Made Across PHASE 02 Docs | Priority |
|---|---|---|
| **Crash-Safe v2 Migration** | Added durable `migration_v2_journal.json` state machine (`PRE_BACKUP_VERIFIED` → `REKEY_IN_PROGRESS` → `DB_REKEYED_UNCOMMITTED` → `METADATA_PERSISTED` → `CLEANUP_PENDING` → `COMPLETED`), pre-rekey `app.db.v2bak`, synchronous `SharedPreferences.commit()`, and startup `recoverPendingMigration()`. | **P0** |
| **Native Session Lifecycle** | Elevated `NativeVaultSession` to `Application`-scoped singleton guarded by a single `ReentrantLock` (`sessionLock`), added `authGeneration` counter to reject stale `BiometricPrompt` callbacks, and unified `BiometricVaultOpener` (Autofill) onto `NativeVaultSession`. | **P0** |
| **Secret Minimization** | Removed `listSecretFieldsForAudit()` and `findEntriesForSource()` from JS bridge; moved duplicate-password detection, HIBP k-anonymity hashing, and RFC 6238 TOTP generation to native Kotlin; masked `getEntry()` secrets by default; added native `copyFieldToClipboard` (`EXTRA_IS_SENSITIVE`). | **P1** |
| **Backup & Sync Integrity** | Added `PRAGMA wal_checkpoint(TRUNCATE)` `(busy, log, checkpointed)` validation, `sessionLock`-coordinated snapshot copying, `app.db.prerestore` atomic rollback, forced DB close+reopen on failed `DETACH`, and startup temp-file sweep. | **P1** |
| **Passkey Architecture** | Evaluated Android Keystore non-exportable P-256 vs SQLCipher PKCS#8; selected SQLCipher PKCS#8 (to preserve user-owned backup & SAF sync) **paired with** moving WebAuthn keygen/signing into native Kotlin (`NativeWebAuthn`) so `private_key_pkcs8` never enters WebView. | **P1** |
| **Test Strategy** | Added migration crash-injection, session concurrency, backup interruption, WebAuthn validation, secret leakage, Autofill session, and native audit/TOTP test suites. | **P1** |

---

## 2. Key Architectural Decisions

1. **Application-Scoped `NativeVaultSession`:** Surviving `Activity` recreation without leaking handles while locking on background/process death.
2. **Synchronous `.commit()` + Pre-Rekey Journal:** Prevents split-brain vault bricking between SQLCipher `PRAGMA rekey` and `CapacitorStorage`.
3. **Zero Bulk Secret / Key Material in WebView:** `AuditScreen`, TOTP display, Autofill, and Passkey signing no longer pull raw secrets or private keys into JS.
4. **Portable Passkeys Over Hardware-Locked Keys:** Preserves `.strongbox` backup/restore and SAF multi-device sync while closing the WebView exposure gap.

---

## 3. Unresolved Risks

1. **`sqlcipher-android:4.7.2` Key Overload:** Needs compile-time verification in `CP-041` whether `SQLiteDatabase.openOrCreateDatabase` accepts `byte[]` or requires a transient `String` (which cannot be deterministically zeroized in JVM).
2. **Plaintext CSV Export & Explicit Reveal:** When the user explicitly taps "Reveal" in `EntryEditor` or exports plaintext CSV, that specific secret must still cross the bridge.
3. **Physical Device Validation:** Autofill (`StrongboxAutofillService`), Credential Manager (`PasskeyActivity` on Android 14+), and two-device SAF sync still require physical-device verification in Phases 3–5.

---

## 4. Implementation Acceptance Criteria for `CP-041`

Implementation (`CP-041`) may proceed once approved, and is complete only when:
1. All static boundary checks pass (zero `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `execute`, `query`, `listSecretFieldsForAudit`).
2. `npm run typecheck`, `npm test`, `./gradlew testDebugUnitTest`, `./gradlew testReleaseUnitTest`, `./gradlew assembleDebug`, and `./gradlew bundleRelease` all pass.
3. All new Kotlin unit tests (`MigrationRecoveryTest`, `NativeVaultSessionConcurrencyTest`, `BackupIntegrityTest`, `NativeWebAuthnTest`, `SecretMinimizationTest`, `NativeTotpTest`, `FieldClassifierTest`) pass.
4. Existing v3+ vaults, v2.0 migration, recovery keys, biometric unlock, and `.strongbox` backups remain 100% compatible.
