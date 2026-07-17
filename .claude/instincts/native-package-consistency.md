---
slug: native-package-consistency
confidence: 0.85
tags: [native, ci]
---
## Trigger
Menambah/rename file Kotlin, mengubah alias Keystore, nama WorkManager, atau
folder Drive.
## Action
Grep SELURUH `native/` untuk nama tersebut sebelum menyerahkan; ketidakcocokan
antar-file menyebabkan kegagalan diam-diam (biometrik/backup tak jalan tanpa
error jelas). Sinkronkan `apply-native.mjs` + `node --check`.
## Evidence
Rebrand pocket→strongbox: alias `strongbox_dek_bio_v1` harus identik di 2 file;
paket `com.strongbox.vault` di 13 file + path di apply-native.mjs.
