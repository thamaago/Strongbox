---
slug: sync-unlock-gate
confidence: 0.75
tags: [sinkron, ui]
---
## Trigger
Menambah operasi yang menimpa/menulis app.db (pull sinkron, restore, import)
yang bisa berjalan bersamaan dengan unlock.
## Action
Blokir tombol unlock/biometrik selama operasi berlangsung
(`disabled={busy || syncBlocking}`). Membuka SQLCipher di atas file yang sedang
ditulis = risiko korupsi/error.
## Evidence
Audit sinkron: UnlockScreen mengevaluasi pull saat terkunci; tombol unlock semula
hanya `disabled={busy}` → bisa membuka DB saat pull menimpanya. Ditambah gerbang
`syncBlocking = checking|conflict|syncBusy`.
