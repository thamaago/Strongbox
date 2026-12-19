# PHASE 02 — Safe Capacitor API Contract (CP-040)

**Checkpoint:** `CP-040` (Design Only — No Code Modified)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Contract Rules

1. **No raw keys on the bridge:** `sqlcipherKeyHex`, `rekeyToHex`, `keyHex`, `newKeyHex`, and `private_key_pkcs8` are **removed** from all Capacitor plugin inputs and outputs.
2. **No generic SQL execution:** `SqlCipher.execute(sql, params)` and `SqlCipher.query(sql, params)` are **removed**.
3. **Unlock-state enforcement:** Every `VaultDb` method and every key-mutating `VaultCrypto` method (`enableBiometric`, `changePassword`, `createRecoveryKey`) verifies `NativeVaultSession.isUnlocked()` natively and rejects with `"vault_locked"` if locked.
4. **Structured, validated arguments:** All inputs are typed fields (IDs, titles, domains, field arrays) validated in Kotlin before parameterized SQL execution.

---

## 2. `VaultCrypto` Plugin API (Updated)

### 2.1 TypeScript Interface

```ts
export interface SetupResult {
  salt: string;   // base64
  wrapPw: string; // base64
  kdf: string;    // e.g. "argon2id$m=65536,t=3,p=1"
  // REMOVED: sqlcipherKeyHex
}

export interface UnlockResult {
  ok: true;
  // REMOVED: sqlcipherKeyHex
}

export interface MigrateResult {
  salt: string;
  wrapPw: string;
  kdf: string;
  // REMOVED: rekeyToHex
}
```

Methods remain:
- `setupVault({ password }) -> SetupResult` (creates DEK, opens `app.db` + ensures schema natively)
- `unlockWithPassword({ password, salt, wrapPw, kdf }) -> UnlockResult` (unwraps DEK, opens `app.db` + ensures schema natively)
- `unlockWithBiometric({ wrapBio }) -> UnlockResult` (decrypts `wrapBio`, opens `app.db` + ensures schema natively)
- `unlockWithRecovery({ recoveryKey, salt, wrap, kdf }) -> UnlockResult` (unwraps DEK, opens `app.db` + ensures schema natively)
- `migrateFromV2({ oldMasterPassword }) -> MigrateResult` (generates DEK, runs `PRAGMA rekey` natively, clears `MY_SHARED_PREF`, opens `app.db` natively)
- `enableBiometric() -> { wrapBio: string }` (requires unlocked)
- `changePassword({ newPassword }) -> ChangePasswordResult` (requires unlocked)
- `createRecoveryKey() -> { recoveryKey, salt, wrap, kdf }` (requires unlocked)
- `lock() -> { locked: true }` (closes DB + zeroizes `unlockedDek`)
- `isUnlocked() -> { unlocked: boolean }` (true iff `unlockedDek != null && db?.isOpen == true`)
- `detectV2() -> { isV2: boolean }`
- `wipeVault() -> { ok: true }`

---

## 3. `VaultDb` Plugin API (Replaces `SqlCipher` Generic SQL)

### 3.1 Lifecycle & Sync
- `isOpen() -> { open: boolean }`
- `flush() -> { ok: true }` (runs `PRAGMA wal_checkpoint(TRUNCATE)` under session lock)
- `mergeRemoteVault() -> MergeReport` (stages `remote.db` via `LocalBackupPlugin`, `ATTACH`es with native `unlockedDek`, runs atomic LWW merge + tombstones + passkey `MAX(sign_count)`, `DETACH`es and deletes staged file)

Example `mergeRemoteVault()` response:
```json
{
  "entriesFromRemote": 2,
  "entriesKeptLocal": 1,
  "entriesDeleted": 0,
  "groupsFromRemote": 1,
  "conflicts": 1,
  "passkeysFromRemote": 1,
  "passkeysDeleted": 0
}
```

### 3.2 Groups
- `listGroups() -> { groups: Group[] }`
- `listGroupsWithCounts() -> { groups: Array<Group & { count: number }> }`
- `createGroup({ title, icon? }) -> { group: Group }`
- `renameGroup({ id, title }) -> { ok: true }`
- `deleteGroup({ id, reassignToId }) -> { ok: true }` (atomic transaction: reassign entries + delete group + insert `deleted_groups` tombstone)

### 3.3 Entries & Fields
- `listEntries({ groupId? }) -> { entries: Entry[] }` (returns metadata + first non-secret, non-TOTP `username`; **never** returns `secret=1` field values)
- `searchEntries({ term }) -> { entries: Entry[] }` (parameterized `LIKE` on `title`, `domain`, and `username`; limit 100)
- `getEntry({ id }) -> { entry: EntryWithFields | null }` (returns full entry + ordered `fields` when user opens an entry)
- `saveEntry({ id?, groupId, title, domain?, packageName?, notes?, fields }) -> { id: string }` (atomic transaction: upsert entry, replace fields, clear `deleted_entries` tombstone)
- `deleteEntry({ id }) -> { ok: true }` (atomic transaction: delete entry + insert `deleted_entries` tombstone)
- `setFavorite({ id, favorite }) -> { ok: true }`
- `bulkMoveEntries({ ids, groupId }) -> { ok: true }`
- `bulkDeleteEntries({ ids }) -> { ok: true }` (atomic transaction: delete entries + insert `deleted_entries` tombstones)
- `findEntriesForSource({ domain?, packageName? }) -> { entries: EntryWithFields[] }`
- `listSecretFieldsForAudit() -> { items: Array<{ entryId, entryTitle, label, value }> }` (used by `AuditScreen` / `breachCheck` when vault is unlocked; rejects with `"vault_locked"` when locked)

Example `saveEntry` request:
```json
{
  "groupId": "grp-1",
  "title": "GitHub",
  "domain": "github.com",
  "fields": [
    { "label": "Username", "value": "alice", "secret": false, "kind": "text" },
    { "label": "Password", "value": "s3cr3t!", "secret": true, "kind": "text" }
  ]
}
```

### 3.4 Passkeys
To keep `private_key_pkcs8` inside native Kotlin as well:
- `listPasskeys({ rpId? }) -> { passkeys: PasskeyRecord[] }` (metadata only — **no** `private_key_pkcs8`)
- `findPasskeyByCredentialId({ credentialId }) -> { passkey: PasskeyRecord | null }`
- `countPasskeys() -> { count: number }`
- `deletePasskey({ id }) -> { ok: true }` (atomic delete + `deleted_passkeys` tombstone)
- `registerPasskey({ rpId, rpName?, origin, challenge, userHandle, userName, userDisplayName?, entryId?, userVerified? }) -> { record: PasskeyRecord, attestationObject: string, clientDataJSON: string }` (generates P-256 keypair in native `java.security.KeyPairGenerator` / `Signature`, stores `private_key_pkcs8` directly in SQLCipher without returning it to JS)
- `signPasskeyAssertion({ credentialId, origin, challenge, userVerified? }) -> { authenticatorData: string, clientDataJSON: string, signature: string, userHandle: string, signCount: number }` (reads `private_key_pkcs8` in native, signs ECDSA-SHA256, increments `sign_count` atomically, zeroes transient key bytes where possible)

*Note:* If `registerPasskey` / `signPasskeyAssertion` are moved to native Kotlin in `CP-041`, `webauthn.test.ts` (39 Vitest tests) can either be mirrored in Kotlin unit tests (`WebAuthnTest.kt`) while keeping `webauthn.ts` tests intact, OR `PasskeyRepository` can remain compatible during transition. Moving P-256 signing to native Kotlin is strongly recommended so `private_key_pkcs8` never enters JS.

---

## 4. Error Contract

All bridge errors use fixed, non-sensitive error codes:
- `vault_locked` — session locked or DB closed
- `invalid_password` — wrong master password (`AEADBadTagException`)
- `invalid_recovery_key` — wrong recovery key (`AEADBadTagException`)
- `biometric_key_invalidated` — Keystore key invalidated by new biometric enrollment
- `invalid_argument` — missing or malformed structured parameter
- `not_found` — requested entry/group/passkey missing where required
- `db_error` — SQLite failure (raw `e.message` logged only as generic category, never forwarded to JS)
- `merge_failed` — remote attach/merge failed (transaction rolled back, staged file cleaned)
