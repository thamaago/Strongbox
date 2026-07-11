---
slug: esm-hook-cjs
confidence: 0.85
tags: [ci, native]
---
## Trigger
Menulis script Node (hook, tool) di proyek yang package.json-nya `"type":"module"`.
## Action
Beri ekstensi `.cjs` bila memakai `require`/CommonJS, atau tulis sebagai ESM.
File `.js` akan diperlakukan ESM dan `require` melempar diam-diam (hook gagal
tanpa pesan).
## Evidence (tambahan)
Tampilan backslash lewat cat/grep/sed di rantai tool TIDAK bisa dipercaya
(kadang tampak ganda padahal tunggal, dan sebaliknya). Kebenaran mutlak:
`[ord(c) for c in segmen]` di Python. Saat menulis regex ke file, paling aman
hindari backslash sama sekali (kelas karakter `[.]`, anchor literal seperti `:`).

## Evidence
Hook `check-edit.js` senyap total padahal logika benar — sebabnya package.json
bertipe module. Solusi: rename ke `.cjs`. Juga: regex heredoc gampang ter-mangling,
pakai kelas karakter `[.]` alih-alih `\.`.
