# CP-041.3 — Crash-Safe Migration, Verified Backup & Atomic Restore Report

**Checkpoint:** `CP-041.3`  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`  
**Commit Message:** `feat(security): CP-041.3 implement crash-safe migration and verified backup`

---

## 1. Initial Audit Findings (Pre-Implementation)

- `NativeVaultSession.flushWal()` ignored the return value of `PRAGMA wal_checkpoint(TRUNCATE)`.
- `NativeVaultSession.rekeyFromV2()` executed `PRAGMA rekey` directly without a pre-migration verified backup, journal, or HMAC integrity check.
- `VaultCryptoPlugin.migrateFromV2()` returned metadata to JS for asynchronous `Preferences.set(...)`, creating a fatal crash window between SQLCipher rekey and metadata persistence.
- `LocalBackupPlugin.writeBackupZip()` copied `app.db` directly without holding `sessionLock`, validating WAL checkpoint, checking `PRAGMA integrity_check`, or validating schema version/tables.
- `LocalBackupPlugin.applyBackupZip()` did not check `meta.version == 1`, did not keep `app.db.prerestore` rollback, did not delete sidecars (`-wal`/`-shm`/`-journal`), and used `.apply()` instead of `.commit()`.
- `LocalBackupPlugin.stageRemoteDb()` did not validate `meta.json` `sha256` against extracted `remote.db`.
- `StrongboxApp.onCreate()` did not execute pending migration recovery or stale temp-file sweep.
- `scripts/apply-native.mjs` did not copy `native/androidTest` sources.

---

## 2. Migration State Machine & Journal Integrity Design

Implemented in `MigrationJournal.kt`, `MigrationCoordinator.kt`, and wired via `NativeVaultSession.migrateFromV2Safe()` and `StrongboxApp.onCreate()`:

- **States (Strict Forward DAG):** `PRE_BACKUP_VERIFIED` → `REKEY_IN_PROGRESS` → `DB_REKEYED_UNCOMMITTED` → `METADATA_PERSISTED` → `CLEANUP_PENDING` → `COMPLETED`.
- **Integrity Protection:**
  - Atomicity/durability: `migration_v2_journal.json.tmp` → `flush()` → `fd.sync()` → `renameTo()`.
  - Cryptographic integrity: HMAC-SHA256 using non-exportable `AndroidKeyStore` key `strongbox_journal_hmac_v1` (constant-time `MessageDigest.isEqual`).
  - Strict pure-Kotlin JSON serializer/parser (no dependency on Android stub `org.json.JSONObject`).
  - Zero DEK, KEK, or plaintext password written to the journal.
  - Truncated, malformed, unknown-version, unknown-state, or invalid-HMAC journals enter `RecoveryOutcome.HoldAmbiguous(...)` **without deleting the journal or `app.db.v2bak`**.
- **Enforced Ordering:**
  1. Checkpoint WAL (`busy == 0 && (log == 0 || checkpointed == log)`), verify `app.db-wal` empty, copy `app.db` → `app.db.v2bak` with `fd.sync()`, open `app.db.v2bak` with old password and verify `PRAGMA integrity_check == "ok"`, compute `backupSha256`, persist `PRE_BACKUP_VERIFIED`.
  2. Persist `REKEY_IN_PROGRESS`.
  3. Execute `PRAGMA rekey` to new DEK.
  4. Reopen `app.db` with new DEK and verify `PRAGMA integrity_check == "ok"`.
  5. Persist `DB_REKEYED_UNCOMMITTED`.
  6. Synchronously commit `vault.salt`, `vault.wrapPw`, `vault.kdf`, `vault.setupDone="1"`, `vault.migratedV2="1"` via `SharedPreferences.Editor.commit()`.
  7. Verify read-back equality of all 5 keys → persist `METADATA_PERSISTED`.
  8. Persist `CLEANUP_PENDING`.
  9. Synchronously clear `MY_SHARED_PREF` (`.clear().commit()`), delete `app.db.v2bak`, delete journal.

---

## 3. Verified Backup & Atomic Restore Sequence

- **WAL-Safe Verified Backup (`NativeVaultSession.createVerifiedSnapshot` + `LocalBackupPlugin.writeBackupZip`):**
  1. Holds `sessionLock`.
  2. Executes `PRAGMA wal_checkpoint(TRUNCATE)` and validates `(busy, log, checkpointed)` (up to 3 retries; aborts on busy/incomplete).
  3. Verifies `app.db-wal` is absent or `0` bytes.
  4. Copies `app.db` → `app.db.snap` via temp + `fd.sync()` + rename.
  5. If unlocked, opens `app.db.snap` with `unlockedDek`, verifies `PRAGMA integrity_check == "ok"`, `user_version >= 5`, and required tables (`groups`, `entries`, `fields`, `passkeys`).
  6. Checks size `>= 4096` bytes, computes SHA-256, writes `meta.json` (`version = 1`) + `app.db` to ZIP, and deletes `app.db.snap` in `finally`.
- **Atomic Restore (`LocalBackupPlugin.applyBackupZip` + `NativeVaultSession.replaceDatabaseWithAtomicRollback`):**
  1. Streams `app.db` to `app.db.import` with `fd.sync()` and streaming SHA-256.
  2. Validates size `>= 4096`, `meta.json` present, `version == 1`, and SHA-256 matches `meta.sha256`.
  3. Under `sessionLock`, closes active session, increments `authGeneration`, zeroes `unlockedDek`, saves `app.db.prerestore` with `fd.sync()`.
  4. Removes `-wal`/`-shm`/`-journal` sidecars, atomically replaces `app.db`, synchronously commits metadata via `.commit()` (and removes `vault.wrapBio`).
  5. Rolls back from `app.db.prerestore` on any failure; deletes `app.db.prerestore` only after success.
- **Safe `stageRemoteDb`:** Writes to `remote.db.tmp` with `fd.sync()`, validates `meta.version == 1` and SHA-256, then atomically renames to `remote.db`.
- **Stale Temp Sweep (`BackupVerifier.sweepStaleTempFiles`):** Removes leftover `*.import`, `*.tmp`, `*.prerestore`, `*.snap`, and `filesDir/merge/remote.db` on startup while **preserving** `app.db.v2bak` and `migration_v2_journal.json`.

---

## 4. Changed-File Inventory

| File | Change |
|---|---|
| `native/java/com/strongbox/vault/MigrationJournal.kt` | **Added.** Versioned journal, strict pure-Kotlin JSON, Keystore HMAC-SHA256, atomic persistence. |
| `native/java/com/strongbox/vault/BackupVerifier.kt` | **Added.** WAL checkpoint validation, sidecar check, atomic synced copy, SHA-256, safe temp sweep. |
| `native/java/com/strongbox/vault/MigrationCoordinator.kt` | **Added.** 9-step crash-safe v2 migration state machine & deterministic recovery. |
| `native/java/com/strongbox/vault/NativeVaultSession.kt` | **Modified.** Added `migrateFromV2Safe`, `recoverPendingMigrationIfNeeded`, `createVerifiedSnapshot`, `replaceDatabaseWithAtomicRollback`. |
| `native/java/com/strongbox/vault/VaultCryptoPlugin.kt` | **Modified.** Routed `migrateFromV2` to `NativeVaultSession.migrateFromV2Safe`. |
| `native/java/com/strongbox/vault/LocalBackupPlugin.kt` | **Modified.** Verified snapshots, `meta.version` + SHA-256 checks, atomic rollback restore, hardened `stageRemoteDb`. |
| `native/java/com/strongbox/vault/StrongboxApp.kt` | **Modified.** Added startup `recoverPendingMigrationIfNeeded` and `sweepStaleTempFiles`. |
| `src/services/VaultService.ts` | **Modified.** Removed async JS metadata write / `eraseV2Password` after native `migrateFromV2`. |
| `scripts/apply-native.mjs` | **Modified.** Copies `native/androidTest` into `android/app/src/androidTest/kotlin`. |
| `native/strongbox.gradle` | **Modified.** Registered `androidTest.kotlin.srcDirs += 'src/androidTest/kotlin'`. |
| `native/test/com/strongbox/vault/MigrationRecoveryTest.kt` | **Added.** 7 JVM failure-injection tests across migration transitions and journal HMAC/corruption. |
| `native/test/com/strongbox/vault/BackupIntegrityTest.kt` | **Added.** 5 JVM tests for WAL checkpoint, sidecars, snapshot schema/integrity, meta/SHA, safe temp sweep. |
| `native/androidTest/com/strongbox/vault/SqlCipherBackupAndMigrationAndroidTest.kt` | **Added.** 2 real SQLCipher instrumentation tests (compiled via `compileDebugAndroidTestKotlin`). |
| `docs/hardening/PHASE_02_CP041_3_REPORT.md` | **Added.** This report. |

---

## 5. Test & Build Results (Actual Counts)

| Check | Status | Actual Result |
|---|---|---|
| `npm run typecheck` | **PASS** | 0 errors |
| `npm test` (`vitest run`) | **PASS** | 10 test files, **135 passed**, 1 skipped (`importXml.test.ts`), 0 failed |
| `npm run build` | **PASS** | `dist/` built cleanly |
| `npx cap sync android && node scripts/apply-native.mjs` | **PASS** | Synced cleanly (incl. `androidTest`) |
| `./gradlew testDebugUnitTest --no-daemon` | **PASS** | **40/40 passed** (0 skipped): `BackupIntegrityTest` 5/5, `ClipboardClearPolicyTest` 1/1, `FieldClassifierTest` 8/8, `MergePathValidationTest` 1/1, `MigrationRecoveryTest` 7/7, `NativeSecurityAuditTest` 2/2, `NativeTotpTest` 5/5, `NativeVaultSessionConcurrencyTest` 4/4, `VaultDaoTest` 6/6, `ExampleUnitTest` 1/1 |
| `./gradlew testReleaseUnitTest --no-daemon` | **PASS** | **40/40 passed** (0 skipped): exact same 10 suites |
| `./gradlew compileDebugAndroidTestKotlin --no-daemon` | **PASS** | `SqlCipherBackupAndMigrationAndroidTest.kt` compiled cleanly |
| Android instrumentation execution (`connectedDebugAndroidTest`) | **NOT RUN** | No Android emulator/device attached (`adb devices` empty) |
| `./gradlew assembleDebug --no-daemon` | **PASS** | `app-debug.apk` built cleanly |
| `./gradlew bundleRelease --no-daemon` | **PASS (unsigned)** | `app-release.aab` built cleanly (unsigned local build) |
| GitHub Actions (remote) | **NOT VERIFIED** | Branch not pushed |

---

## 6. Remaining Risks & Rollback Procedure

- **Remaining Risks:**
  1. `SqlCipherBackupAndMigrationAndroidTest.kt` compiled cleanly but has **not** been executed on a real device/emulator.
  2. Locked-state `createVerifiedSnapshot()` cannot run `PRAGMA integrity_check` without `unlockedDek`; it verifies WAL sidecar cleanliness, file size, and SHA-256.
  3. CP-041.4 (native HIBP k-anonymity hash-prefix preparation & suffix matching) has not started.
- **Rollback Procedure:** Revert the CP-041.3 commit (`git revert <commit-sha>`) on `hardening/pre-release-recovery` and re-run `npx cap sync android && node scripts/apply-native.mjs`.
