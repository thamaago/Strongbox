# PHASE 02 — Native-Owned Cryptographic & Database Architecture (CP-040.2 Final)

**Checkpoint:** `CP-040.2` (Final Architecture Safety Clarifications — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Native Session Lifecycle (`NativeVaultSession`)

`NativeVaultSession` is a process-scoped Kotlin singleton (owned by `StrongboxApp`), guarding `unlockedDek: ByteArray?`, `db: SQLiteDatabase?`, and `authGeneration: Long` with a single `ReentrantLock` (`sessionLock`).

- **Single-Connection Invariant:** No other class (`SqlCipherPlugin`, `BiometricVaultOpener`, `BackupWorker`, `PasskeyActivity`) may call `SQLiteDatabase.openOrCreateDatabase` directly. Every DB access goes through `NativeVaultSession.withDatabase { ... }` or `NativeVaultSession.withEphemeralAutofillDb { ... }` under `sessionLock`.
- **Proof Against Use-After-Close:** `db` is `private` and never returned outside `NativeVaultSession`. Both `withDatabase` and `lock()`/`replaceDatabase()` acquire `sessionLock`. `lock()` closes `db`, nulls it, zeroizes `unlockedDek`, and increments `authGeneration` while holding `sessionLock`. Any operation after `lock()` immediately fails with `VaultLockedException` (`"vault_locked"`).
- **Stale Biometric Callbacks:** `BiometricPrompt` captures `expectedGen = authGeneration` before display; `onAuthenticationSucceeded` checks `authGeneration == expectedGen` under `sessionLock` and discards/zeroizes `dek` if stale.

---

## 2. WAL & Backup Safety (P1)

1. **Do Not Rely on `db.close()` Alone:** Closing a database does not guarantee WAL checkpointing if an error or stale handle occurred.
2. **Validate All 3 `PRAGMA wal_checkpoint(TRUNCATE)` Columns:**
   - Under `sessionLock`, execute `db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)` and read `(busy: Int, log: Int, checkpointed: Int)`.
   - Success requires `busy == 0 && (log == 0 || checkpointed == log)`.
3. **Checkpoint-Busy Behavior:**
   - Under `sessionLock` (single-connection invariant), retry up to 3 times (50 ms backoff).
   - If `busy != 0` or `checkpointed < log` persists, **abort the backup** with `"backup_checkpoint_busy"`. **Never** copy an unverified `app.db` snapshot.
4. **WAL & SHM Sidecar Verification:**
   - After `wal_checkpoint(TRUNCATE)` succeeds, check `app.db-wal` (must be absent or `0` bytes) and `app.db-shm`. If `app.db-wal` is `> 0` bytes, **abort the backup** (`"backup_wal_not_empty"`).
5. **Snapshot Verification & Safe Failure:**
   - Copy `app.db` → `app.db.snap` while holding `sessionLock`, verify `app.db.snap.length == app.db.length && app.db.snap.length >= 4096` and compute SHA-256.
   - Build `backup.tmp` ZIP (`meta.json` first, `app.db` second), verify non-zero ZIP, then stream to SAF.
   - On any failure, clean up `app.db.snap` and `backup.tmp` in `finally`; **never** overwrite an existing healthy SAF backup or rotated auto-backup.
6. **Restore & Merge Cleanup:**
   - Restore requires `NativeVaultSession.lock()` first, stages `app.db.import`, verifies `sha256` and size `>= 4096`, moves `app.db` → `app.db.prerestore`, cleans `-wal`/`-shm`/`-journal`, renames `app.db.import` → `app.db` (rolling back `app.db.prerestore` on failure).
   - Merge runs in `BEGIN IMMEDIATE` ... `COMMIT` (`ROLLBACK` on error). If `DETACH DATABASE remote` fails in `finally`, `NativeVaultSession` closes and re-opens `db` with `unlockedDek` before deleting `filesDir/merge/remote.db`.

---

## 3. WebAuthn / Credential Manager Protocol Compliance (P1)

`NativeWebAuthn.kt` replaces `passkeyBridge.ts` so `private_key_pkcs8` never enters WebView, while keeping `private_key_pkcs8` encrypted inside SQLCipher `app.db` so `.strongbox` backups and SAF sync remain functional.

### Protocol Compliance Specification
- **Credential Manager Contracts:**
  - `create`: `ProviderCreateCredentialRequest` → `CreatePublicKeyCredentialRequest` → `CreatePublicKeyCredentialResponse(responseJson)`. Validate `pubKeyCredParams` includes `alg: -7` (ES256).
  - `get`: `ProviderGetCredentialRequest` → `GetPublicKeyCredentialOption` → `GetCredentialResponse(PublicKeyCredential(responseJson))`. Respect `allowCredentials` when non-empty.
- **RP ID & Origin Validation (Not a Naive Suffix Check):**
  - **Web origins (`https://...`):** Parse URI, require `https` scheme, extract host, require `host == rpId || host.endsWith("." + rpId)`, **and** verify `rpId` is a registrable domain (not a public suffix) using OkHttp `PublicSuffixDatabase.get().getEffectiveTldPlusOne(rpId) != null`.
  - **Android native callers (`callingAppInfo.origin == null`):** Verify `callingAppInfo.packageName` + signing cert SHA-256 against `https://<rpId>/.well-known/assetlinks.json` (`DigitalAssetLinksVerifier.kt`) and construct canonical `android:apk-key-hash:<b64url>`.
- **Challenge & `clientDataJSON`:** Preserve `challenge` base64url verbatim; serialize `{"type":"webauthn.create"|"webauthn.get","challenge":"...","origin":"...","crossOrigin":false}` as UTF-8, base64url-no-pad.
- **`authenticatorData` & Flags (`UP`, `UV`, `BE`, `BS`):**
  - `rpIdHash (32B SHA-256(rpId)) || flags (1B) || signCount (4B BE)`.
  - `UP = 1` (`0x01`), `UV = 1` (`0x04`) **only** after `BIOMETRIC_STRONG` (or master password) verification succeeds.
  - **`BE = 0`, `BS = 0` (`0x00`):** Do **not** set `BE` or `BS` flags because Strongbox does not yet implement WebAuthn Level 3 per-credential backup-state tracking across synced/non-synced vaults.
- **AAGUID, COSE Key & Attestation:** Fixed Strongbox 16-byte AAGUID; CBOR-encoded COSE_Key `{1: 2, 3: -7, -1: 1, -2: x(32B), -3: y(32B)}`; `fmt: "none"` attestationObject.
- **ECDSA Signature & Counter:** `SHA256withECDSA` DER-encoded signature over `authenticatorData || SHA-256(clientDataJSON)`. Monotonic `sign_count` (`+1` per assertion; `MAX(local, remote)` on merge).
- **Deletion & Conflict Handling:** `deletePasskey` deletes + writes `deleted_passkeys` tombstone atomically; `UNIQUE(rp_id, user_handle)` replaces prior registration for same account.
- **Interoperability Gate:** WebAuthn compatibility is **not** claimed until FIDO2/WebAuthn interoperability vectors and Android 14+ Credential Manager device tests pass.
