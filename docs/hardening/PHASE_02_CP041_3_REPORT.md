# CP-041.3 — Crash-Safe Migration, Verified Backup & Atomic Restore Report

**Checkpoint:** `CP-041.3` + `CP-041.3 Remediation`  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`  
**Remediation Commit Message:** `fix(security): make restore recovery crash-safe and preserve rollback state`

---

## 1. Restore Journal Schema & State Machine (`RestoreJournal.kt`)

- **Location:** `context.filesDir/restore_journal.json` (`version = 1`).
- **States (Strict Forward DAG):**
  `RESTORE_STAGED` → `PRE_RESTORE_BACKUP_VERIFIED` → `RESTORE_REPLACEMENT_STARTED` → `RESTORE_REPLACED` → `RESTORE_VERIFICATION_PASSED` → `RESTORE_COMPLETED`.
- **Integrity Protection:**
  - Atomic write: `restore_journal.json.tmp` → `flush()` → `fd.sync()` → `renameTo()`.
  - Cryptographic integrity: HMAC-SHA256 using non-exportable `AndroidKeyStore` key `strongbox_restore_journal_hmac_v1` (constant-time `MessageDigest.isEqual`).
  - Strict pure-Kotlin flat-JSON serializer/parser.
  - Zero raw DEK, KEK, or plaintext password stored in the journal.
  - Malformed, empty, unknown-version, unknown-state, or invalid-HMAC journals return `LoadResult.Ambiguous` and enter `RecoveryOutcome.HoldAmbiguous` **without deleting the journal, `app.db.prerestore`, or `app.db.import`**.

---

## 2. Database & Metadata Rollback Protocol (`RestoreCoordinator.kt`)

1. Captures full pre-restore metadata snapshot (`salt`, `wrapPw`, `kdf`, `wrapBio`, `setupDone`, `migratedV2`) and `preRestoreSha256` before mutating `app.db` or `CapacitorStorage`.
2. Persists `RESTORE_STAGED`, copies `app.db` → `app.db.prerestore` (`fd.sync()`), verifies SHA-256, persists `PRE_RESTORE_BACKUP_VERIFIED`.
3. Persists `RESTORE_REPLACEMENT_STARTED` before deleting sidecars and replacing `app.db`.
4. Atomically replaces `app.db`, verifies `sha256(app.db) == stagedSha256`, persists `RESTORE_REPLACED`.
5. Synchronously commits target metadata (`editor.commit()`, removes `vault.wrapBio`) and verifies read-back equality.
6. Persists `RESTORE_VERIFICATION_PASSED` → `RESTORE_COMPLETED` → deletes `app.db.prerestore`, `app.db.import`, and `restore_journal.json`.
7. **Bug Fixed During Remediation:** Inside `executeRestore`, `catch` blocks now delete `journalFile` and `stagedImportFile` **only if `rollbackInternal()` succeeds**; if rollback fails, all recovery artifacts stay preserved on disk.
8. **Startup Recovery (`recoverPendingRestore()`):**
   - `RESTORE_STAGED` / `PRE_RESTORE_BACKUP_VERIFIED`: verifies `app.db` still matches `preRestoreSha256`, cleans staged files & journal (`RolledBackToOriginal`).
   - `RESTORE_REPLACEMENT_STARTED` / `RESTORE_REPLACED`: verifies `app.db.prerestore` SHA-256, restores **both** `app.db` and pre-restore metadata (including `wrapBio`) via `.commit()`, then cleans artifacts (`RolledBackToOriginal`).
   - `RESTORE_VERIFICATION_PASSED` / `RESTORE_COMPLETED`: validates journal HMAC & schema, verifies `app.db` matches `stagedSha256`, AND verifies target metadata matches committed metadata (`salt`, `wrapPw`, `kdf`, `setupDone="1"`, `migratedV2="1"`). Never rolls back to `preRestoreFile` after `RESTORE_COMPLETED`. If both pass, safely deletes remaining `app.db.prerestore`, `app.db.import`, and `restore_journal.json` (`CompletedForward`) even if `app.db.prerestore` is missing/corrupted from interrupted cleanup. If DB or metadata mismatches, preserves all artifacts and enters `HoldAmbiguous`.
   - HMAC coverage verified: `RestoreJournal.canonicalPayload()` binds `version`, `state`, `startedAt`, `stagedSha256`, `preRestoreExists`, `preRestoreSha256`, `preSalt`, `preWrapPw`, `preKdf`, `preWrapBio`, `preSetupDone`, `preMigratedV2`, `targetSalt`, `targetWrapPw`, and `targetKdf`. Zero plaintext password, DEK, KEK, or raw key material is persisted.
   - Always increments `authGeneration` and keeps `NativeVaultSession` locked.

---

## 3. Cleanup Safety Analysis (`BackupVerifier.sweepStaleTempFiles`)

- Always protects: `app.db`, `app.db.v2bak`, `migration_v2_journal.json`, and `restore_journal.json`.
- Whenever `restore_journal.json` exists **or** `preserveRestoreArtifacts == true`, `app.db.prerestore` and `app.db.import` are explicitly added to `protectedNames` and **never** deleted.
- `StrongboxApp.onCreate()` executes `recoverPendingRestoreIfNeeded()` **before** `sweepStaleTempFiles()` and sets `preserveRestoreArtifacts = true` on `HoldAmbiguous` or exception.

---

## 4. Locked Backup Policy (`NativeVaultSession.createVerifiedSnapshot`)

- Verified backups **require an unlocked `NativeVaultSession`**.
- Locked-state calls immediately throw `VaultLockedException` (`"vault_locked"`), guaranteeing no backup is ever labeled verified without executing `PRAGMA wal_checkpoint(TRUNCATE)`, `app.db-wal == 0`, `PRAGMA integrity_check == "ok"`, and schema verification.

---

## 5. Changed-File Inventory (CP-041.3 Remediation)

| File | Change |
|---|---|
| `native/java/com/strongbox/vault/RestoreJournal.kt` | **Added.** Versioned restore journal with strict pure-Kotlin JSON & Keystore HMAC-SHA256. |
| `native/java/com/strongbox/vault/RestoreCoordinator.kt` | **Added.** Crash-safe DB + metadata restore & rollback state machine. |
| `native/java/com/strongbox/vault/BackupVerifier.kt` | **Modified.** Protects `restore_journal.json`, `app.db.prerestore`, and `app.db.import` during startup sweep. |
| `native/java/com/strongbox/vault/NativeVaultSession.kt` | **Modified.** Enforces unlocked session in `createVerifiedSnapshot()`; wires `RestoreCoordinator` into `replaceDatabaseWithAtomicRollback()` and `recoverPendingRestoreIfNeeded()`. |
| `native/java/com/strongbox/vault/LocalBackupPlugin.kt` | **Modified.** Passes verified `stagedSha256` to `replaceDatabaseWithAtomicRollback()`. |
| `native/java/com/strongbox/vault/StrongboxApp.kt` | **Modified.** Runs `recoverPendingRestoreIfNeeded()` before guarded `sweepStaleTempFiles()`. |
| `native/test/com/strongbox/vault/RestoreRecoveryTest.kt` | **Added.** 8 JVM failure-injection tests exercising real filesystem files, SHA-256, metadata rollback, HMAC tampering, missing snapshot, rollback failure, and sweep protection. |
| `native/test/com/strongbox/vault/BackupIntegrityTest.kt` | **Modified.** Verified sweep preserves `restore_journal.json`, `app.db.prerestore`, and `app.db.import` when restore journal exists. |
| `docs/hardening/PHASE_02_CP041_3_REPORT.md` | **Updated.** Added full CP-041.3 remediation documentation. |

---

## 6. Test & Build Results (Actual Counts)

| Check | Status | Actual Result |
|---|---|---|
| `npm run typecheck` | **PASS** | 0 errors |
| `npm test` (`vitest run`) | **PASS** | 10 test files, **135 passed**, 1 skipped (`importXml.test.ts`), 0 failed |
| `npm run build` | **PASS** | `dist/` built cleanly |
| `npx cap sync android && node scripts/apply-native.mjs` | **PASS** | Synced cleanly (incl. `androidTest`) |
| `./gradlew testDebugUnitTest --no-daemon` | **PASS** | **52/52 passed** (0 skipped): `RestoreRecoveryTest` 12/12, `MigrationRecoveryTest` 7/7, `BackupIntegrityTest` 5/5, `ClipboardClearPolicyTest` 1/1, `FieldClassifierTest` 8/8, `MergePathValidationTest` 1/1, `NativeSecurityAuditTest` 2/2, `NativeTotpTest` 5/5, `NativeVaultSessionConcurrencyTest` 4/4, `VaultDaoTest` 6/6, `ExampleUnitTest` 1/1 |
| `./gradlew testReleaseUnitTest --no-daemon` | **PASS** | **52/52 passed** (0 skipped): exact same 11 suites |
| `./gradlew compileDebugAndroidTestKotlin --no-daemon` | **PASS** | `SqlCipherBackupAndMigrationAndroidTest.kt` compiled cleanly |
| Android instrumentation execution (`connectedDebugAndroidTest`) | **NOT RUN** | No Android emulator/device attached (`adb devices` empty) |
| `./gradlew assembleDebug --no-daemon` | **PASS** | `app-debug.apk` built cleanly |
| `./gradlew bundleRelease --no-daemon` | **PASS (unsigned)** | `app-release.aab` built cleanly (unsigned local build) |
| GitHub Actions (remote) | **NOT VERIFIED** | Branch not pushed |

---

## 7. Remaining Risks

1. Real SQLCipher Android instrumentation tests (`SqlCipherBackupAndMigrationAndroidTest.kt`) compile cleanly but remain **NOT RUN** until an emulator or physical Android device is available.
2. Users cannot run verified backup while locked (`vault_locked`); UI backup workflows already require unlocked state.
3. CP-041.4 (native HIBP k-anonymity hash-prefix preparation & suffix matching) has not started.
