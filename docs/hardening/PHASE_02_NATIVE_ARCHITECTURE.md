# PHASE 02 — Native-Owned Cryptographic & Database Architecture (CP-040.1 Revised)

**Checkpoint:** `CP-040.1` (Architecture Safety Revision — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Native Session Lifecycle (`NativeVaultSession`)

`NativeVaultSession` is a process-scoped Kotlin singleton (owned by `StrongboxApp`, **not** tied to an `Activity` or Capacitor `Plugin` instance).

### 1.1 Lock Ownership & Critical-Section Boundaries
- **Single Lock:** `private val sessionLock = ReentrantLock()`
- **State Guarded by `sessionLock`:**
  - `private var unlockedDek: ByteArray? = null`
  - `private var db: SQLiteDatabase? = null`
  - `private var authGeneration: Long = 0L` (incremented on every `lock()`, `wipeVault()`, or new unlock attempt)
- **Proof That No DB Operation Can Use a Closed or Replaced Handle:**
  1. `db` is `private` to `NativeVaultSession` and is **never** returned to any caller outside `NativeVaultSession`.
  2. Every operation that reads or writes `app.db` (`VaultDao`, `NativeMergeEngine`, `NativeTotp`, `NativeSecurityAudit`, `NativeWebAuthn`, `Autofill`, and `LocalBackup` snapshot/flush) must execute via `NativeVaultSession.withDatabase { activeDb -> ... }`.
  3. `withDatabase` acquires `sessionLock`, verifies `unlockedDek != null && db != null && db!!.isOpen`, executes the block synchronously **while holding `sessionLock`**, and releases `sessionLock` in `finally`.
  4. `lock()` and `replaceDatabase()` also acquire `sessionLock` before calling `db?.close()`, setting `db = null`, and zeroizing `unlockedDek`.
  5. Therefore, `lock()` / `replaceDatabase()` can never run concurrently with an active DB operation, and any operation scheduled after `lock()` immediately sees `db == null` and throws `VaultLockedException` before touching any handle.

### 1.2 Process, Activity, and Background Lifecycle
- **Process Death & Recreation:** `unlockedDek` and `db` exist solely in process RAM. On OS process kill, memory is reclaimed and the next launch starts cleanly locked (`isUnlocked() == false`).
- **Activity Recreation (Rotation / Config Change):** Because `NativeVaultSession` lives at `Application` singleton scope rather than on `VaultCryptoPlugin` / `MainActivity`, configuration changes do **not** lose the unlocked session or leak an orphaned `SQLiteDatabase` handle.
- **Background / Foreground Auto-Lock:** `ProcessLifecycleOwner` (or `CapacitorApp.appStateChange` backed by native `onStop` check) triggers `NativeVaultSession.lock()` unless `expectSystemPicker` grace window is active.
- **Stale Biometric Callback Protection:** Before launching `BiometricPrompt`, `NativeVaultSession` captures `val expectedGen = currentGeneration()`. If the user locks, cancels, or switches state while the prompt is open, `authGeneration` increments. Inside `onAuthenticationSucceeded`, `NativeVaultSession` acquires `sessionLock`; if `authGeneration != expectedGen`, it **immediately zeroizes** the unwrapped `dek` and rejects with `"biometric_stale"` without opening `app.db`.
- **Exception-Safe Cleanup:** All `setupVault`, `unlock*`, `changePassword`, and `migrateFromV2` paths zeroize `pw: CharArray`, `pwBytes: ByteArray`, `kek: ByteArray`, and temporary `dek: ByteArray` in `finally` blocks.

### 1.3 Unified Native Autofill Integration
- `BiometricVaultOpener` is refactored to delegate to `NativeVaultSession`:
  - **If `NativeVaultSession` is already unlocked:** Autofill still requires explicit `BiometricPrompt` user confirmation (`BIOMETRIC_STRONG`) before reading credentials, then executes its query via `NativeVaultSession.withDatabase { ... }` under `sessionLock`.
  - **If `NativeVaultSession` is locked:** `BiometricVaultOpener` authenticates via `BiometricPrompt`, opens `app.db` through `NativeVaultSession.withEphemeralAutofillDb(context, dek) { db -> ... }` **under `sessionLock`**, executes the single autofill read/save, closes the ephemeral handle, and zeroizes `dek` in `finally` before releasing `sessionLock`.
  - Result: Main app, backup, merge, and Autofill never hold uncoordinated concurrent `SQLiteDatabase` handles.

---

## 2. Backup & Sync Integrity Safeguards

### 2.1 WAL Checkpoint Validation & Snapshot Consistency
- `NativeVaultSession.createConsistentSnapshot(destFile)`:
  1. Acquires `sessionLock`.
  2. If `db` is open, runs `db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)` and reads columns `(busy, log, checkpointed)`.
  3. **Validation:** If `busy != 0`, retries up to 3 times (short backoff); if still `busy != 0`, closes `db` cleanly (forcing SQLite to checkpoint and delete `-wal`/`-shm`), copies `app.db` to `destFile`, and reopens `db` with `unlockedDek` — or fails the backup with `"backup_checkpoint_busy"` rather than writing an inconsistent snapshot.
  4. Copies `app.db` to `destFile` while still holding `sessionLock` so no write transaction can mutate `app.db` mid-copy.

### 2.2 Atomic Backup & Restore Replacement
- **Backup (`writeBackupZip`):** Writes `meta.json` + `app.db` snapshot into a local temp ZIP (`backup.tmp`), verifies `app.db` size > 0 and non-empty `entries` guard (logs/warns or blocks overwriting a healthy backup with an empty 0-entry vault), then streams to SAF.
- **Restore (`applyBackupZip`):**
  1. Requires `NativeVaultSession.isUnlocked() == false` (calls `lock()` under `sessionLock` first).
  2. Extracts `app.db` to `app.db.import`, verifies `meta.json` and `sha256` match, and verifies `app.db.import.length() >= 4096`.
  3. Moves current `app.db` to `app.db.prerestore`, removes `-wal`/`-shm`/`-journal` sidecars, atomically renames `app.db.import` → `app.db`. If rename fails, restores `app.db.prerestore`. Deletes `app.db.prerestore` only after success.

### 2.3 Merge Transaction Rollback & Failed `DETACH` Handling
- `NativeMergeEngine` runs inside `NativeVaultSession.withDatabase` under `sessionLock`:
  - All writes run inside `BEGIN IMMEDIATE` ... `COMMIT`, with `ROLLBACK` on any exception.
  - In `finally`: attempts `DETACH DATABASE remote`. If `DETACH` throws (e.g., corrupted handle), `NativeVaultSession` closes `db`, re-opens `db` using `unlockedDek`, and only then deletes `filesDir/merge/remote.db`.
- **Startup Sweep:** On app startup, `LocalBackupPlugin.sweepStaleTempFiles(ctx)` deletes leftover `*.import`, `*.tmp`, `*.prerestore`, and `filesDir/merge/remote.db` (never touching `app.db.v2bak` if `migration_v2_journal.json` is present).

---

## 3. Passkey Architecture (WebAuthn / Credential Manager)

### 3.1 Evaluation: Android Keystore Non-Exportable P-256 vs SQLCipher PKCS#8
- **Android Keystore Non-Exportable P-256:** Provides hardware-backed (TEE/StrongBox) non-extractable keys, **but** Android Keystore keys cannot be exported or synced across devices. Because Strongbox's core value proposition includes **user-owned `.strongbox` backup/restore and cross-device SAF sync** (without vendor cloud), storing passkey private keys in Android Keystore would **permanently break passkey restore and multi-device sync**.
- **Selected Design (SQLCipher-Stored PKCS#8 + Native-Only Signing):**
  - Keep `private_key_pkcs8` inside SQLCipher `app.db` (encrypted by 256-bit DEK) so passkeys remain portable across backups and SAF sync.
  - **Eliminate WebView exposure:** Move WebAuthn P-256 key generation, `authenticatorData` construction, `clientDataJSON` assembly, and ECDSA-SHA256 signing into native Kotlin (`NativeWebAuthn.kt`). `PasskeyActivity` calls `NativeWebAuthn` directly after `BIOMETRIC_STRONG` verification — **removing the headless WebView (`passkeyBridge.ts`) and preventing `private_key_pkcs8` from ever entering JS**.
  - **Limitation:** If an attacker compromises the unlocked native process or obtains the DEK + `app.db`, `private_key_pkcs8` can be extracted (same threat boundary as stored passwords).

### 3.2 Complete WebAuthn / Credential Manager Lifecycle
1. **Registration (`create`):**
   - `PasskeyActivity` extracts `ProviderCreateCredentialRequest` + `callingAppInfo.origin` / `packageName`.
   - Verifies `rpId` matches `origin` (registrable domain suffix check) and DAL for Android apps.
   - Requires `BIOMETRIC_STRONG` (`UV = 1`).
   - `NativeWebAuthn` generates EC P-256 keypair (`KeyPairGenerator.getInstance("EC")`), builds `clientDataJSON` (`type: "webauthn.create"`, `challenge`, `origin`), builds `authenticatorData` (`SHA-256(rpId)`, flags `UP|UV|BE|BS`, `signCount = 0`, AAGUID, `credentialId`, COSE EC2 public key), builds `none` attestationObject, stores `private_key_pkcs8` in `passkeys` (replacing any prior `(rp_id, user_handle)`), and clears `deleted_passkeys`.
2. **Assertion (`get`):**
   - `PasskeyActivity` extracts `ProviderGetCredentialRequest` + `origin`.
   - Verifies `rpId` against `origin` and `allowCredentials` (if provided).
   - Requires `BIOMETRIC_STRONG` (`UV = 1`).
   - `NativeWebAuthn` reads `private_key_pkcs8` inside `sessionLock`, constructs `clientDataJSON` (`webauthn.get`) and `authenticatorData` with `signCount + 1`, signs `authenticatorData || SHA-256(clientDataJSON)` with `SHA256withECDSA` (DER), atomically updates `sign_count` and `updated_at` in SQLCipher, and zeroes transient key `ByteArray`s.
3. **Deletion & Sync Recovery:**
   - `deletePasskey(id)` deletes from `passkeys` and inserts into `deleted_passkeys(id, deleted_at)` in one transaction.
   - `NativeMergeEngine` merges passkeys by `credential_id` and enforces `sign_count = MAX(local, remote)` so counters never regress.
