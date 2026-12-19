# PHASE 02 — Crash-Safe Migration & Compatibility Strategy (CP-040.2 Final)

**Checkpoint:** `CP-040.2` (Final Architecture Safety Clarifications — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Crash-Safe v2.0 Migration Protocol (P0)

### 1.1 Why Bridge-Split Migration Is Unsafe
SQLCipher `PRAGMA rekey` and Android `SharedPreferences` (`CapacitorStorage` and `MY_SHARED_PREF`) live in **separate storage engines** with no cross-engine two-phase commit. Returning metadata to JS and persisting it via `Preferences.set(...)` after `PRAGMA rekey` creates a fatal crash window: if the process dies after `PRAGMA rekey` but before `Preferences.set`, `app.db` is encrypted with the new random DEK while `vault.salt`/`vault.wrapPw` are lost forever, permanently bricking the vault.

### 1.2 Migration Journal Schema, Versioning & Integrity Protection
- **Location:** `context.filesDir/migration_v2_journal.json` (private app internal storage).
- **Schema (`version = 1`):**
  ```json
  {
    "version": 1,
    "state": "REKEY_IN_PROGRESS",
    "startedAt": 1734595200000,
    "backupPath": "app.db.v2bak",
    "backupSha256": "<64-hex>",
    "targetSalt": "<b64>",
    "targetWrapPw": "<b64>",
    "targetKdf": "argon2id$m=65536,t=3,p=1",
    "hmac": "<b64-hmac-sha256>"
  }
  ```
- **Atomicity vs. Integrity (Explicit Distinction):**
  - Writing via `migration_v2_journal.json.tmp` → `FileOutputStream.fd.sync()` → `renameTo` provides **crash-durability / atomicity**, **not** cryptographic integrity.
  - **Cryptographic Integrity:** The `hmac` field is computed over the canonical string `version|state|startedAt|backupPath|backupSha256|targetSalt|targetWrapPw|targetKdf` using a dedicated non-exportable `AndroidKeyStore` HMAC-SHA256 key (`strongbox_journal_hmac_v1`, `PURPOSE_SIGN | PURPOSE_VERIFY`, no user-auth required so startup recovery can verify before unlock).
  - **Key Ownership:** `NativeVaultSession` owns the journal lifecycle; zero raw DEK, KEK, or plaintext password is ever written to the journal.
- **Allowed State Transitions (Strict Forward DAG):**
  - `PRE_BACKUP_VERIFIED` → `REKEY_IN_PROGRESS` → `DB_REKEYED_UNCOMMITTED` → `METADATA_PERSISTED` → `CLEANUP_PENDING` → `COMPLETED`
  - **Ambiguous / Malformed / Tampered / Unknown Version Handling:** If `migration_v2_journal.json` is truncated, unparseable JSON, has `version != 1`, has an unknown `state`, or fails `hmac` verification, **never delete the journal or `app.db.v2bak` automatically**. Enter read-only recovery hold (`migration_state_ambiguous`), preserve `app.db`, `app.db.v2bak`, `MY_SHARED_PREF`, and the journal, and surface a safe non-destructive recovery prompt.

### 1.3 Enforced 9-Step Migration Ordering

All steps execute natively inside `NativeVaultSession.migrateFromV2(context, oldPassword)` under `sessionLock`:

1. **Verify & Durably Preserve Pre-Migration Backup:** Open `app.db` with `oldPassword` (`SELECT count(*) FROM sqlite_master`), close it, copy `app.db` → `app.db.v2bak` + `fd.sync()`, compute `backupSha256`, verify `app.db.v2bak` opens with `oldPassword` and its SHA-256 matches `backupSha256`. Generate `newDEK`, `targetSalt`, `targetKdf`, `targetWrapPw = AES-GCM(KEK(oldPassword), newDEK)`. Persist journal with `state = PRE_BACKUP_VERIFIED` + `hmac`.
2. **Persist `REKEY_IN_PROGRESS`:** Write updated journal (`state = REKEY_IN_PROGRESS`, `hmac`) via `tmp` + `fsync` + `renameTo`.
3. **Execute SQLCipher Rekey:** Open `app.db` with `oldPassword`, execute `PRAGMA rekey = "x'<newDEK>'"`, close connection.
4. **Open & Verify Database Using New DEK:** Open `app.db` with `newDEK`, execute `SELECT count(*) FROM sqlite_master` (and `PRAGMA integrity_check`), close connection.
5. **Persist `DB_REKEYED_UNCOMMITTED`:** Write updated journal (`state = DB_REKEYED_UNCOMMITTED`, `hmac`) via `tmp` + `fsync` + `renameTo`.
6. **Commit New Metadata Synchronously:** Write `vault.salt`, `vault.wrapPw`, `vault.kdf`, `vault.setupDone = "1"`, `vault.migratedV2 = "1"` to `CapacitorStorage` using `editor.commit()` (must return `true`; never `.apply()`).
7. **Verify Committed Metadata:** Re-read all 5 keys from `CapacitorStorage` and assert exact equality with `targetSalt`, `targetWrapPw`, `targetKdf`, `"1"`, `"1"`. Update journal to `METADATA_PERSISTED`.
8. **Persist Cleanup State:** Write journal (`state = CLEANUP_PENDING`, `hmac`) via `tmp` + `fsync` + `renameTo`.
9. **Remove Old Credentials & Backup:** Only after steps 1–8 succeed, clear `MY_SHARED_PREF` (`edit().clear().commit() == true`), delete `app.db.v2bak`, open `app.db` with `newDEK` into `NativeVaultSession`, and delete `migration_v2_journal.json` (`COMPLETED`).

### 1.4 Failure-State & Recovery Matrix (`recoverPendingMigration()` on Startup)

| Failure Point / Journal State | Recovery Behavior |
|---|---|
| **Write failure at Step 1 (before `PRE_BACKUP_VERIFIED`)** | Clean up partial `app.db.v2bak.tmp`; `app.db` and `MY_SHARED_PREF` untouched. |
| **Crash at `PRE_BACKUP_VERIFIED`** | Verify `app.db.v2bak` SHA-256 against `backupSha256` (if valid and `app.db` matches, delete `app.db.v2bak` & journal). User remains on v2.0. |
| **Crash at `REKEY_IN_PROGRESS` (before/during/after `PRAGMA rekey`)** | **Verify `app.db.v2bak` SHA-256 against `backupSha256` first.** If `backupSha256` matches: atomically restore `app.db.v2bak` → `app.db` (removing `-wal`/`-shm`/`-journal`), verify `app.db` SHA-256, then delete journal. User safely retries v2.0 migration. If `app.db.v2bak` hash mismatches: **halt** (`migration_state_ambiguous`), do NOT delete anything. |
| **Journal & DB disagree at `REKEY_IN_PROGRESS` or `DB_REKEYED_UNCOMMITTED`** | Never guess. At `DB_REKEYED_UNCOMMITTED`, `app.db` was already verified with `newDEK` in Step 4, so promote `targetSalt/targetWrapPw/targetKdf` to `CapacitorStorage` via `.commit()` + read-back verification. If `CapacitorStorage` already has different `vault.wrapPw`, **halt** (`migration_state_ambiguous`) without deleting `app.db.v2bak` or journal. |
| **Partial `CapacitorStorage` commit failure (Step 6–7)** | `editor.commit() == false` or read-back mismatch aborts before Step 8; journal remains `DB_REKEYED_UNCOMMITTED` so next startup retries Step 6–7 idempotently. |
| **Crash at `METADATA_PERSISTED` / `CLEANUP_PENDING`** | Verify `CapacitorStorage` matches journal; then finish `MY_SHARED_PREF` `.clear().commit()`, delete `app.db.v2bak`, and delete journal. |

---

## 2. Backward Compatibility Guarantees

- **v3+ Vaults:** KDF descriptors, `AES/GCM/NoPadding`, `x'<hex>'` SQLCipher key format, and `user_version` 1..5 DDL are 100% unchanged.
- **`.strongbox` Backups & SAF Sync:** ZIP format (`meta.json` + `app.db`) is unchanged.
