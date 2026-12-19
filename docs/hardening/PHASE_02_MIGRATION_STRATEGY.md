# PHASE 02 — Migration & Backward Compatibility Strategy (CP-040)

**Checkpoint:** `CP-040` (Design Only — No Code Modified)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Backward Compatibility Guarantees

The boundary refactor **must not** break any existing user vault, backup, or recovery flow:

| Artifact / Mechanism | Compatibility Requirement | How Preserved |
|---|---|---|
| **Existing v3+ `app.db`** | Must open with the exact same 256-bit DEK (`x'<hex>'`). | `VaultCryptoPlugin` KDF (`argon2id$...` / `pbkdf2-sha256$...`), `AES/GCM/NoPadding`, and `x'<hex>'` SQLCipher raw key format are **unchanged**. |
| **Database Schema (`user_version` 1..5)** | No schema change. | `ensureSchema(db)` moves verbatim from `src/services/db.ts` to Kotlin `VaultSchema.kt` with identical DDL, indices, `PRAGMA foreign_keys = ON`, and per-version `BEGIN IMMEDIATE` ... `COMMIT` transactions. |
| **Existing `CapacitorStorage` Prefs** | `vault.salt`, `vault.wrapPw`, `vault.kdf`, `vault.wrapBio`, `vault.recSalt`, `vault.recWrap`, `vault.recKdf` remain valid. | `VaultService.ts` continues storing/reading these non-secret wrapped blobs in `Preferences`. |
| **Recovery Keys** | Existing 32-char Crockford Base32 recovery keys (`XXXX-XXXX-...`) must continue to unlock. | `normalizeRecovery()` + `deriveKek()` + `aesGcmDecrypt()` logic is unchanged; `unlockWithRecovery` opens `app.db` inside `NativeVaultSession`. |
| **Biometric Unlock** | Existing `strongbox_dek_bio_v1` Keystore key + `vault.wrapBio` must continue to unlock. | `VaultCryptoPlugin` and `BiometricVaultOpener` use the same alias and `AES/GCM/NoPadding` format. |
| **`.strongbox` Backups & SAF Sync** | Existing `.strongbox` ZIPs (`meta.json` + `app.db`) must remain restorable and mergeable. | `LocalBackupPlugin.writeBackupZip` and `applyBackupZip` format is unchanged. |
| **v2.0 Vaults (`MY_SHARED_PREF`)** | Must migrate safely to random DEK without losing entries. | `NativeVaultSession.migrateFromV2()` opens `app.db` with `oldMasterPassword`, runs `PRAGMA rekey`, verifies the rekeyed DB opens with the new DEK, and **properly clears `MY_SHARED_PREF`** (fixing the existing bug where `VaultService.eraseV2Password()` targeted `CapacitorStorage` instead of `MY_SHARED_PREF`). |

---

## 2. Failure Scenarios & Recovery Behavior

| Failure Scenario | Risk | Mitigation |
|---|---|---|
| **Crash during `migrateFromV2` before `Preferences` saved** | `app.db` rekeyed to new DEK, but `wrapPw`/`salt` not persisted yet. | Persist `vault.salt`, `vault.wrapPw`, `vault.kdf`, `vault.setupDone` **before** deleting `MY_SHARED_PREF.password` (or write prefs atomically in native `CapacitorStorage` inside `migrateFromV2` before returning, or keep `MY_SHARED_PREF` clear as final step after `Preferences.set` succeeds). |
| **Crash during `ensureSchema` migration `v..v+1`** | Partial DDL leaves DB unusable. | Each migration step runs inside `BEGIN IMMEDIATE` ... `PRAGMA user_version = v+1` ... `COMMIT` with `ROLLBACK` on exception. |
| **Auto-lock fires while `saveEntry` or `mergeRemoteVault` is running** | DB closed mid-transaction → SQLite crash or partial write. | `NativeVaultSession.lock` (`ReentrantLock`) serializes `lock()` against all DB/merge calls; `lock()` waits for the active transaction to finish cleanly, then closes DB and zeroizes DEK. |
| **`mergeRemoteVault()` fails mid-way** | Corrupted local DB or leftover `remote.db`. | All merge writes run in `BEGIN IMMEDIATE` ... `COMMIT` with `ROLLBACK` on error; `finally` always runs `DETACH DATABASE remote` and deletes `filesDir/merge/remote.db`. |
| **Wrong password / recovery key** | `unlockedDek` overwritten or leaked. | `NativeVaultSession` only assigns `unlockedDek` and replaces `db` **after** `aesGcmDecrypt` AND `openDbInternal` succeed; failures leave existing state untouched and return fixed error code. |
| **Restore from `.strongbox` while DB open** | Native `SIGABRT` if `app.db` overwritten while open. | `VaultService.restoreFromSync()` calls `VaultCrypto.lock()` before `LocalBackup.syncPull()`; `LocalBackupPlugin.applyBackupZip` stages into `app.db.import`, verifies SHA-256, then atomically replaces `app.db`. |

---

## 3. Staged Implementation Order (CP-041)

1. **Stage 1 — `NativeVaultSession` + `VaultSchema`:** Create `NativeVaultSession.kt` and `VaultSchema.kt` (owning `unlockedDek`, `SQLiteDatabase`, `ReentrantLock`, pragmas, v1..v5 migrations). Unit test schema & session lock lifecycle.
2. **Stage 2 — `VaultDao` + `NativeMergeEngine`:** Implement structured, parameterized DAO methods and native `mergeRemoteVault()` transaction. Unit test CRUD, tombstones, and merge conflicts.
3. **Stage 3 — `VaultDbPlugin` + `VaultCryptoPlugin` Refactor:** Wire `VaultCryptoPlugin` to `NativeVaultSession` (drop `sqlcipherKeyHex` / `rekeyToHex`), replace `SqlCipherPlugin` generic `execute`/`query`/`open`/`rekey` with `VaultDbPlugin` narrow methods (and update `MainActivity.kt` plugin registration if needed).
4. **Stage 4 — `LocalBackupPlugin` & `BiometricVaultOpener` Alignment:** Call `NativeVaultSession.flushIfOpen()` before backup writes; ensure `applyBackupZip` requires locked session.
5. **Stage 5 — TypeScript Layer (`VaultService.ts`, `VaultRepository.ts`, `mergeSync.ts`, `passkeyRepository.ts`, `db.ts`):** Update TS services to call the narrow `VaultDb` / `VaultCrypto` APIs; remove `sqlcipherKeyHex`, `openKeyHex`, and generic SQL calls.
6. **Stage 6 — Verification:** Run `tsc --noEmit`, Vitest, Kotlin unit tests, Gradle `testDebugUnitTest` + `testReleaseUnitTest` + `assembleDebug` + `bundleRelease`, and static grep checks.
