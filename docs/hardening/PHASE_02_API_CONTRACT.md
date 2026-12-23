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

### 3.2 Native TOTP & Native Security Audit (CP-041.4 Final Contract)

- `getTotpCode({ entryId, fieldId, timestampMs? }) -> { code: string, period: number, remainingSeconds: number, digits: number }`
  - Computes RFC 6238 code natively; never returns the TOTP secret.

- `getSecurityAuditSummary() -> SecurityAuditSummaryResponse`
  - **Request:** `{}` (none)
  - **Unlock requirement:** Required (`NativeVaultSession.withDatabase`); rejects `"vault_locked"` when locked.
  - **Thread behavior:** Executes synchronously under `NativeVaultSession.withDatabase` on Capacitor plugin executor thread.
  - **Response:**
    ```json
    {
      "total": 0,
      "score": 100,
      "safeCount": 0,
      "issueEntryCount": 0,
      "reusedGroupCount": 0,
      "weak": [{ "entryId": "...", "entryTitle": "...", "label": "...", "score": 0 }],
      "reused": [{ "entryId": "...", "entryTitle": "...", "label": "...", "shared": 2 }],
      "breachCheckAvailable": true,
      "breachStatus": "not_checked | clean | breached | unavailable",
      "breachedCount": 0,
      "unavailableCount": 0,
      "lastAuditAt": 1700000000000
    }
    ```
  - **Freshness / Snapshot Rule:** Persisted breach metadata (`breachStatus`, `breachedCount`, `unavailableCount`, `lastAuditAt`) is returned **only** when stored `sessionEpoch == NativeVaultSession.currentSessionEpoch()`, `authGeneration == NativeVaultSession.currentGeneration()`, **and** `dataRevision == VaultDao.currentAuditDataRevision()` (evaluated inside `sessionLock`). `sessionEpoch` is a fresh process-local UUID generated at boot, preventing counter collisions after app process restart. Otherwise `breachStatus` resets to `"not_checked"` with counts `0` and `lastAuditAt: null`.
  - **Zero secret exposure:** Does not return plaintext passwords, TOTP secrets, duplicate-group hashes/fingerprints, SHA-1 prefixes, SHA-1 suffixes, or full SHA-1 hashes.
  - **Errors:** `"vault_locked"`, `"db_error"`, `"invalid_argument"`, `"not_found"`.

- `runHibpBreachCheck() -> HibpCheckResponse`
  - **Request:** `{}` (none) — invoked **only** on explicit user action (never automatically on render).
  - **Unlock requirement:** Required; captures `(sessionEpoch, authGeneration, dataRevision)` and converts plaintext candidates directly from the mutable `CharArray` SHA-1 buffer into `CandidateDigest` (without allocating an immutable 40-char full SHA-1 hex `String`) inside `NativeVaultSession.withDatabase`. The database lock is released immediately before any HTTPS request begins, and **no** plaintext `AuditCandidate` list is retained during network I/O.
  - **Thread & Concurrency behavior:** Runs on a dedicated background `Thread`. Enforces single-flight concurrency (`NativeHibp.coordinator`, max 1 active audit run); a concurrent second call rejects immediately with `"audit_in_progress"`.
  - **Network behavior (100% native):** Sends **only** the first 5 uppercase hex characters of each local SHA-1 digest via HTTPS to `https://api.pwnedpasswords.com/range/<prefix5>` with `Add-Padding: true`, connect timeout `5s`, read timeout `10s`, redirects disabled, and a `1 MiB` response cap. Unique prefixes are deduplicated. Padding lines (`count == 0`) are ignored.
  - **Cancellation & Atomic Publication:** Re-validates `isUnlocked`, `sessionEpoch`, `authGeneration`, and `VaultDao.currentAuditDataRevision()` before/after each prefix fetch. Final validation and persistent publication run atomically under `NativeVaultSession.withAuditPublication` (`NativeVaultSession.sessionLock` → `AuditCoordinator.publishLock`), sharing the exact same lock as all database mutations and session transitions while keeping network I/O completely outside the lock. Any lock/unlock, process restart, `authGeneration` change, password/field edit, entry/bulk deletion, or merge invalidates the run (`"vault_locked"` or `"audit_stale"`) and discards results without overwriting newer audit state. Temporary mutable buffers are zeroized in `finally`; note that immutable JVM/ART `String` values from SQLite cursors cannot be guaranteed wiped.
  - **Response:**
    ```json
    {
      "status": "clean | breached | unavailable",
      "checkedCount": 0,
      "uniquePrefixCount": 0,
      "breachedCount": 0,
      "unavailableCount": 0,
      "breached": [{ "entryId": "...", "entryTitle": "...", "label": "...", "count": 42 }],
      "checkedAt": 1700000000000
    }
    ```
  - **Failure semantics:** Any failed prefix fetch (offline, timeout, HTTP non-200, malformed/oversized body) sets `unavailableCount > 0` and results in `status: "unavailable"` unless a breach was already confirmed; failed requests are **never** reported as `"clean"`.
  - **Zero secret exposure:** No password, SHA-1 prefix, SHA-1 suffix, or full SHA-1 hash is returned to the WebView or logged.
  - **Errors:** `"vault_locked"`, `"audit_stale"`, `"audit_in_progress"`, `"hibp_failed"`.

### 3.3 Passkeys (Metadata Only — Signing is Native in `PasskeyActivity`)
- `listPasskeys({ rpId? }) -> { passkeys: PasskeyRecord[] }` *(no `private_key_pkcs8`)*
- `countPasskeys() -> { count: number }`
- `deletePasskey({ id }) -> { ok: true }`

### 3.4 Sync & Lifecycle
- `isOpen() -> { open: boolean }`
- `flush() -> { ok: true }` *(validated WAL checkpoint)*
- `mergeRemoteVault() -> MergeReport` *(native `ATTACH` + atomic transaction + `DETACH`)*
