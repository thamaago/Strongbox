# Security Policy

## Reporting a Vulnerability

Strongbox Vault is a local-first, privacy-first Android password manager. If you discover a security vulnerability, **please do not open a public GitHub issue**.

Instead, report it privately by email:

- **Email:** `tmdigitalshop.id@gmail.com`
- **Subject:** `[SECURITY] Strongbox Vault — <brief summary>`

Please include:
- A clear description of the issue and potential impact.
- Steps to reproduce or a proof of concept (without real user credentials).
- Affected version/commit SHA and Android version/device (if applicable).

We aim to acknowledge reports promptly and coordinate a fix before public disclosure.

## Supported Versions

Only the latest release and active hardening branch (`main` / `hardening/pre-release-recovery`) receive security updates.

## Out of Scope

- Findings requiring physical access to an already unlocked device.
- Passkey/WebAuthn interoperability items currently documented as pending protocol review.
- Reports against the deprecated legacy Capacitor 6 build workflow (`build-apk-legacy.yml`).
