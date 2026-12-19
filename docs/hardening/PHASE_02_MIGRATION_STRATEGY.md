# PHASE 02 — Crash-Safe Migration & Compatibility Strategy (CP-040.1 Revised)

**Checkpoint:** `CP-040.1` (Architecture Safety Revision — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Crash-Safe v2.0 Migration Protocol (P0)

### 1.1 Why Bridge-Split Migration Is Unsafe
SQLCipher `PRAGMA rekey` and Android `SharedPreferences` (`CapacitorStorage` and `MY_SHARED_PREF`) live in **separate storage engines** with no cross-engine two-phase commit. Returning metadata to JS and persisting it via `Preferences.set(...)` after `PRAGMA rekey` creates a fatal crash window: if the process dies after `PRAGMA rekey` but before `Preferences.set`, `app.db` is encrypted with the new random DEK while `vault.salt`/`vault.wrapPw` are lost forever, permanently bricking the vault.

### 1.2 Durable Migration State Machine

All steps execute **natively** inside `NativeVaultSession.migrateFromV2()` under `sessionLock`:

```text
[IDLE]
  | 1. Verify oldPassword opens app.db (SELECT count(*) FROM sqlite_master) & close
  | 2. Copy app.db -> app.db.v2bak + fsync; compute SHA-256
  | 3. Generate new random DEK, salt, kdf, wrapPw = AES-GCM(KEK(oldPassword), DEK)
  | 4. Write journal (tmp + fsync + rename -> migration_v2_journal.json):
  |    state = PRE_BACKUP_VERIFIED (includes backupSha256, targetSalt, targetWrapPw, targetKdf)
  v
[PRE_BACKUP_VERIFIED]
  | 5. Update journal state = REKEY_IN_PROGRESS (tmp + fsync + rename)
  | 6. Open app.db with oldPassword, execute PRAGMA rekey = "x'<newDEK>'", close
  v
[REKEY_IN_PROGRESS]
  | 7. Open app.db with newDEK, verify SELECT count(*) FROM sqlite_master, close
  | 8. Update journal state = DB_REKEYED_UNCOMMITTED
  v
[DB_REKEYED_UNCOMMITTED]
  | 9. Write CapacitorStorage synchronously via editor.commit() (NOT apply()):
  |    vault.salt, vault.wrapPw, vault.kdf, vault.setupDone="1", vault.migratedV2="1"
  | 10. Update journal state = METADATA_PERSISTED
  v
[METADATA_PERSISTED]
  | 11. Delete app.db.v2bak, clear MY_SHARED_PREF via .commit(), set state = CLEANUP_PENDING
  | 12. Open app.db with newDEK into NativeVaultSession (vault is now unlocked)
  | 13. Delete migration_v2_journal.json
  v
[COMPLETED]
```

### 1.3 Journal Format, Location & Integrity Protection
- **Location:** `context.filesDir/migration_v2_journal.json` (private app internal storage, `MODE_PRIVATE`).
- **Format:**
  ```json
  {
    "version": 1,
    "state": "REKEY_IN_PROGRESS",
    "startedAt": 1734595200000,
    "backupPath": "app.db.v2bak",
    "backupSha256": "<hex>",
    "targetSalt": "<b64>",
    "targetWrapPw": "<b64>",
    "targetKdf": "argon2id$m=65536,t=3,p=1"
  }
  ```
- **Security Property:** The journal contains **zero** raw DEK, **zero** KEK, and **zero** plaintext password. `targetWrapPw` is useless without `oldMasterPassword`.
- **Integrity:** Written via `migration_v2_journal.json.tmp` → `FileOutputStream.fd.sync()` → atomic `renameTo`.

### 1.4 Crash Recovery Behavior at Every Transition (`recoverPendingMigration()` on Startup)

| Crash Point (Journal State) | Recovery Action on Next App Launch |
|---|---|
| `PRE_BACKUP_VERIFIED` | `app.db` was not rekeyed yet. Verify `app.db` vs `app.db.v2bak`; delete `app.db.v2bak` and journal. User remains cleanly on v2.0. |
| `REKEY_IN_PROGRESS` | `app.db` may be old, half-rekeyed, or newly rekeyed. Verify `app.db.v2bak` SHA-256; atomically restore `app.db.v2bak` → `app.db` (removing `-wal`/`-shm`/`-journal`), then delete journal. User safely retries v2.0 migration with `oldMasterPassword` still intact. |
| `DB_REKEYED_UNCOMMITTED` | `app.db` is already rekeyed to `newDEK`, and `targetSalt/targetWrapPw/targetKdf` are safely stored in the journal. Promote those values into `CapacitorStorage` using `.commit()`, verify `vault.setupDone == "1"`, then proceed to `CLEANUP_PENDING`. |
| `METADATA_PERSISTED` / `CLEANUP_PENDING` | `CapacitorStorage` is already committed. Finish deleting `app.db.v2bak`, clearing `MY_SHARED_PREF` (`.commit()`), and deleting `migration_v2_journal.json`. |

---

## 2. Backward Compatibility Guarantees

- **v3+ Vaults:** KDF descriptors, `AES/GCM/NoPadding`, `x'<hex>'` SQLCipher key format, and `user_version` 1..5 DDL are 100% unchanged.
- **`.strongbox` Backups & SAF Sync:** ZIP format (`meta.json` + `app.db`) is unchanged.
- **v2.0 Cleanup Fix:** `MY_SHARED_PREF` is cleared via `getSharedPreferences("MY_SHARED_PREF", MODE_PRIVATE).edit().clear().commit()` only in `METADATA_PERSISTED` → `CLEANUP_PENDING`, fixing the existing bug where `VaultService.eraseV2Password()` targeted `CapacitorStorage`.
