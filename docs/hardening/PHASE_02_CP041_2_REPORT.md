# CP-041.2 — `VaultDao`, Structured Native Database API & Generic SQL Removal

**Checkpoint:** `CP-041.2`  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`  
**Commit Message:** `feat(security): CP-041.2 replace generic SQL bridge with VaultDao`

---

## 1. Summary of Implementation

Replaced the generic SQL bridge (`SqlCipherPlugin.kt`, `SqlCipher.execute`, `SqlCipher.query`) with a structured, parameterized, unlock-gated native database layer (`VaultDao.kt`, `NativeMergeEngine.kt`, `VaultDbPlugin.kt`). All database operations run through `NativeVaultSession.withDatabase`. Secret fields are masked by default on `getEntry()`, explicit reveal requires `revealField(entryId, fieldId)`, and bulk operations run inside atomic SQLite transactions.

---

## 2. Complete Changed-File Inventory

| File | Change |
|---|---|
| `native/java/com/strongbox/vault/VaultDao.kt` | **Added.** Structured, parameterized DAO for groups, entries, favorites, masked/revealed fields, bulk move/delete, passkey metadata/delete, and legacy audit candidates (marked `@deprecated` for CP-041.4). |
| `native/java/com/strongbox/vault/NativeMergeEngine.kt` | **Added.** Native LWW + tombstone + passkey sync merge engine executed through `NativeVaultSession`. |
| `native/java/com/strongbox/vault/VaultDbPlugin.kt` | **Added.** Narrow Capacitor plugin exposing `VaultDao` and `NativeMergeEngine` with sanitized errors (`vault_locked`, `invalid_argument`, `not_found`, `db_error`, `merge_failed`). |
| `native/java/com/strongbox/vault/SqlCipherPlugin.kt` | **Deleted.** Generic SQL plugin removed completely. |
| `native/java/com/strongbox/vault/MainActivity.kt` | **Modified.** Registered `VaultDbPlugin` instead of `SqlCipherPlugin`. |
| `src/services/db.ts` | **Modified.** Replaced `SqlCipherPlugin` (`execute`/`query`) with structured `VaultDbPlugin` / `VaultDb`. |
| `src/services/VaultRepository.ts` | **Modified.** Migrated all CRUD, search, favorites, bulk, reveal, and legacy audit calls to `VaultDb`; removed raw SQL and `findForSource()`. |
| `src/services/mergeSync.ts` | **Modified.** Delegated sync merge to `VaultDb.mergeRemoteVault({ path })`. |
| `src/services/passkeyRepository.ts` | **Modified.** Migrated metadata/count/delete to `VaultDb`; withheld `register()` / `signWith()` pending CP-041 WebAuthn protocol approval (no `private_key_pkcs8` exposed). |
| `src/services/VaultService.ts` | **Modified.** Switched `Db.flush()` to `VaultDb.flush()` and `closeDatabase()` to `VaultCrypto.lock()`. |
| `src/ui/Dashboard.tsx` | **Modified.** Updated `copyEntryPassword` to call `VaultRepository.revealField` when a field is masked. |
| `src/ui/EntryEditor.tsx` | **Modified.** Updated to render masked secret fields (`value: null, hasValue: true`), call `revealField` explicitly on reveal/copy/TOTP, guard `estimateStrength` when masked, and preserve unchanged secrets via `preserveExisting: true`. |
| `native/test/com/strongbox/vault/VaultDaoTest.kt` | **Added.** 6 JVM unit tests covering masked `getEntry`, `revealField`, `preserveExisting` save, search/favorites, invalid ID/missing group rejection, bulk delete rollback, and passkey metadata isolation. |
| `tests/vaultDbBoundary.test.ts` | **Added.** 6 Vitest security boundary tests verifying removal of `SqlCipherPlugin`, `execute`/`query`, raw SQL in TS, and key fields. |
| `docs/hardening/PHASE_02_CP041_2_REPORT.md` | **Added.** This checkpoint report. |

---

## 3. `VaultDao` API Inventory

- **Groups:** `listGroups`, `listGroupsWithCounts`, `createGroup`, `renameGroup`, `deleteGroup(id, reassignToId)` (atomic transaction + `deleted_groups` tombstone).
- **Entries & Fields:** `listEntries(groupId?)`, `listFavorites()`, `searchEntries(term)`, `getEntryMasked(id)`, `revealField(entryId, fieldId)`, `setFavorite(id, favorite)`, `saveEntry(input)` (atomic transaction + `preserveExisting`), `deleteEntry(id)` (atomic transaction + `deleted_entries` tombstone).
- **Bulk:** `bulkMoveEntries(ids, groupId)`, `bulkDeleteEntries(ids)` (atomic transactions + tombstones).
- **Audit (temporary):** `listAuditFieldsLegacy()` (`@deprecated` — to be replaced in CP-041.4 by native duplicate/HIBP summary).
- **Passkeys (metadata only):** `listPasskeys(rpId?)`, `findPasskeyByCredentialId(credentialId)`, `countPasskeys()`, `deletePasskey(id)` (atomic transaction + `deleted_passkeys` tombstone).

---

## 4. `VaultDbPlugin` API Inventory

`isOpen`, `flush`, `mergeRemoteVault`, `listGroups`, `listGroupsWithCounts`, `createGroup`, `renameGroup`, `deleteGroup`, `listEntries`, `listFavorites`, `searchEntries`, `getEntry`, `revealField`, `saveEntry`, `deleteEntry`, `setFavorite`, `bulkMoveEntries`, `bulkDeleteEntries`, `listAuditFieldsLegacy`, `listPasskeys`, `findPasskeyByCredentialId`, `countPasskeys`, `deletePasskey`.

---

## 5. Generic SQL Removal & Security Boundary Evidence

- `native/java/com/strongbox/vault/SqlCipherPlugin.kt`: **Deleted**.
- `rg -n "SqlCipher|openKeyHex|sqlcipherKeyHex|rekeyToHex|execute\(|query\(" src/ native/java/com/strongbox/vault/VaultCryptoPlugin.kt native/java/com/strongbox/vault/VaultDbPlugin.kt native/java/com/strongbox/vault/MainActivity.kt`: **0 code references** (only 5 documentation comment lines).
- Parameterized SQL remains strictly inside `VaultDao.kt` and `NativeMergeEngine.kt` (native TCB only), always executed through `NativeVaultSession.withDatabase`.

---

## 6. Test & Build Results (Actual Counts)

| Check | Status | Actual Count / Result |
|---|---|---|
| `npm run typecheck` | **PASS** | 0 errors |
| `npm test` (`vitest run`) | **PASS** | 10 test files, **133 passed**, 1 skipped (`importXml.test.ts`), 0 failed |
| `npm run build` | **PASS** | `dist/` built cleanly |
| `npx cap sync android && node scripts/apply-native.mjs` | **PASS** | Synced cleanly |
| `./gradlew testDebugUnitTest --no-daemon` | **PASS** | `FieldClassifierTest` **8/8**, `NativeVaultSessionConcurrencyTest` **4/4**, `VaultDaoTest` **6/6**, `ExampleUnitTest` **1/1** (**19/19 passed**, 0 skipped) |
| `./gradlew testReleaseUnitTest --no-daemon` | **PASS** | `FieldClassifierTest` **8/8**, `NativeVaultSessionConcurrencyTest` **4/4**, `VaultDaoTest` **6/6**, `ExampleUnitTest` **1/1** (**19/19 passed**, 0 skipped) |
| `./gradlew assembleDebug --no-daemon` | **PASS** | `app-debug.apk` built cleanly |
| `./gradlew bundleRelease --no-daemon` | **PASS (unsigned)** | `app-release.aab` built cleanly (unsigned local build) |
| GitHub Actions (remote) | **NOT VERIFIED** | Branch not pushed |

---

## 7. Backward Compatibility Assessment

- Existing v3+ SQLCipher vaults, v1..v5 schema, recovery keys, biometric unlock, Autofill (`UnlockAndFillActivity` / `SaveCredentialActivity`), and `.strongbox` backups are fully preserved.
- `LocalBackupPlugin.kt` was **not** modified (migration journal and WAL-safe backup snapshots remain in CP-041.3).

---

## 8. Known Risks & Unresolved Issues

1. `listAuditFieldsLegacy()` remains temporarily for `AuditScreen` until CP-041.4 replaces it with native duplicate detection + HIBP k-anonymity preparation.
2. `PasskeyRepository.register()` / `signWith()` throw `native_webauthn_pending_protocol_approval` until WebAuthn protocol decisions (`BE`/`BS` per-credential, multi-device counter) are finalized and approved.
3. `VaultDaoTest` validates SQL/transaction logic against a JVM `FakeDbExecutor`; real SQLCipher instrumentation tests on an Android device/emulator are still needed.

---

## 9. Rollback Procedure

Revert the CP-041.2 commit (`git revert <commit-sha>`) on `hardening/pre-release-recovery` and re-run `npx cap sync android && node scripts/apply-native.mjs`.
