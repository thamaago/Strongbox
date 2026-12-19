# PHASE 02 — Native-Owned Cryptographic & Database Architecture (CP-040)

**Checkpoint:** `CP-040` (Design Only — No Code Modified)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Architectural Principle

**Native Kotlin owns the entire sensitive key lifecycle and SQLCipher database connection.**  
JavaScript/WebView is strictly a presentation and orchestration client that sends user intent (e.g., `unlockWithPassword`, `listEntries`, `saveEntry`, `mergeRemoteVault`) and receives only permitted application data.

---

## 2. Before / After Data-Flow Diagrams

### 2.1 Before (Current Architecture — Key Crosses Bridge)

```text
[JS: VaultService] --(password)--> [VaultCryptoPlugin]
       ^                                   |
       |--- sqlcipherKeyHex (String!) -----|
       |
       +--(sqlcipherKeyHex)------------> [SqlCipherPlugin] (stores openKeyHex: String)
       |                                         |
       +--(arbitrary SQL + params)-------------->+--> SQLCipher app.db
```

### 2.2 After (Target Architecture — Native-Owned Boundary)

```text
[JS: VaultService / VaultRepository]
       |  (narrow structured calls: setupVault, unlockWithPassword,
       |   listEntries, getEntry, saveEntry, mergeRemoteVault, lock)
       v
+-----------------------------------------------------------------------+
| Capacitor Plugins (VaultCryptoPlugin, VaultDbPlugin, LocalBackup)   |
+-----------------------------------------------------------------------+
       |
       v
+-----------------------------------------------------------------------+
| NativeVaultSession (Process Singleton, ReentrantLock-guarded)         |
|  - unlockedDek: ByteArray?  (zeroized on lock/wipe)                   |
|  - db: SQLiteDatabase?      (opened directly with DEK, no JS transit) |
|  - Schema & Migration Manager (v1..v5, PRAGMA foreign_keys = ON)     |
|  - Structured VaultDao (Groups, Entries, Fields, Passkeys, Merge)     |
+-----------------------------------------------------------------------+
       |                              |
       v                              v
[AndroidKeyStore]            [SQLCipher app.db & filesDir/merge/remote.db]
```

---

## 3. Core Native Components

### 3.1 `NativeVaultSession` (Singleton Object)
- **State:**
  - `private val lock = ReentrantLock()` — serializes lock/unlock/DB/backup-flush operations so `lock()` cannot race with an in-flight query or `mergeRemoteVault()`.
  - `@Volatile private var unlockedDek: ByteArray? = null`
  - `private var db: SQLiteDatabase? = null`
- **Key Ownership & Opening DB:**
  - When `setupVault`, `unlockWithPassword`, `unlockWithBiometric`, `unlockWithRecovery`, or `migrateFromV2` succeeds, `NativeVaultSession` retains `dek: ByteArray` and immediately opens `app.db` **in-process** via `openDbInternal(context, dek)` without ever serializing `dek` to a bridge response.
  - `applyLowMemoryPragmas(db)` (`cache_size = -1500`, `mmap_size = 0`, `temp_store = FILE`) and `ensureSchema(db)` (`PRAGMA foreign_keys = ON` + versioned migrations `1..5`) execute inside `openDbInternal` before resolving the Capacitor call.
- **SQLCipher Key Passing:**
  - Verify during `CP-041` whether `net.zetetic.database.sqlcipher.SQLiteDatabase.openOrCreateDatabase(File, byte[], ...)` accepts `byte[]` directly in `sqlcipher-android:4.7.2`.
    - **Preferred:** Pass `ByteArray` key directly (or `CharArray` if supported) and zeroize the temporary array in `finally`.
    - **Fallback (if `sqlcipher-android` requires `String`):** Convert `dek` to transient `CharArray` / `String` only inside `openDbInternal` (never stored in any field like `openKeyHex` and never returned to JS). Acknowledge honestly that JVM `String` cannot be deterministically zeroized.
  - For `ATTACH DATABASE ... AS remote KEY ...` during `mergeRemoteVault()`: `NativeVaultSession` derives the key directly from `unlockedDek` inside the `ReentrantLock` critical section, executes `ATTACH`, runs the entire merge transaction, and `DETACH`es in `finally` — eliminating `openKeyHex` completely.
- **Locking & Cleanup:**
  - `lock()` acquires `lock`, calls `db?.close()`, sets `db = null`, zeroes `unlockedDek` (`Arrays.fill(it, 0)`), and sets `unlockedDek = null`.
  - All `VaultDbPlugin` and sensitive `VaultCryptoPlugin` methods check `requireUnlocked()` under `lock`; if `unlockedDek == null || db?.isOpen != true`, they reject immediately with `"vault_locked"`.

### 3.2 `VaultDao` & `NativeMergeEngine`
- Pure Kotlin data-access layer operating on `SQLiteDatabase`:
  - All queries use parameterized `?` bindings (`rawQuery(sql, args)` / `execSQL(sql, args)`).
  - Table/column names are hardcoded constants in Kotlin — never accepted from JS.
  - `saveEntry` and `deleteGroup` run inside explicit `db.beginTransaction()` / `setTransactionSuccessful()` / `endTransaction()` blocks.
  - `mergeRemoteVault()` executes the entire `mergeRemoteIntoLocal` logic (groups, entries, fields, tombstones, passkeys + `MAX(sign_count)`) in a single native SQLite transaction with `ATTACH` / `DETACH` and staged file cleanup in `finally`.

### 3.3 Native Backup & Sync Safety
- `LocalBackupPlugin.syncPush()` / `export()` / `runAutoLocal()` call `NativeVaultSession.flushIfOpen()` (`PRAGMA wal_checkpoint(TRUNCATE)`) under `NativeVaultSession.lock` before reading `app.db` so backups never capture a half-flushed WAL.
- `LocalBackupPlugin.syncPull()` and `import()` require `NativeVaultSession.lockVault()` first (already enforced by `VaultService.restoreFromSync()`), and `applyBackupZip()` validates ZIP + SHA-256 into `app.db.import` before atomic `renameTo`.

---

## 4. Key Lifecycle Sequence Diagrams

### 4.1 Unlock with Password & Data Read

```text
User -> UI (UnlockScreen): Enter master password
UI -> VaultService: unlockWithPassword(password)
VaultService -> VaultCryptoPlugin: unlockWithPassword({ password, salt, wrapPw, kdf })
VaultCryptoPlugin -> NativeVaultSession: unlockWithPassword(ctx, pwChars, salt, wrapPw, kdf)
  NativeVaultSession: KEK = deriveKek(pwChars, salt, kdf); zero(pwChars)
  NativeVaultSession: DEK = aesGcmDecrypt(KEK, wrapPw); zero(KEK)
  NativeVaultSession: openDbInternal(ctx, DEK) -> ensureSchema(db)
  NativeVaultSession: unlockedDek = DEK
VaultCryptoPlugin --> VaultService: { ok: true }  (NO key material!)
VaultService -> UI: emit(unlocked = true)
UI -> VaultRepository: listEntries()
VaultRepository -> VaultDbPlugin: listEntries({ groupId })
VaultDbPlugin -> NativeVaultSession: requireUnlocked() -> VaultDao.listEntries(db, groupId)
VaultDbPlugin --> VaultRepository: { entries: [...] }
```

### 4.2 Lock & Auto-Lock

```text
[Idle Timer / Background / User Lock] -> VaultService.lock()
VaultService -> VaultCryptoPlugin: lock()
VaultCryptoPlugin -> NativeVaultSession: lock()
  NativeVaultSession: lock.withLock { db?.close(); db = null; zero(unlockedDek); unlockedDek = null }
VaultCryptoPlugin --> VaultService: { locked: true }
```

### 4.3 Flow Coverage Summary

| Flow | Owner | Key / DB Interaction |
|---|---|---|
| **Initial Vault Creation** | `VaultCryptoPlugin.setupVault` → `NativeVaultSession` | Generates DEK, wraps with KEK (`wrapPw`), opens/creates `app.db` + schema natively, returns `{ salt, wrapPw, kdf }` only. |
| **Password / Recovery Unlock** | `VaultCryptoPlugin` → `NativeVaultSession` | Unwraps DEK natively, opens `app.db` + schema natively, returns `{ ok: true }` only. |
| **Biometric Unlock** | `VaultCryptoPlugin` → `BiometricPrompt` → `NativeVaultSession` | Decrypts `wrapBio` via `AndroidKeyStore`, opens `app.db` natively, returns `{ ok: true }`. |
| **CRUD, Search & Listing** | `VaultRepository` → `VaultDbPlugin` → `VaultDao` | Narrow typed methods (`listEntries`, `searchEntries`, `getEntry`, `saveEntry`, `deleteEntry`, `bulkMove`, `bulkDelete`, `listGroups`, etc.). |
| **TOTP Generation** | `src/services/totp.ts` (WebView) | Pure HMAC-SHA1/256/512 on the entry's `totp` field fetched via `getEntry(id)` when user opens an entry. No vault key involved. |
| **Password Generator** | `src/services/passwordGenerator.ts` (WebView) | Pure `crypto.getRandomValues()` in WebView. No vault key or DB involved. |
| **Backup & Restore** | `LocalBackupPlugin` + `NativeVaultSession` | `flushIfOpen()` before ZIP export; `lock()` before `syncPull()`/restore overwrite. |
| **SAF Sync & Merge** | `SyncService` → `VaultDbPlugin.mergeRemoteVault()` | `NativeMergeEngine` stages `remote.db`, `ATTACH`es using `unlockedDek` inside `NativeVaultSession.lock`, merges in 1 transaction, `DETACH`es & deletes staged file. |
| **v2.0 Migration** | `VaultCryptoPlugin.migrateFromV2` → `NativeVaultSession` | Opens `app.db` with `oldMasterPassword`, executes `PRAGMA rekey` to new random DEK, clears `MY_SHARED_PREF`, opens `app.db` with new DEK, returns `{ salt, wrapPw, kdf }`. |
| **Autofill** | `BiometricVaultOpener` → `NativeVaultSession` (or shared helper) | Native-only; never touches JS. `UnlockAndFillActivity` / `SaveCredentialActivity` unlock via `BiometricPrompt` and query/save natively. |
| **Passkeys** | `PasskeyActivity` + `passkeyBridge` + `VaultDbPlugin` | Phase 2 keeps `webauthn.ts` signing or moves `signAssertion` behind `VaultDbPlugin.signPasskeyAssertion` so `private_key_pkcs8` never leaves native (recommended in `PHASE_02_API_CONTRACT.md`). |

---

## 5. Memory & Key Lifecycle Safeguards

1. **Key Ownership:** Only `NativeVaultSession` holds `unlockedDek: ByteArray?`. No other class stores a copy of the DEK or `openKeyHex`.
2. **Explicit Zeroization:**
   - `pw: CharArray`, `pwBytes: ByteArray`, `kek: ByteArray`, `dek: ByteArray` are zeroized via `Arrays.fill(..., 0)` in `finally` blocks immediately after use.
   - `unlockedDek` is zeroized on `lock()` and `wipeVault()`.
3. **Honest Limitation Statement:**
   - `PluginCall.getString("password")` from Capacitor delivers a `String` across the WebView-Java bridge, and `SQLiteDatabase.openOrCreateDatabase` may require a `String` if no `byte[]` overload is used. **Immutable `java.lang.String` and JS `string` cannot be reliably wiped from memory** by application code. Our architecture minimizes their lifetime, never stores them in class fields (eliminating `openKeyHex`), and never passes DEK/KEK back to JS.
4. **No Key/Secret Logging:** Error messages returned via `call.reject(...)` use fixed symbolic codes (`"vault_locked"`, `"invalid_password"`, `"db_error"`, `"merge_failed"`), never `e.message` from SQLite or crypto exceptions.
