# PHASE 02 — Native-Owned Cryptographic & Database Architecture (CP-040.3 Final)

**Checkpoint:** `CP-040.3` (Final SQLite Migration & WebAuthn Protocol Corrections — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Native Process Coordination & Session Lifecycle

### 1.1 Verified Single-Process Invariant (`native/AndroidManifest.xml`)
Inspection of `native/AndroidManifest.xml` confirms **zero** components declare `android:process`:
- `MainActivity`, `UnlockAndFillActivity`, `SaveCredentialActivity`, `PasskeyActivity`
- `StrongboxAutofillService`, `StrongboxCredentialProviderService`, `DiagnosticsReceiver`
- `BackupWorker` (WorkManager)

All components execute in the **single default application process** (`com.strongbox.vault`), sharing `StrongboxApp` and `NativeVaultSession`. Therefore, `NativeVaultSession.sessionLock` (`ReentrantLock`) coordinates every DB access path (`withDatabase`, `withEphemeralAutofillDb`, `createConsistentSnapshot`, `mergeRemoteVault`, `lock`).  
*Guardrail:* If any component is ever moved to a separate `android:process`, `ReentrantLock` alone would be insufficient and cross-process `FileLock` + Binder/ContentProvider IPC would be required.

---

## 2. Backup Snapshot Verification & WAL Safety (P1)

1. **WAL Checkpoint Validation:** Under `sessionLock`, run `PRAGMA wal_checkpoint(TRUNCATE)` and validate `busy == 0 && (log == 0 || checkpointed == log)` and `app.db-wal` is absent or `0` bytes. If `busy != 0` persists after 3 retries, **abort backup** (`"backup_checkpoint_busy"`).
2. **Logical Snapshot Verification (Not File Length/SHA Alone):**
   After copying `app.db` → `app.db.snap` under `sessionLock`:
   - Open `app.db.snap` with `unlockedDek`.
   - Run `PRAGMA integrity_check` and assert `"ok"`.
   - Verify `PRAGMA user_version` (`>= 5`) and required tables (`groups`, `entries`, `fields`, `passkeys`) in `sqlite_master`.
   - Close `app.db.snap`.
   - Compute SHA-256 of `app.db.snap` and build `backup.tmp` ZIP.
   - If any check fails, delete `app.db.snap` and `backup.tmp` in `finally` and **abort backup** without overwriting any existing healthy SAF or rotated backup.

---

## 3. WebAuthn / Credential Manager Protocol Specification (P1)

`NativeWebAuthn.kt` executes all WebAuthn operations natively so `private_key_pkcs8` never enters WebView, while keeping `private_key_pkcs8` encrypted inside SQLCipher `app.db` for backup/sync portability.

### 3.1 Separate `authenticatorData` Structures
- **Registration (`webauthn.create`):**
  - `rpIdHash` (32B `SHA-256(rpId)`)
  - `flags` (1B): `UP (0x01) | UV (0x04) | AT (0x40) | BE (0x08) | [BS (0x10)]` — **`AT` MUST be `1`**
  - `signCount` (4B BE, `0`)
  - `attestedCredentialData`: `aaguid (16B)` + `credIdLen (2B BE)` + `credentialId` + CBOR `COSE_Key` (`{1:2, 3:-7, -1:1, -2:x(32B), -3:y(32B)}`)
  - `attestationObject`: CBOR `{"fmt": "none", "attStmt": {}, "authData": <bytes>}`
- **Assertion (`webauthn.get`):**
  - `rpIdHash` (32B `SHA-256(rpId)`)
  - `flags` (1B): `UP (0x01) | UV (0x04) | BE (0x08) | [BS (0x10)]` — **`AT` MUST be `0`**
  - `signCount` (4B BE, incremented `sign_count`)
  - No `attestedCredentialData`, no `attestationObject`.

### 3.2 Backup Eligibility (`BE`) & Backup State (`BS`) Semantics
Because Strongbox supports exporting and synchronizing encrypted passkeys via `.strongbox` backups and SAF sync, Strongbox passkeys are **multi-device / backup-eligible**:
- **`BE = 1` (`0x08`)**: Set on **both** registration and assertion, invariant for the credential's lifetime.
- **`BS` (`0x10`)**:
  - `BS = 1` when backup/sync is configured or completed (`backup.localFolder` set or `vault.lastBackup` / `sync.lastTs` present), meaning the credential is eligible and backed up/synced in the user's vault backup state.
  - `BS = 0` when no backup/sync folder is configured (local-only state).
- **Concurrent Devices & `sign_count`:** On assertion, `sign_count` increments by `+1`; on SAF `mergeRemoteVault()`, `sign_count = MAX(local, remote)`. Setting `BE = 1` signals to RPs that credentials are multi-device/backup-eligible (where strict single-device counter cloning heuristics are relaxed per WebAuthn Level 3). Conflicts use `UNIQUE(rp_id, user_handle)` and `deleted_passkeys` tombstones.

### 3.3 Binary Challenge Serialization & Signature Verification
- **Input Decoding:** Validate `requestJson.challenge` as base64url (`[A-Za-z0-9_-]` with optional trailing `=`); decode to `ByteArray`. Reject empty or malformed challenges (`"invalid_challenge"`).
- **Canonical Base64url:** Re-encode `ByteArray` using `Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP`.
- **`clientDataJSON`:** Exact UTF-8 JSON `{"type":"webauthn.create"|"webauthn.get","challenge":"<b64url>","origin":"<origin>","crossOrigin":false}`.
- **Signature:** ASN.1 DER `SHA256withECDSA` over `authenticatorData || SHA-256(clientDataJSON_bytes)`.
