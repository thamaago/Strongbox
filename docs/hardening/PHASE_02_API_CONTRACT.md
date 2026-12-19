# PHASE 02 — Safe Capacitor API Contract (CP-040.1 Revised)

**Checkpoint:** `CP-040.1` (Architecture Safety Revision — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Secret Minimization Rules

1. **Zero raw keys on the bridge:** `sqlcipherKeyHex`, `rekeyToHex`, `keyHex`, `newKeyHex`, and `private_key_pkcs8` never cross the Capacitor bridge.
2. **No generic SQL execution:** `SqlCipher.execute` and `SqlCipher.query` are removed.
3. **No `listSecretFieldsForAudit()`:** Removed. Duplicate-password detection and HIBP k-anonymity preparation run inside native Kotlin (`NativeSecurityAudit`).
4. **No `findEntriesForSource()` on WebView bridge:** Removed from JS bridge; Autofill queries `VaultDao` natively inside `NativeVaultSession`.
5. **No TOTP secrets in WebView during display:** `getTotpCode()` computes RFC 6238 codes natively and returns only the 6–8 digit code + timer metadata.
6. **Masked `getEntry()` by default:** `getEntry({ id })` returns `secret: true` fields with `value: null` and `hasValue: true`. Reading a plaintext secret requires an explicit `revealField({ entryId, fieldId })` or `copyFieldToClipboard({ entryId, fieldId })` call while unlocked.

### Remaining Cases Where Secrets Cross the WebView Bridge (Explicitly Documented)
1. **Master Password / Recovery Key Input:** User types master password or recovery key in `UnlockScreen` / `Setup` / `ChangePasswordScreen` → sent once to `VaultCryptoPlugin`.
2. **Creating / Editing a Credential (`EntryEditor`):** User enters or edits a password/TOTP secret → sent via `saveEntry(...)`, or explicitly loaded for edit via `revealField(...)`.
3. **Explicit User "Reveal" Action:** User taps the eye icon on a secret field in `EntryEditor` → calls `revealField({ entryId, fieldId })`.
4. **Plaintext CSV Export (if user explicitly exports unencrypted CSV):** User-initiated export in `Settings`. *(Native clipboard copy via `copyFieldToClipboard` avoids bringing copied passwords into JS at all.)*

---

## 2. `VaultCrypto` Plugin API

- `setupVault({ password }) -> { salt, wrapPw, kdf }`
- `unlockWithPassword({ password, salt, wrapPw, kdf }) -> { ok: true }`
- `unlockWithBiometric({ wrapBio }) -> { ok: true }`
- `unlockWithRecovery({ recoveryKey, salt, wrap, kdf }) -> { ok: true }`
- `migrateFromV2({ oldMasterPassword }) -> { salt, wrapPw, kdf }` (fully crash-safe native journal + `MY_SHARED_PREF` cleanup)
- `enableBiometric() -> { wrapBio }` *(requires unlocked)*
- `changePassword({ newPassword }) -> { salt, wrapPw, kdf }` *(requires unlocked)*
- `createRecoveryKey() -> { recoveryKey, salt, wrap, kdf }` *(requires unlocked)*
- `lock() -> { locked: true }`
- `isUnlocked() -> { unlocked: boolean }`
- `detectV2() -> { isV2: boolean }`
- `wipeVault() -> { ok: true }`

---

## 3. `VaultDb` Plugin API (Structured, Narrow, Unlock-Gated)

### 3.1 Groups & Entries
- `listGroups() -> { groups: Group[] }`
- `listGroupsWithCounts() -> { groups: Array<Group & { count: number }> }`
- `createGroup({ title, icon? }) -> { group: Group }`
- `renameGroup({ id, title }) -> { ok: true }`
- `deleteGroup({ id, reassignToId }) -> { ok: true }`
- `listEntries({ groupId? }) -> { entries: Entry[] }` *(metadata + first non-secret username only)*
- `searchEntries({ term }) -> { entries: Entry[] }`
- `getEntry({ id }) -> { entry: MaskedEntryWithFields | null }` *(where `secret === true` fields have `value: null, hasValue: true`)*
- `revealField({ entryId, fieldId }) -> { value: string }` *(explicit reveal/edit only)*
- `copyFieldToClipboard({ entryId, fieldId, clearAfterMs? }) -> { ok: true }` *(native `ClipboardManager` with `EXTRA_IS_SENSITIVE = true` + auto-clear)*
- `saveEntry({ id?, groupId, title, domain?, packageName?, notes?, fields }) -> { id: string }`
- `deleteEntry({ id }) -> { ok: true }`
- `setFavorite({ id, favorite }) -> { ok: true }`
- `bulkMoveEntries({ ids, groupId }) -> { ok: true }`
- `bulkDeleteEntries({ ids }) -> { ok: true }`

### 3.2 Native TOTP & Native Security Audit
- `getTotpCode({ entryId, fieldId, timestampMs? }) -> { code: string, period: number, remainingSeconds: number, digits: number }`
- `getSecurityAuditSummary() -> { totalPasswords: number, weakItems: Array<{ entryId, entryTitle, label, score }>, duplicateGroups: Array<{ groupHash: string, items: Array<{ entryId, entryTitle, label }> }>, hibpPrefixes: string[] }`
  - *Note:* `groupHash` is a per-session salted HMAC or truncated hash so raw passwords never leave native. `hibpPrefixes` contains only unique 5-character SHA-1 prefixes.
- `checkHibpRanges({ ranges: Array<{ prefix5: string, body: string }> }) -> { compromised: Array<{ entryId, entryTitle, label, count: number }> }`
  - JS fetches `api.pwnedpasswords.com/range/<prefix5>` and passes the range text to native; native matches the full SHA-1 suffix in memory without ever sending passwords or full SHA-1 hashes to JS.

### 3.3 Passkeys (Metadata Only — Signing is Native in `PasskeyActivity`)
- `listPasskeys({ rpId? }) -> { passkeys: PasskeyRecord[] }` *(no `private_key_pkcs8`)*
- `countPasskeys() -> { count: number }`
- `deletePasskey({ id }) -> { ok: true }`

### 3.4 Sync & Lifecycle
- `isOpen() -> { open: boolean }`
- `flush() -> { ok: true }` *(validated WAL checkpoint)*
- `mergeRemoteVault() -> MergeReport` *(native `ATTACH` + atomic transaction + `DETACH`)*
