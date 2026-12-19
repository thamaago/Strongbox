# PHASE 02 — Crash-Safe Migration & Compatibility Strategy (CP-040.3 Final)

**Checkpoint:** `CP-040.3` (Final SQLite Migration & WebAuthn Protocol Corrections — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Crash-Safe v2.0 Migration Protocol (P0)

### 1.1 SQLCipher Pre-Migration Consistent Snapshot Procedure
Copying `app.db` after `open` and `close` alone does **not** prove all committed WAL transactions were checkpointed. Before any `PRAGMA rekey` runs, `NativeVaultSession.migrateFromV2(context, oldPassword)` under `sessionLock` MUST:
1. Open `app.db` with `oldPassword` and verify `SELECT count(*) FROM sqlite_master`.
2. Execute `PRAGMA wal_checkpoint(TRUNCATE)` and validate all 3 columns: `busy == 0 && (log == 0 || checkpointed == log)`. If busy persists after 3 short retries, abort cleanly (`migration_checkpoint_busy`) without modifying `app.db`.
3. Close `app.db`, verify `app.db-wal` is absent or `0` bytes (abort if `> 0` bytes).
4. Copy `app.db` → `app.db.v2bak.tmp` with `fd.sync()` and atomically rename to `app.db.v2bak`.
5. **Open `app.db.v2bak` with `oldPassword`**, execute `PRAGMA integrity_check` (must equal `"ok"`) and `SELECT count(*) FROM entries` / `sqlite_master` check, then close `app.db.v2bak`.
6. Compute `backupSha256` of `app.db.v2bak` and write `migration_v2_journal.json` (`state = PRE_BACKUP_VERIFIED` + Keystore HMAC).
7. **Never execute `PRAGMA rekey`** until steps 1–6 succeed. On any failure in steps 1–6, delete `app.db.v2bak.tmp`/`app.db.v2bak`, abort migration, and leave `app.db` and `MY_SHARED_PREF` untouched.

### 1.2 Migration Journal Schema, Versioning & Integrity Protection
- **Location:** `context.filesDir/migration_v2_journal.json`
- **Schema (`version = 1`):** `version`, `state`, `startedAt`, `backupPath`, `backupSha256`, `targetSalt`, `targetWrapPw`, `targetKdf`, `hmac`.
- **Atomicity vs. Integrity:** `tmp` + `fd.sync()` + `renameTo` provides crash-durability; `hmac` (HMAC-SHA256 via `AndroidKeyStore` key `strongbox_journal_hmac_v1`) provides cryptographic integrity.
- **Ambiguous / Malformed / Tampered / Unknown Version:** Never auto-delete journal or `app.db.v2bak`. Enter read-only recovery hold (`migration_state_ambiguous`).

### 1.3 Enforced 9-Step Migration Ordering
1. Verify & durably preserve `app.db.v2bak` (Section 1.1) → persist `PRE_BACKUP_VERIFIED`.
2. Persist `REKEY_IN_PROGRESS`.
3. Open `app.db` with `oldPassword`, execute `PRAGMA rekey = "x'<newDEK>'"`, close.
4. Open `app.db` with `newDEK`, verify `SELECT count(*) FROM sqlite_master` and `PRAGMA integrity_check == "ok"`, close.
5. Persist `DB_REKEYED_UNCOMMITTED`.
6. Commit `vault.salt`, `vault.wrapPw`, `vault.kdf`, `vault.setupDone="1"`, `vault.migratedV2="1"` to `CapacitorStorage` via `editor.commit() == true`.
7. Re-read all 5 keys from `CapacitorStorage` and assert exact match → persist `METADATA_PERSISTED`.
8. Persist `CLEANUP_PENDING`.
9. Clear `MY_SHARED_PREF` (`.clear().commit()`), delete `app.db.v2bak`, open `app.db` with `newDEK` into `NativeVaultSession`, delete journal (`COMPLETED`).

### 1.4 Crash Recovery (`recoverPendingMigration()` on Startup)
- `PRE_BACKUP_VERIFIED`: Verify `app.db.v2bak` hash; clean up `app.db.v2bak` & journal; user remains on v2.0.
- `REKEY_IN_PROGRESS`: Verify `app.db.v2bak` `backupSha256` first; if valid, atomically restore `app.db.v2bak` → `app.db` (removing sidecars) and delete journal. If hash mismatches, halt (`migration_state_ambiguous`).
- `DB_REKEYED_UNCOMMITTED`: Promote `targetSalt`/`targetWrapPw`/`targetKdf` to `CapacitorStorage` via `.commit()` + read-back verification (halt if conflicting `vault.wrapPw` already exists), then proceed to `CLEANUP_PENDING`.
- `METADATA_PERSISTED` / `CLEANUP_PENDING`: Verify `CapacitorStorage` matches journal, then complete `MY_SHARED_PREF` clear, `app.db.v2bak` delete, and journal delete.
