---
slug: autofill-save-intentsender
confidence: 0.8
tags: [native]
---
## Trigger
Meluncurkan Activity dari Service (AutofillService, WorkManager, dsb).
## Action
Jangan `startActivity()` langsung — Android 10+ (API 29) memblokir
background-activity-launch secara DIAM-DIAM (tanpa error, activity tak pernah
muncul). Untuk autofill save: `callback.onSuccess(pendingIntent.intentSender)`
(API 28+) agar OS yang meluncurkan. PendingIntent pembawa data sensitif →
FLAG_IMMUTABLE.
## Evidence
Audit autofill: onSaveRequest memakai startActivity → dialog simpan tak akan
muncul di mayoritas perangkat nyata (API 29+). Silent failure, tak tertangkap
pengujian emulator lama.
