---
slug: native-write-sync-marker
confidence: 0.8
tags: [sinkron, native]
---
## Trigger
Kode NATIVE menulis langsung ke vault DB (autofill save, atau jalur native baru).
## Action
Kontrak sinkron mensyaratkan SEMUA mutasi menandai `sync.lastWrite`. Jalur JS
lewat `SyncState.touch()`; jalur native wajib menulis SharedPreferences
"CapacitorStorage" key "sync.lastWrite" = now. Tanpa ini, data dari jalur native
tidak pernah ter-push ke perangkat lain.
## Evidence
Audit modul lama: SaveCredentialActivity menulis kredensial via SQLCipher tanpa
menyentuh penanda → kredensial hasil autofill tak tersinkron. Fix: markSyncDirty().
