# PHASE 02 — Threat Model & Current Boundary Audit (CP-040.1 Revised)

**Checkpoint:** `CP-040.1` (Architecture Safety Revision — Design Only)  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery`  
**Base Commit:** `50b43a6`

---

## 1. Current Key & Database Touchpoint Map

Audit of the actual source code in `native/java/com/strongbox/vault/` and `src/services/` identified every location where DEK, KEK, passwords, TOTP secrets, passkey private keys, or SQLCipher keys are derived, unwrapped, passed, or retained:

| Component | File & Lines | Current Behavior | Security / Integrity Issue |
|---|---|---|---|
| **DEK Generation & Setup** | `VaultCryptoPlugin.kt:74-99` (`setupVault`) | Derives KEK via Argon2id/PBKDF2, generates 32-byte `dek`, stores `unlockedDek = dek.copyOf()`, returns `sqlcipherKeyHex` to JS. | **Boundary Violation:** Raw 256-bit DEK crosses Capacitor bridge as an immutable `String` to WebView/JS. |
| **Password / Biometric / Recovery Unlock** | `VaultCryptoPlugin.kt:104-127, 160-190, 270-288` | Unwraps DEK, stores `unlockedDek` on **Plugin instance**, returns `sqlcipherKeyHex` to JS. | **Boundary Violation + Lifecycle Risk:** Plugin instance is tied to Bridge/Activity lifecycle; `BiometricPrompt` has no lock-generation guard against late callbacks. |
| **v2.0 Migration** | `VaultCryptoPlugin.kt:333-363` & `VaultService.ts:223-238, 373-378` | Returns `rekeyToHex` to JS; JS calls `Db.rekey`, then `Preferences.set(...)`, then `eraseV2Password()` (which targets `CapacitorStorage` instead of `MY_SHARED_PREF`). | **P0 Crash-Loss Risk + Bug:** Rekey and metadata persistence are non-atomic across bridge; crash after `PRAGMA rekey` before `Preferences.set` bricks the vault. Plaintext `MY_SHARED_PREF.password` is never erased. |
| **JS Orchestration** | `VaultService.ts:84,98,109,270,364-372` | Receives `sqlcipherKeyHex` / `rekeyToHex` and forwards it to `Db.open()` / `Db.rekey()`. | **Boundary Violation:** JS/WebView handles raw vault key material. |
| **SQLCipher Bridge** | `SqlCipherPlugin.kt:36,60-86,113-128,139-164` | Stores `openKeyHex: String?`; exposes arbitrary `execute(sql, params)` and `query(sql, params)` to JS; `flush()` ignores `wal_checkpoint(TRUNCATE)` result. | **Boundary Violation + Broad Attack Surface + Silent Backup Risk:** `openKeyHex` cannot be zeroized; arbitrary SQL allows bulk secret/key exfiltration; ignored WAL checkpoint can produce stale backups. |
| **Bulk Secret & TOTP Exposure** | `VaultRepository.ts:135-155, 190-203` | `listSecretFields()` dumps all passwords to JS; `getEntry()` returns all secrets eagerly; `findForSource()` exposes secrets over JS bridge; `totp.ts` pulls raw TOTP secrets into JS. | **Excessive Secret Exposure:** WebView holds bulk passwords, TOTP secrets, and passkey private keys unnecessarily. |
| **Error Reporting** | `SqlCipherPlugin.kt:76,126,185,213` | `call.reject("..._failed: ${e.message}")` forwards raw SQLite exception messages to JS. | **Info Leak Risk:** SQLite errors can disclose SQL statements or schema/data fragments. |
| **Autofill Native Opener** | `BiometricVaultOpener.kt:33-94` | Independently unwraps `vault.wrapBio` and opens a second uncoordinated `SQLiteDatabase` handle. | **Split Ownership:** Uncoordinated concurrent DB handles to `app.db`. |
| **Passkey Bridge** | `PasskeyActivity.kt` & `passkeyBridge.ts` & `passkeyRepository.ts` | Loads headless WebView, queries `private_key_pkcs8` into JS over `SqlCipher.query`. | **Key Exposure in WebView:** Long-term WebAuthn ECDSA private keys enter JS memory. |

---

## 2. Trust Boundaries & Threat Model

```text
+-------------------------------------------------------------------+
| UNTRUSTED / SEMI-TRUSTED: WebView (TypeScript / React UI)         |
|  - Renders UI, receives masked entries, TOTP codes, audit scores  |
|  - Threat: XSS, malicious dependency, WebView memory dump         |
+-------------------------------------------------------------------+
                    |  Capacitor Bridge (Narrow Typed IPC Only)
====================|===============================================
                    v
+-------------------------------------------------------------------+
| TRUSTED COMPUTING BASE (TCB): Native Android / Kotlin             |
|  - NativeVaultSession (Process Singleton, ReentrantLock-guarded)  |
|  - VaultCryptoPlugin / VaultDbPlugin / LocalBackupPlugin          |
|  - NativeWebAuthn / NativeTotp / NativeSecurityAudit              |
|  - StrongboxAutofillService / StrongboxCredentialProviderService  |
|  - AndroidKeyStore (hardware-backed biometric key)                |
|  - SQLCipher C/JNI (256-bit AES-CBC + HMAC-SHA512 encrypted DB)   |
+-------------------------------------------------------------------+
```

### Threats Addressed (Updated for CP-040.1)
- **T1 — Bridge Key Exfiltration:** Eliminated by keeping `unlockedDek` and `SQLiteDatabase` strictly inside `NativeVaultSession`.
- **T2 — Arbitrary SQL & Bulk Secret Dump from JS:** Eliminated by removing `execute`/`query` and `listSecretFieldsForAudit()`, masking `getEntry()` secrets by default, computing TOTP and duplicate/HIBP-prefix checks natively, and keeping `private_key_pkcs8` in native Kotlin.
- **T3 — Unrecoverable Vault on Migration Crash:** Eliminated by pre-rekey `app.db.v2bak` backup, atomic native migration journal (`migration_v2_journal.json`), synchronous `.commit()` of `CapacitorStorage`, and startup recovery.
- **T4 — Concurrent Handle Corruption / Use-After-Close:** Eliminated by `NativeVaultSession.sessionLock` (`ReentrantLock`), generation-tagged `BiometricPrompt` callbacks, and unified Autofill session access.
- **T5 — Silent Backup / Merge Corruption:** Eliminated by validating `PRAGMA wal_checkpoint(TRUNCATE)` result under `sessionLock`, atomic temp-file staging, `app.db.prerestore` rollback, and forced DB reopen if `DETACH` fails.

---

## 3. Security Acceptance Criteria

1. Zero raw key material (`sqlcipherKeyHex`, `rekeyToHex`, `openKeyHex`, `private_key_pkcs8`, TOTP secrets in display mode, bulk passwords in audit) crosses the Capacitor bridge.
2. Zero generic SQL execution (`execute`, `query`) exposed to JS.
3. Crash-safe v2 migration journal & recovery verified via failure-injection tests at every state transition.
4. `NativeVaultSession` `ReentrantLock` + `authGeneration` proven to prevent use-after-close, race conditions, and stale biometric callbacks.
5. `PRAGMA wal_checkpoint(TRUNCATE)` result validated; failed backups never overwrite healthy backups.
6. All `ByteArray`/`CharArray` key buffers zeroized in `finally` / `lock()`; no false claims about wiping immutable `String` objects.
