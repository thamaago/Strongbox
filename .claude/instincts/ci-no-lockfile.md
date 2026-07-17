---
slug: ci-no-lockfile
confidence: 0.9
tags: [ci]
---
## Trigger
Workflow CI memakai `npm ci`, atau build gagal di langkah install dengan pesan
lockfile tak ditemukan.
## Action
Pakai `npm install --no-audit --no-fund` tanpa cache npm. Proyek ini sengaja
tak menyimpan package-lock.json.
## Evidence
Kegagalan CI historis: `npm ci` menuntut lockfile → build-apk.yml diperbaiki ke
`npm install`. Terkonfirmasi berulang di sesi-sesi awal.
