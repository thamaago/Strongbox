---
slug: sdk36-16kb-deps
confidence: 0.8
tags: [native, ci, store]
---
## Trigger
Menaikkan target SDK Android, atau menambah dependensi dengan lib native (.so).
## Action
(1) Target SDK Capacitor terikat versi mayor — upgrade mayor Capacitor, jangan
override variables.gradle. (2) Play mewajibkan 16 KB page size utk lib native
pada target 35+: android-database-sqlcipher (≤4.5.4) TIDAK patuh → pakai
net.zetetic:sqlcipher-android (paket net.zetetic.database.sqlcipher,
System.loadLibrary("sqlcipher"), openOrCreateDatabase 5-arg); argon2kt butuh
≥1.6.0. (3) Edge-to-edge dipaksakan → CSS env(safe-area-inset-*) + viewport-fit.
(4) Predictive-back mematikan onBackPressed → enableOnBackInvokedCallback=false
selama masih bergantung event backButton Capacitor.
## Evidence
Migrasi API 34→36 Strongbox (Jul 2026): 4 file Kotlin, gradle, 2 workflow,
manifest. Capacitor docs: "does not support custom target SDK versions".
