---
slug: verify-import-not-check
confidence: 0.8
tags: [ci, ui]
---
## Trigger
Memverifikasi sintaks file .ts di sandbox (tanpa Gradle/tsc penuh).
## Action
Jangan andalkan `node --experimental-strip-types --check <file>` — bisa GAGAL
PALSU (SyntaxError pada `: type`) untuk file tertentu. Pakai `import()` nyata dan
abaikan error `Cannot find module/package` (itu dependensi @capacitor yang tak
terpasang, bukan bug). Hanya `SyntaxError` yang nyata.
## Evidence
breachCheck.ts dilaporkan "SyntaxError: Unexpected token ':'" oleh --check, padahal
`import()` nyata sukses mengekspor checkMany/checkPassword. Sisa "kegagalan" service
lain semuanya module-not-found @capacitor (offline sandbox), bukan sintaks.
