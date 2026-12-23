# PHASE 01 — CI/CD Recovery (Checkpoint CP-039)

**Checkpoint:** `CP-039`  
**Date:** 2026-12-19  
**Branch:** `hardening/pre-release-recovery` (branched from `main` @ `fb3a64490ae63ea5548ca2185098e7b0d2795b6f`)  
**Remote Push:** Not pushed (awaiting explicit user authorization)

---

## 1. Changed Files

| File | Change Summary | Status |
|---|---|---|
| `package-lock.json` | Generated deterministic lockfile matching `package.json` (`npm install --package-lock-only`) | Added |
| `scripts/apply-native.mjs` | Copies `native/test/com/strongbox/vault` into `android/app/src/test/kotlin/com/strongbox/vault` and fails loudly if missing | Modified |
| `native/strongbox.gradle` | Fixed `android.sourceSets.test.kotlin.srcDirs` from non-existent `'test'` (`android/app/test`) to `'src/test/kotlin'` | Modified |
| `.github/workflows/build-apk.yml` | Replaced deprecated `android-actions/setup-android@v3` (`sdkmanager tools`) with runner `cmdline-tools` SDK setup; switched `npm install` → `npm ci` | Modified |
| `.github/workflows/release-aab.yml` | Replaced deprecated `android-actions/setup-android@v3` with runner `cmdline-tools` SDK setup; switched `npm install` → `npm ci` | Modified |
| `.github/workflows/build-apk-legacy.yml` | Replaced deprecated `android-actions/setup-android@v3` with runner `cmdline-tools` SDK setup; switched initial `npm install` → `npm ci` | Modified |
| `docs/hardening/PHASE_00_BASELINE.md` | Baseline report (CP-038) | Added |
| `docs/hardening/PHASE_01_CI_RECOVERY.md` | This CI recovery report (CP-039) | Added |

---

## 2. Root Causes & Fixes

### 2.1 Dependency Reproducibility
- **Root Cause:** `package-lock.json` was absent from the repository and workflows ran `npm install`, causing non-deterministic dependency resolution.
- **Fix:** Generated `package-lock.json` without upgrading `package.json` ranges and switched `build-apk.yml`, `release-aab.yml`, and `build-apk-legacy.yml` to `npm ci --no-audit --no-fund`.

### 2.2 GitHub Actions Android SDK Setup Failure
- **Root Cause:** `android-actions/setup-android@v3` failed in CI runs `47457372750` (`build-apk.yml`) and `47457375902` (`release-aab.yml`) on `ubuntu-latest` because it invokes `sdkmanager tools`, and Google removed the legacy `tools` package (`Warning: Failed to find package 'tools'`, exit code 1).
- **Fix:** Removed `android-actions/setup-android@v3` and used the runner's pre-installed `cmdline-tools` `sdkmanager` to accept licenses and install `"platforms;android-36"`, `"build-tools;36.0.0"`, `"platform-tools"` (and API `34` / `34.0.0` for `build-apk-legacy.yml`), while exporting `ANDROID_HOME` and `ANDROID_SDK_ROOT`.

### 2.3 Native Unit Tests Silently Skipped (`NO-SOURCE`)
- **Root Cause:** `native/strongbox.gradle` (applied from `android/app/build.gradle`) configured `test.java.srcDirs += 'test'` and `test.kotlin.srcDirs += 'test'`, which resolved to non-existent `android/app/test`. Meanwhile, `scripts/apply-native.mjs` only copied `native/java/...`, `AndroidManifest.xml`, and `res/`, never copying `native/test/`. Both `testDebugUnitTest` and `testReleaseUnitTest` skipped `:app:compile*UnitTestKotlin` with `NO-SOURCE` and only ran Capacitor's `ExampleUnitTest`.
- **Fix:** Updated `scripts/apply-native.mjs` to copy `native/test/com/strongbox/vault` into `android/app/src/test/kotlin/com/strongbox/vault`, and updated `native/strongbox.gradle` to reference `'src/test/kotlin'`. Preserved `ExampleUnitTest` untouched.

---

## 3. Verification Results

### 3.1 Local Verification (Clean `android/` Regeneration)

| Check | Command | Status | Evidence |
|---|---|---|---|
| Clean dependency install | `npm ci --no-audit --no-fund` | **PASS** | `added 209 packages`, exit code `0` |
| TypeScript check | `npm run typecheck` | **PASS** | `tsc --noEmit`, 0 errors |
| Vitest suite | `npm test` | **PASS** | 9 test files, 127 passed, 1 skipped (`importXml.test.ts`) |
| Web production build | `npm run build` | **PASS** | `vite build`, 80 modules transformed |
| Android platform & overlay | `rm -rf android && npx cap add android && npx cap sync android && node scripts/apply-native.mjs` | **PASS** | `[apply-native] copied Kotlin unit tests`, Capacitor `8.6.3` → Kotlin `2.2.20`, SDK `36` |
| Debug unit tests | `./gradlew testDebugUnitTest --no-daemon --stacktrace` | **PASS** | `:app:compileDebugUnitTestKotlin` compiled; `FieldClassifierTest`: **8/8 passed**; `ExampleUnitTest`: **1/1 passed** |
| Release unit tests | `./gradlew testReleaseUnitTest --no-daemon --stacktrace` | **PASS** | `:app:compileReleaseUnitTestKotlin` compiled; `FieldClassifierTest`: **8/8 passed**; `ExampleUnitTest`: **1/1 passed** |
| Debug APK build | `./gradlew assembleDebug --no-daemon --stacktrace` | **PASS** | `android/app/build/outputs/apk/debug/app-debug.apk` (`25M`) |
| Release AAB build (local unsigned) | `./gradlew bundleRelease --no-daemon --stacktrace` | **PASS (unsigned)** | `android/app/build/outputs/bundle/release/app-release.aab` (`13M`, **not Play Store ready** — no release signing keystore) |

### 3.2 Proof of `FieldClassifierTest` Execution

- **`testDebugUnitTest`** (`android/app/build/test-results/testDebugUnitTest/TEST-com.strongbox.vault.FieldClassifierTest.xml`):
  `tests="8" skipped="0" failures="0" errors="0"`
  Executed cases: `passwordFromInputTypeOnly`, `noPasswordGuessOnNonSecureInput`, `htmlWebViewSignals`, `usernameFromEmailInputType`, `nonTextNoStrongSignalIsNone`, `textFallbackUsername`, `emptyIsNone`, `officialHintWins`.
- **`testReleaseUnitTest`** (`android/app/build/test-results/testReleaseUnitTest/TEST-com.strongbox.vault.FieldClassifierTest.xml`):
  `tests="8" skipped="0" failures="0" errors="0"`
  Executed the exact same 8 test cases with 0 failures and 0 skipped.

### 3.3 GitHub Actions Verification

| Workflow | Status | Notes |
|---|---|---|
| `build-apk.yml` (on `hardening/pre-release-recovery`) | **NOT VERIFIED / BLOCKED** | Branch `hardening/pre-release-recovery` has not been pushed to remote (per rule: no push without explicit authorization). Previous run `47457372750` on `main` (`fb3a644`) **FAILED** at `Setup Android SDK`. |
| `release-aab.yml` (on `hardening/pre-release-recovery`) | **NOT VERIFIED / BLOCKED** | Branch not pushed; additionally, release signing secrets are not configured in GitHub Secrets. Previous run `47457375902` on `main` (`fb3a644`) **FAILED** at `Setup Android SDK`. |

---

## 4. Release Signing Audit

`gh secret list -R thamaago/Strongbox` returned **no configured repository secrets**. Before `release-aab.yml` can produce a Play-Store-ready signed AAB, the repository owner must configure these GitHub Actions Secrets:
- `ANDROID_KEYSTORE_B64` (required): Base64-encoded release `.jks`/`.keystore`
- `ANDROID_KEYSTORE_PASS` (required): Keystore password
- `ANDROID_KEY_ALIAS` (required): Signing key alias
- `ANDROID_KEY_PASS` (required): Key password
- `ANDROID_DEBUG_KEYSTORE_B64` (optional, for `build-apk.yml` / `build-apk-legacy.yml`): Fixed debug keystore for consistent debug SHA-1

No signing secrets or keystores were generated or committed.

---

## 5. Remaining Risks & Next Steps

1. **Remote CI Verification Pending Push:** Once `hardening/pre-release-recovery` (or merged PR to `main`) is pushed with user authorization, trigger `build-apk.yml` (and `release-aab.yml` after secrets are set) to confirm green execution on GitHub-hosted `ubuntu-latest` runners.
2. **Next Phase (PHASE 2 — CP-040):** Investigate and design the native-owned cryptographic & SQLCipher database boundary (removing `sqlcipherKeyHex` / `openKeyHex` exposure across the JS bridge), and **stop to present the design for review before implementation**.
