# PHASE 00 — Repository Baseline & Checkpoint (CP-038)

**Checkpoint:** `CP-038`  
**Date:** 2026-12-19  
**Repository:** `https://github.com/thamaago/Strongbox`  
**Branch:** `main`  
**Commit SHA:** `fb3a64490ae63ea5548ca2185098e7b0d2795b6f` (`fix backup problem`)  
**Working Tree:** Clean (no tracked files modified; `android/`, `dist/`, `node_modules/` are gitignored)

---

## 1. Environment & Toolchain Details

| Component | Version / Value | Source |
|---|---|---|
| Node.js | `v22.23.5` | VM runtime |
| npm | `12.2.2` | VM runtime (`package-lock.json` absent in repo) |
| JDK | OpenJDK `21.0.13.0.3` (Temurin 21 in CI) | VM runtime / `.github/workflows/*.yml` |
| Android SDK | `platforms;android-36`, `build-tools;35.0.0` (local), `36.0.0` (CI) | `/opt/android-sdk` |
| Capacitor | `@capacitor/core` `8.6.3` (`^8.0.0` in `package.json`) | `node_modules/@capacitor/core/package.json` |
| Android Gradle Plugin | `8.13.0` | Generated `android/build.gradle` |
| Gradle Wrapper | `8.14.3` | Generated `android/gradle/wrapper/gradle-wrapper.properties` |
| Kotlin Gradle Plugin | `2.2.20` | Patched by `scripts/apply-native.mjs` |
| `compileSdk` / `targetSdk` / `minSdk` | `36` / `36` / `24` | `android/variables.gradle` |
| SQLCipher | `net.zetetic:sqlcipher-android:4.7.2@aar` | `native/strongbox.gradle` |
| Argon2 KDF | `com.lambdapioneer.argon2kt:1.6.0` | `native/strongbox.gradle` |
| JUnit (JVM unit tests) | `junit:junit:4.13.2` | `native/strongbox.gradle` & `android/variables.gradle` |

---

## 2. Repository Inventory Summary

- **Workflows (`.github/workflows/`)**:
  - `build-apk.yml` (push/PR to `main`, `workflow_dispatch`)
  - `release-aab.yml` (tags `v*`, `workflow_dispatch`)
  - `build-apk-legacy.yml` (`workflow_dispatch`, Capacitor 6 / SDK 34 fallback)
- **Native Kotlin (`native/java/com/strongbox/vault/`)**: 20 `.kt` files (`VaultCryptoPlugin.kt`, `SqlCipherPlugin.kt`, `LocalBackupPlugin.kt`, `StrongboxAutofillService.kt`, `FieldClassifier.kt`, `StrongboxCredentialProviderService.kt`, `UnlockAndFillActivity.kt`, `SaveCredentialActivity.kt`, `PasskeyActivity.kt`, `DigitalAssetLinksVerifier.kt`, `BiometricVaultOpener.kt`, `BackupWorker.kt`, `MainActivity.kt`, `StrongboxApp.kt`, `SetupPlugin.kt`, `DiagnosticsPlugin.kt`, `DiagnosticsReceiver.kt`, `AutofillDiagnostics.kt`, `BuildTokens.kt`).
- **Native Unit Tests (`native/test/com/strongbox/vault/`)**: `FieldClassifierTest.kt` (8 `@Test` methods).
- **TypeScript (`src/`)**: 23 service files (`src/services/*`), 2 i18n files (`src/i18n/*`), 13 UI files (`src/ui/*`).
- **Vitest (`tests/`)**: 9 test files (`entryUsername.test.ts`, `fieldClassifier.logic.test.ts`, `generator.test.ts`, `importCsv.test.ts`, `importSpass.test.ts`, `importXml.test.ts`, `mergeSync.test.ts`, `totp.test.ts`, `webauthn.test.ts`).

---

## 3. Baseline Test Commands & Results

| Check | Command | Result | Notes |
|---|---|---|---|
| TypeScript typecheck | `npm run typecheck` (`tsc --noEmit`) | **PASS** | 0 errors |
| Vitest unit tests | `npm test` (`vitest run`) | **PASS** | 9 files, 127 passed, 1 skipped (`importXml.test.ts`) |
| Web build | `npm run build` (`vite build`) | **PASS** | `dist/` built cleanly |
| Capacitor + overlay | `npx cap add android && npx cap sync android && node scripts/apply-native.mjs` | **PASS** | Detected Capacitor `8.6.3` → Kotlin `2.2.20`, SDK `36` |
| Kotlin compile (debug/release) | `./gradlew :app:compileDebugKotlin :app:compileReleaseKotlin` | **PASS** | Compiled with Kotlin `2.2.20`, JVM target `21` |
| Android unit tests (debug) | `./gradlew testDebugUnitTest --info` | **PSEUDO-PASS (GAP)** | `:app:compileDebugUnitTestKotlin NO-SOURCE`; only ran `com.getcapacitor.myapp.ExampleUnitTest` (`1 test`), **not** `FieldClassifierTest` |
| Android unit tests (release) | `./gradlew testReleaseUnitTest --info` | **PSEUDO-PASS (GAP)** | Task exists & runs, but `:app:compileReleaseUnitTestKotlin NO-SOURCE`; only ran `ExampleUnitTest` (`1 test`), **not** `FieldClassifierTest` |
| Debug APK | `./gradlew assembleDebug` | **PASS (local)** | `android/app/build/outputs/apk/debug/app-debug.apk` (25 MB) |
| Release AAB | `./gradlew bundleRelease` | **PASS (local, unsigned)** | `android/app/build/outputs/bundle/release/app-release.aab` (13 MB, no release keystore) |
| GitHub Actions (`build-apk.yml`) | `gh workflow run build-apk.yml --ref main` (Run `47457372750`) | **FAIL** | Failed at `Setup Android SDK` (`android-actions/setup-android@v3` → `sdkmanager tools` exit code 1) |
| GitHub Actions (`release-aab.yml`) | `gh workflow run release-aab.yml --ref main` (Run `47457375902`) | **FAIL** | Failed at `Setup Android SDK` (`android-actions/setup-android@v3` → `sdkmanager tools` exit code 1) |

---

## 4. Known Failures & Verified Findings

1. **CI/CD Broken (`P0`)**:
   - `android-actions/setup-android@v3` fails on `ubuntu-latest` because it invokes `sdkmanager tools`, and Google removed the legacy `tools` package (`Warning: Failed to find package 'tools'`).
   - `package-lock.json` is not committed; workflows use `npm install` instead of `npm ci`, making dependency resolution non-deterministic.
   - `ANDROID_KEYSTORE_*` secrets are not configured in GitHub repository secrets.
2. **Native Unit Tests Silently Skipped (`P0`)**:
   - `native/strongbox.gradle` sets `test.java.srcDirs += 'test'` and `test.kotlin.srcDirs += 'test'` relative to `android/app/` (which resolves to non-existent `android/app/test`), while `scripts/apply-native.mjs` never copies `native/test/`.
   - Both `testDebugUnitTest` and `testReleaseUnitTest` report `NO-SOURCE` for Kotlin tests and only execute Capacitor's boilerplate `ExampleUnitTest`. `FieldClassifierTest.kt` is never compiled or executed.
3. **Cryptographic Boundary Exposure (`P0/P1`)**:
   - Confirmed in `VaultCryptoPlugin.kt` (lines 91, 118, 179, 282), `VaultService.ts` (lines 84, 98, 109, 270, 364–365), and `SqlCipherPlugin.kt` (lines 36, 70, 84, 143): `sqlcipherKeyHex` is returned across the Capacitor bridge to JavaScript and stored in `SqlCipherPlugin.openKeyHex`.
4. **UX & Privacy/Docs Findings (`P1/P2`)**:
   - `src/ui/Dashboard.tsx` line 164: search filters only `e.title` and `e.domain`, omitting `e.username`.
   - `src/ui/Dashboard.tsx` line 306: favorite cards call `copyEntryPassword(e.id)` directly on tap instead of opening credential details.
   - `src/ui/theme.css` line 5: imports Google Fonts from `https://fonts.googleapis.com/...` (external network request in WebView).
   - `store/privacy-policy.md` (lines 21, 29, 53, 61) still references Google Drive / Google Sign-In, contradicting `store/data-safety.md` and `store/release-checklist.md` (OAuth/Google Drive removed in v1.1.0).

---

## 5. Unverified Components

- **Autofill** (`StrongboxAutofillService`, `UnlockAndFillActivity`, `SaveCredentialActivity`, DAL verification): not tested on a physical Android device.
- **Passkeys / Credential Manager** (`StrongboxCredentialProviderService`, `PasskeyActivity`): not tested end-to-end on Android 14+ physical device.
- **Backup / SAF Sync**: no automated Android/Kotlin integration tests for `LocalBackupPlugin.kt`; no two-device SAF sync test run.
- **Signed Release AAB**: no production keystore configured in GitHub Secrets; signed `bundleRelease` not verified.

---

## 6. Risks

- **Silent Regression Risk (High)**: `FieldClassifierTest.kt` is not running in CI, giving false confidence on `testDebugUnitTest` / `testReleaseUnitTest`.
- **Release Blocker (High)**: GitHub Actions cannot build APKs or AABs while `setup-android@v3` fails on `sdkmanager tools`.
- **Key Exposure Surface (High)**: Raw SQLCipher key (`sqlcipherKeyHex`) crosses into WebView/JS memory.
- **Store Rejection / Compliance Risk (Medium-High)**: `store/privacy-policy.md` contradicts actual app behavior (claims Google Drive/Sign-In).

---

## 7. Recommended Execution Sequence

1. **PHASE 1 (CP-039) — CI/CD Recovery**: Commit `package-lock.json`, switch CI to `npm ci`, fix `setup-android` in workflows (use pre-installed Android SDK on `ubuntu-latest` or `cmdline-tools` without legacy `tools`), fix `native/strongbox.gradle` / `scripts/apply-native.mjs` so `FieldClassifierTest.kt` is actually compiled and executed in `testDebugUnitTest` & `testReleaseUnitTest`, verify locally & on GitHub Actions.
2. **PHASE 2 (CP-040 / CP-041) — Cryptographic Boundary Hardening**: Design and review native-owned DB & key lifecycle (stop & present design before implementation), then implement and test.
3. **PHASE 3 (CP-042) — Autofill Reliability**: Harden & expand `FieldClassifierTest.kt` and Autofill domain/security checks; produce physical-device test matrix.
4. **PHASE 4 (CP-043) — Data Integrity, Backup & Sync**: Add regression tests for backup/restore/sync/merge/passkey preservation and atomic replacement safeguards.
5. **PHASE 5 (CP-044) — Passkey Validation**: Audit Credential Manager, RP ID/origin/challenge/counter handling, and document device-verification boundary.
6. **PHASE 6 (CP-045) — Privacy & Security Review**: Align `store/privacy-policy.md`, review Google Fonts bundling, audit manifest/permissions/logging/clipboard.
7. **PHASE 7 (CP-046) — UX Quality Fixes**: Fix Dashboard search (include username), favorite card tap (open details), accessibility/keyboard/touch targets, add UI tests.
8. **PHASE 8 (CP-047) — Release Readiness**: Full release checklist audit, 16 KB page alignment & SDK 36 verification, final verification matrix.
