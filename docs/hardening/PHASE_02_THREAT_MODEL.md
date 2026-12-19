# PHASE 02 — Threat Model & Current Boundary Audit (CP-040)

**Checkpoint:** `CP-040` (Design Only — No Code Modified)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`  
**Base Commit:** `50b43a6`

---

## 1. Current Key & Database Touchpoint Map

Audit of the actual source code in `native/java/com/strongbox/vault/` and `src/services/` identified every location where DEK, KEK, passwords, or SQLCipher keys are derived, unwrapped, passed, or retained:

| Component | File & Lines | Current Behavior | Security Issue |
|---|---|---|---|
| **DEK Generation & Setup** | `VaultCryptoPlugin.kt:74-99` (`setupVault`) | Derives KEK via Argon2id/PBKDF2, generates 32-byte `dek`, stores `unlockedDek = dek.copyOf()`, returns `sqlcipherKeyHex` (`hex(unlockedDek!!)`) to JS. | **Boundary Violation:** Raw 256-bit DEK crosses Capacitor bridge as an immutable `String` to WebView/JS. |
| **Password Unlock** | `VaultCryptoPlugin.kt:104-127` (`unlockWithPassword`) | Unwraps `wrapPw` with KEK, stores `unlockedDek`, returns `sqlcipherKeyHex` to JS. | **Boundary Violation:** Raw DEK exposed to JS. |
| **Biometric Unlock** | `VaultCryptoPlugin.kt:160-190` (`unlockWithBiometric`) | Decrypts `wrapBio` via `AndroidKeyStore` (`BIOMETRIC_STRONG`), stores `unlockedDek`, returns `sqlcipherKeyHex` to JS. | **Boundary Violation:** Raw DEK exposed to JS. |
| **Recovery Unlock** | `VaultCryptoPlugin.kt:270-288` (`unlockWithRecovery`) | Derives KEK from Crockford Base32 recovery key, unwraps `recWrap`, stores `unlockedDek`, returns `sqlcipherKeyHex` to JS. | **Boundary Violation:** Raw DEK exposed to JS. |
| **v2.0 Migration** | `VaultCryptoPlugin.kt:333-363` (`migrateFromV2`) & `VaultService.ts:223-238` | Generates new DEK, returns `rekeyToHex` to JS; JS calls `Db.rekey(oldPw, r.rekeyToHex)` then `Db.open(r.rekeyToHex)`. | **Boundary Violation + Bug:** `rekeyToHex` crosses JS bridge; `VaultService.eraseV2Password()` (`VaultService.ts:373-378`) removes `"password"` from `CapacitorStorage` instead of `MY_SHARED_PREF`, leaving the plaintext v2 password in `MY_SHARED_PREF` until `wipeVault()`. |
| **JS Orchestration** | `VaultService.ts:84,98,109,270,364-372` | Receives `sqlcipherKeyHex` / `rekeyToHex` and forwards it to `Db.open()` / `Db.rekey()`. | **Boundary Violation:** JS/WebView handles raw vault key material. |
| **SQLCipher Bridge** | `SqlCipherPlugin.kt:36,60-86,113-128,139-164` | Stores `openKeyHex: String?` in memory while DB is open; interpolates `openKeyHex` into `ATTACH DATABASE ... KEY "x'$key'"`; exposes arbitrary `execute(sql, params)` and `query(sql, params)` to JS. | **Boundary Violation + Broad Attack Surface:** `openKeyHex` is an immutable `String` (cannot be zeroized); arbitrary SQL from JS allows `SELECT private_key_pkcs8 FROM passkeys`, `PRAGMA`, etc. |
| **Error Reporting** | `SqlCipherPlugin.kt:76,126,185,213` | `call.reject("..._failed: ${e.message}")` forwards raw SQLite exception messages to JS. | **Info Leak Risk:** SQLite error messages can include SQL statements or schema/data fragments. |
| **Autofill Native Opener** | `BiometricVaultOpener.kt:33-94` | Independently reads `vault.wrapBio`, prompts `BiometricPrompt`, unwraps DEK, opens `SQLiteDatabase`, zeroizes `dek` `ByteArray` in `finally`. | **Split Ownership:** Separate DB/key path from `VaultCryptoPlugin`/`SqlCipherPlugin` (though it does NOT cross JS). |
| **Passkey Bridge** | `PasskeyActivity.kt` & `passkeyBridge.ts` | Loads WebView with `?passkey=create\|get`, calls JS `PasskeyRepository` which reads `private_key_pkcs8` over `SqlCipher.query`. | **Key Exposure in WebView:** Private WebAuthn keys are read into JS memory over generic `Db.all`. |

---

## 2. Trust Boundaries & Threat Model

### 2.1 Trust Boundaries

```text
+-------------------------------------------------------------------+
| UNTRUSTED / SEMI-TRUSTED: WebView (TypeScript / React UI)         |
|  - Renders UI, handles user input, TOTP display, password gen     |
|  - Threat: XSS, malicious dependency, WebView inspection/dump     |
+-------------------------------------------------------------------+
                    |  Capacitor Bridge (Structured IPC Only)
====================|===============================================
                    v
+-------------------------------------------------------------------+
| TRUSTED COMPUTING BASE (TCB): Native Android / Kotlin             |
|  - NativeVaultSession (owns unlockedDek + SQLiteDatabase handle)  |
|  - VaultCryptoPlugin / VaultDbPlugin / LocalBackupPlugin          |
|  - StrongboxAutofillService / StrongboxCredentialProviderService  |
|  - AndroidKeyStore (hardware-backed biometric key)                |
|  - SQLCipher C/JNI (256-bit AES-CBC + HMAC-SHA512 encrypted DB)   |
+-------------------------------------------------------------------+
                    |
                    v
+-------------------------------------------------------------------+
| PERSISTENT STORAGE:                                               |
|  - app.db (SQLCipher encrypted)                                   |
|  - CapacitorStorage / SharedPreferences (salt, wrapPw, wrapBio,   |
|    kdf, recSalt, recWrap, recKdf — wrapped blobs only)            |
|  - SAF Backup Folder (.strongbox ZIP: meta.json + app.db)         |
+-------------------------------------------------------------------+
```

### 2.2 Assets to Protect
1. **DEK (256-bit Data Encryption Key)** — unlocks the entire `app.db`.
2. **KEK (256-bit Key Encryption Key)** — derived from master password or recovery key.
3. **Master Password & Recovery Key** — user secrets.
4. **Stored Credentials & TOTP Secrets** (`fields` where `secret=1` or `kind='totp'`).
5. **Passkey Private Keys** (`passkeys.private_key_pkcs8`).

### 2.3 Threats Addressed by Phase 2
- **T1 — Bridge Key Exfiltration:** A compromised WebView/JS context or bridge hook intercepts `sqlcipherKeyHex` / `rekeyToHex` returned by `VaultCryptoPlugin` or passed to `SqlCipherPlugin.open()`.
- **T2 — Arbitrary SQL Execution from JS:** Compromised JS calls `SqlCipher.execute` / `SqlCipher.query` to run `PRAGMA`, dump all secrets/passkey private keys in bulk, or manipulate tombstones/schema.
- **T3 — Persistent Secret Leftover (v2 Migration):** `MY_SHARED_PREF.password` remains on disk after `migrateFromV2()` because `eraseV2Password()` targets the wrong `SharedPreferences` file.
- **T4 — Long-Lived Immutable Key String:** `openKeyHex: String?` in `SqlCipherPlugin` persists in JVM heap until GC even after `close()`, cannot be wiped.
- **T5 — Error-Channel Leakage:** Raw exception strings from SQLite/crypto leak into JS/logs.

---

## 3. Security Acceptance Criteria

Phase 2 implementation (`CP-041`) is acceptable **only** if all criteria below hold:
1. **Zero Key Material Across Bridge:** `VaultCryptoPlugin` and `VaultDbPlugin` never return `sqlcipherKeyHex`, `rekeyToHex`, `dek`, `kek`, or `password` to JS, and never accept `keyHex` or `newKeyHex` from JS.
2. **No Generic SQL Bridge:** `SqlCipher.execute` and `SqlCipher.query` are removed from the public Capacitor bridge; all DB operations are narrow, typed, parameterized native methods.
3. **Native Session Ownership:** `NativeVaultSession` is the sole owner of `unlockedDek` (`ByteArray?`) and `SQLiteDatabase?`; every sensitive operation checks `requireUnlocked()`.
4. **Memory Hygiene (Honest):** `ByteArray` and `CharArray` buffers holding DEK/KEK/password are explicitly zeroized in `finally` blocks and on `lock()`; no false claim is made about wiping immutable `String` objects.
5. **Backward Compatibility:** Existing v3+ vaults, v2.0 migration (`MY_SHARED_PREF` properly cleared!), recovery keys, biometric unlock, `.strongbox` backups, and SAF sync/merge continue to work without data loss.
6. **Sanitized Errors:** Bridge rejections return fixed error codes (e.g., `vault_locked`, `invalid_password`, `db_error`), never raw SQL or key bytes.
