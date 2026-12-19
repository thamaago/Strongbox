# PHASE 02.2 — Final Architecture Safety Clarifications (CP-040.2)

**Checkpoint:** `CP-040.2` (Documentation & Validation Planning Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`

---

## 1. Changes from `CP-040.1`

1. **Migration Journal Integrity (`P0`):** Added `version: 1` strict schema validation, Keystore-backed HMAC-SHA256 (`strongbox_journal_hmac_v1`) separating crash-atomicity (`tmp`+`fsync`+`rename`) from cryptographic integrity, mandatory `backupSha256` verification before every recovery, and non-destructive `migration_state_ambiguous` hold on tampered/malformed/disagreeing state.
2. **Enforced 9-Step Migration Ordering (`P0`):** Specified exact durability ordering with synchronous `CapacitorStorage` `.commit()` + read-back verification before `CLEANUP_PENDING` and `MY_SHARED_PREF` removal.
3. **WAL & Backup Safety (`P1`):** Removed reliance on `db.close()` alone; mandated `PRAGMA wal_checkpoint(TRUNCATE)` `(busy==0 && (log==0 || checkpointed==log))` + `app.db-wal` empty check + `app.db.snap` verification, aborting backup rather than copying an unverified snapshot.
4. **WebAuthn Protocol Compliance (`P1`):** Replaced naive suffix matching with `PublicSuffixDatabase` registrable-domain + DAL `apk-key-hash` validation, explicitly set `BE = 0, BS = 0`, verified DER ECDSA + `fmt: "none"` + `sign_count` semantics, and gated compatibility claims on interoperability + Android 14+ device tests.
5. **Session Lifecycle Test Expansion (`P1`):** Added all 9 concurrency, crash-recovery, handle-invalidation, and multi-entry-point coordination scenarios.

---

## 2. Remaining Assumptions & Limitations

1. **`sqlcipher-android:4.7.2` Key Overload:** Compile-time check in `CP-041` will confirm whether `SQLiteDatabase.openOrCreateDatabase` accepts `byte[]` or requires a transient `String` (which cannot be deterministically wiped in JVM).
2. **Keystore HMAC Availability:** Assumes `AndroidKeyStore` `HmacSHA256` (`API 23+`, matching `minSdk = 24`) is available for `strongbox_journal_hmac_v1`.
3. **Device-Dependent Gates:** Physical-device tests remain required for Autofill (`StrongboxAutofillService`), Credential Manager (`PasskeyActivity` Android 14+), and 2-device SAF sync.

---

## 3. WebAuthn Compliance Checklist (For `CP-041` / Phase 5)

- [ ] `ProviderCreateCredentialRequest` / `ProviderGetCredentialRequest` parsed & `ES256 (-7)` enforced
- [ ] Web `https` + `PublicSuffixDatabase` RP ID validation (no bare suffix match)
- [ ] Android `callingAppInfo.packageName` + signing cert DAL verification + `android:apk-key-hash:` origin
- [ ] Exact base64url `challenge` & `clientDataJSON` serialization
- [ ] `authenticatorData`: `rpIdHash`, `UP=1`, `UV=1` (after `BIOMETRIC_STRONG`), `BE=0`, `BS=0`
- [ ] CBOR COSE_Key (EC2 P-256) + `fmt: "none"` attestationObject
- [ ] DER `SHA256withECDSA` signature & monotonic `sign_count` (`+1` / `MAX` on merge)
- [ ] Interoperability test vectors + Android 14+ physical device pass

---

## 4. Final Implementation Acceptance Criteria (`CP-041`)

`CP-041` is complete only when:
1. All static boundary checks pass (zero `sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `execute`, `query`, `listSecretFieldsForAudit`).
2. `npm run typecheck`, `npm test`, `./gradlew testDebugUnitTest`, `./gradlew testReleaseUnitTest`, `./gradlew assembleDebug`, and `./gradlew bundleRelease` pass.
3. All new Kotlin unit tests covering `CP-040.2` (journal integrity/crash-injection, `sessionLock` concurrency, WAL/backup abort, WebAuthn compliance, secret minimization, native TOTP/audit, `FieldClassifierTest`) pass.
4. Zero existing tests deleted; zero production data/schema/encryption formats broken.
