---
slug: i18n-parity
confidence: 0.9
tags: [ui]
---
## Trigger
Menambah teks tampilan apa pun.
## Action
Tambahkan kunci ke KEDUA kamus (id & en) di `src/i18n/strings.ts`. Verifikasi
tiap kunci baru: `grep -c "'kunci'"` = 2. Nama kunci lama kadang beda dari dugaan
(mis. `gen.opt.upper`, bukan `gen.upper`) — grep dulu sebelum merujuk.
## Evidence
GeneratorScreen merujuk `gen.upper` yang tak ada (0 kemunculan); kunci sebenarnya
`gen.opt.upper`. Tertangkap oleh cek paritas.
