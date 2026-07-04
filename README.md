# Handoff: Strongbox "Brass Refined" UI Upgrade

## Overview
A full visual + UX upgrade of Strongbox (React + Capacitor password manager, `src/ui/`). It keeps the existing graphite + brass identity but refines it, and restructures navigation around a **bottom tab bar** (Vault · Generate · Checkup · Settings) instead of header icon buttons. 11 screens cover every view in the current codebase.

## About the Design Files
The file in this bundle (`Strongbox Brass Refined — Full App.dc.html`) is a **design reference created in HTML** — a static hi-fi mockup, not production code. The task is to **recreate these designs in the existing React + Capacitor codebase** (`src/ui/*.tsx`, `src/ui/theme.css`), reusing its existing services (`VaultService`, `VaultRepository`, `ClipboardSvc`), i18n (`src/i18n/strings.ts` — add new keys for new copy), and the `kit.tsx` icon set (stroke 1.8, round caps — extend it with the new icons listed below).

## Fidelity
**High-fidelity.** Colors, typography, spacing, radii, and copy are final. Recreate pixel-perfectly, mapping values onto CSS variables in `theme.css`.

## Design Tokens (update `theme.css`)
Most tokens already exist; values below are the canonical set used in the mocks.

Colors:
- `--bg` #131519 (app background) · unlock screens use `radial-gradient(120% 60% at 50% -10%, #1E222B 0%, #131519 55%)`
- `--panel` #1B1E25 with overlay `linear-gradient(180deg, rgba(255,255,255,.02), transparent 40%)`
- `--panel-border` #2B2F38 · `--border-strong` #363B45
- `--input-bg` #23272F
- `--text` #ECEEF2 · `--muted` #888F9C · `--faint` #5C6270 · `--ghost` #3A424D
- `--brass` #CBA45E · `--brass-hi` #E3C489 · brass gradient: `linear-gradient(180deg,#E3C489,#CBA45E)` · text on brass: #241A08
- brass tint bg `rgba(203,164,94,.14)` · brass tint border `rgba(203,164,94,.25)`
- `--ok` #6FB58A · `--warn` #D9A556 · `--alert` #DB7359
- tab bar bg #0F1114 (opaque), top border #2B2F38

Typography:
- Headings/buttons/labels: **Space Grotesk** (600 headings, letter-spacing -0.015em to -0.02em; 500–700 elsewhere)
- Body: **Inter** (400–600)
- Credentials, domains, eyebrows, numbers: **JetBrains Mono**
- Eyebrow style: mono 11px, uppercase, letter-spacing .2em–.24em, brass
- Scale: h1 28–30px, screen title 24px, sub-screen title 17px, list title 16px, body 15px, sub 13px, tab label 11px, TOTP code 28px

Spacing & shape:
- Screen padding 20px (unlock screens 28px); card radius 16–18px; input/button radius 12px; item icon tile radius 11–12px; chips fully rounded (99px)
- Buttons min-height 48px; icon buttons 40–44px; list rows padding 14px 16px
- Shadows: FAB `0 10px 30px rgba(0,0,0,.4)`; biometric button `0 14px 34px rgba(203,164,94,.25)`

## Navigation Change (biggest structural edit)
Replace `Dashboard`'s header icon buttons (shield/generator/groups/lock) with a **fixed bottom tab bar**, rendered when unlocked:
- Tabs: Vault (lock icon), Generate (sparkle), Checkup (shield, with red count badge when audit issues > 0), Settings (sliders)
- Active tab: #E3C489, weight 600; inactive: #888F9C, weight 500
- Bar: opaque #0F1114, 1px top border #2B2F38, padding 10px 8px + safe-area bottom (~22px)
- Generator and Checkup become top-level tabs (drop their back buttons; header becomes eyebrow "Tools" + 24px title)
- Lock action moves to a 44px bordered icon button in the Vault header (top right)
- FAB (add entry) sits above the tab bar: 56px, radius 18px, brass gradient, bottom offset ≈ tab bar height + 16px

## Screens

### 01 Create vault (UnlockScreen, mode `setup`)
Centered column: seal emblem (110px double ring — solid #2B2F38 outer, dashed brass inner — with 54px brass-tinted open-lock tile), eyebrow "STRONGBOX", h1 "Create your vault", sub "One master password protects everything. It never leaves this device." Password field (mono) + live strength bar (5px, green fill + mono label), repeat field, brass "Create vault" button. Footer mono caption: "AES-256 · Argon2id · offline by default".

### 02 Unlock (mode `unlock`) — biometric-first
Same seal (132px, closed lock). h1 "Welcome back", sub "Touch the sensor to open your vault." Centerpiece: **84px circular brass-gradient fingerprint button** with glow shadow, caption "Fingerprint · unlocks in one touch". Below: password input, ghost "Open with password" button, brass text link "Forgot master password?". When no biometrics: hide fingerprint button, promote password input.

### 03 Recovery (`recovering` state)
Brass key-icon tile, h1 "Forgot master password?". Recovery key input (mono, placeholder `XXXX-XXXX-XXXX-XXXX`), brass "Unlock with recovery key" button. **Danger zone card**: bg `rgba(219,115,89,.06)`, border `rgba(219,115,89,.35)`, red eyebrow "DANGER ZONE — RESET VAULT", warning copy, type-DELETE confirm input, outlined red "Erase vault & start over" button. Ghost "Back to unlock".

### 04 Vault home (Dashboard)
Header: eyebrow "VAULT · {n} ITEMS" + 24px "Strongbox" title, lock icon button right. Search input (radius 14px, bg #1B1E25). Group filter chips (active: brass border + tint; inactive: #2B2F38 border). **New: Favorites section** — mono section label, 2-up cards (icon tile, name, mono "Copy password →" hint) for favorite entries. "All items" panel list: 42px brass-tinted initial tile, Space Grotesk 16px title, mono 13px domain, and a **40px copy icon button per row** (replaces chevron — one-tap password copy with clipboard auto-clear). FAB + tab bar as above.

### 05 Entry detail
Header: back, favorite star (brass when set), edit (pencil). Centered identity: 64px initial tile, 24px title, mono "domain · group". **Quick-action row (new)**: 3 equal cards — Copy user, Copy pass, Autofill — 19px brass icon + 12px label. Fields panel: Username row (label 12px muted, mono value, copy button) / Password row (masked dots, eye + copy buttons) / TOTP row: 28px mono code + **44px countdown ring** (`conic-gradient(#6FB58A {pct}%, #23272F 0)` with inner disc showing seconds). Notes card. Footer mono caption: "Last changed 3 months ago · strong". Delete moves to the editor.

### 06 Entry editor
Header: X (close), "Edit credential", brass "Save" pill (40px). Stacked labeled fields: Name, Website (mono), Username (mono), Password — label row has brass "✦ Generate" link, input has brass-tinted border when generated, strength bar below. Group = chip selector (Work/Personal/Finance + dashed "+ New"). TOTP secret input with QR-scan icon (brass). Notes textarea (min 88px). Red text button "Delete credential" at bottom (confirm dialog).

### 07 Generator (tab)
Hero result card: brass-tinted border, 21px mono password with **symbols/digits tinted brass**, strength bar + mono "very strong · ~105 bits", brass "Copy" button + 52px regenerate icon button. Mode segmented row: Random / Passphrase / PIN (chip-style, radius 12px). Length card: title + brass mono value, slider (6px track #23272F, brass filled portion, 22px brass-gradient thumb). Toggle panel: Uppercase, Digits, Symbols, Avoid ambiguous (toggle: 46×28px pill; on = brass border/tint + brass knob right; off = #363B45 border + #888F9C knob left). Copy triggers clipboard auto-clear countdown.

### 08 Security checkup (tab)
**Vault health card**: 88px score ring (conic green over #23272F, inner disc with 24px score), title "Vault health", sub "9 of 12 passwords are safe. Fix 3 issues to reach 100." Score = safe/total × 100. **Needs attention panel** (single merged list, replaces separate weak/reused sections): rows with tinted initial tile (red for weak `rgba(219,115,89,.12)`, amber for reused `rgba(217,165,86,.12)`), issue text in the tint color, and an outlined brass **"Fix" pill** (opens entry editor with generator focused). **Data breaches card**: passive status row — green check tile, "No breaches found", sub "Checked 2h ago · hashes only, on-device", refresh icon button (replaces the big explainer + button).

### 09 Settings (tab)
Three groups:
1. Security card: Unlock with biometrics (icon tile + toggle), Change master password (sub: "Last changed 6 months ago"), Recovery key (sub: "No recovery key yet — create one"). Icon tiles 38px brass-tinted.
2. "BACKUP & DATA" panel: Sign in with Google (sub: "Sync encrypted vault to Drive — encrypted file only"), Export to file (".sbx backup"), Import ("From .sbx or CSV — Chrome, Bitwarden, LastPass").
3. "PREFERENCES" panel: value-inline rows — Auto-lock "1 minute", Clear clipboard "30 seconds", Language "English", Manage groups "3 groups". Tapping opens a picker sheet (fewer taps than the current full-list radio panels).

### 10 Manage groups
Header: back, title, brass-tinted "+" button (44px). Panel list: 40px initial tile, name + "{n} entries" sub, per-row edit (pencil, bordered) and delete (trash, red-bordered) icon buttons. Caption below: "Tap a name to rename. Deleting a group moves its entries to another group." Inline rename input on tap (existing behavior). Cannot delete last group.

### 11 Change master password
Header: back + title. Info banner (brass tint): "The vault will be re-encrypted with the new password. Biometric unlock is re-enrolled automatically." Fields: Current password (masked), New password + strength bar, Repeat. Brass button **"Re-encrypt vault"**.

## Interactions & Behavior
- Copy actions (rows, quick actions, generator) → toast + clipboard auto-clear per setting
- TOTP ring animates continuously (30s period); code + ring update on rollover
- Checkup badge on tab = weak + reused + breached count; hidden at 0
- Auto-lock warning stays as the existing bottom banner (`lock-warn`), shown above the tab bar
- Press states: buttons scale ~0.98, 120ms ease-out; screen transitions: 200ms fade/slide
- Unlock success: seal switches to open-lock icon, 450ms delay before dashboard (existing behavior)
- All touch targets ≥ 44px (icon buttons 40px inside 44px+ hit area)

## State Management
No new services needed. New UI state: active tab (`vault | generate | checkup | settings`), favorites already exist on entries (surface top 2–4 in the Favorites row), audit issue count for the badge (reuse `AuditScreen` analysis, computed on unlock and after entry saves).

## New icons for kit.tsx
fingerprint, sparkle/generate (4-point star), copy, refresh, qr, x-close, chevron-right (exists), check (exists), key (exists), trash (exists), pencil/edit (exists). Keep viewBox 24 / stroke 1.8 / round caps.

## Assets
No image assets — all icons are inline SVG line icons. Fonts: Space Grotesk, Inter, JetBrains Mono (bundle locally for Capacitor; don't load from Google Fonts at runtime).

## Performance & Compatibility (lightweight, low-memory, old→new Android)
The design was deliberately kept cheap to render. Implementation requirements:

**Rendering budget**
- No image assets anywhere — all icons are inline SVG (viewBox 24). No PNG/JPG backgrounds, no blur/`backdrop-filter`, no large box-shadows on scrolling lists (the panel cards use 1px borders + flat fills only; the two big shadows are on static unlock-screen elements).
- Gradients are limited to small elements (buttons, FAB, seal) and one subtle per-card overlay; all are simple 2-stop `linear-gradient` — cheap on old GPUs. If a low-end device profile still struggles, the `rgba(255,255,255,.02)` card overlay can be dropped with no visible loss.
- Animate ONLY `transform` and `opacity` (press scale, screen fade/slide). Never animate box-shadow, filter, or layout properties. The TOTP ring updates once per second (repaint a 44px circle), not per frame.
- Lists are plain DOM rows — with vault sizes in the hundreds, virtualize the Vault list (e.g. simple windowing) above ~200 entries; below that, don't add the complexity.

**Memory**
- Fonts: bundle **subset WOFF2** locally (Space Grotesk 500/600/700, Inter 400/500/600, JetBrains Mono 400/500 — latin subset only). Do not load from Google Fonts at runtime; do not ship TTF. Expected total < 300 KB.
- Keep only the active tab's screen mounted; unmount inactive tabs (state is cheap to recompute from the repository). Audit analysis runs once on unlock + after saves — cache the result, don't recompute per render.
- No new JS dependencies for this redesign — everything is achievable with existing React + CSS. Reject any suggestion to add animation/UI libraries.

**Old-Android WebView compatibility**
- Capacitor 6 ⇒ minSdk 22–23; the effective floor is the **WebView version**, not the OS. Avoid CSS features that fail on WebView ~80 and older or provide fallbacks:
  - `conic-gradient` (TOTP ring, health ring): supported from Chrome 69 — OK, but wrap in `@supports` with an SVG `stroke-dasharray` circle fallback if targeting anything older.
  - Don't use `:has()`, container queries, `subgrid`, `text-wrap: pretty`, or `oklch()` — stick to flex/grid + hex/rgba as specced in this doc.
  - Safe-area: use `env(safe-area-inset-bottom, 22px)` with the fallback value.
- Test matrix: one Android 8–9 device (or emulator with old system WebView), one mid-range Android 12, one current Android. Verify: unlock < 1.5s after biometric, tab switches < 100ms, no jank scrolling a 100-entry vault.
- APK size: the redesign adds no native deps. Keep R8/proguard on; the only size change should be the subset fonts.

## Files
- `Strongbox Brass Refined — Full App.dc.html` — the hi-fi reference, 11 phone frames labeled 01–11 (open in a browser; each frame is 390×844).
- `screenshots/01-create-vault.png` … `11-change-master-password.png` — one PNG per screen, named to match the sections above.
