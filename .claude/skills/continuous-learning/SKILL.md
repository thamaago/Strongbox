---
name: continuous-learning
description: Ekstrak pola berulang dari sesi menjadi "instinct" tersimpan agar tak mengulang kesalahan yang sama. Dipanggil /belajar.
---

# Skill: Continuous Learning (Instincts)

Mengadaptasi pola continuous-learning dari everything-claude-code untuk proyek ini.
Tujuan: pengetahuan yang didapat susah-payah (bug yang diperbaiki, jebakan CI,
keputusan arsitektur) tidak menguap saat sesi berakhir.

## Format instinct
Disimpan di `.claude/instincts/<slug>.md`:
```
---
slug: nama-pendek
confidence: 0.3–0.9   # naik saat terkonfirmasi ulang, turun saat terbantah
tags: [kripto|ci|native|sinkron|ui|store]
---
## Trigger
Kapan pola ini relevan (kondisi yang bisa dikenali di sesi mendatang).
## Action
Apa yang harus dilakukan.
## Evidence
Bukti/insiden yang melahirkannya (file:baris, error, commit).
```

## Alur `/belajar`
1. Tinjau perubahan & percakapan sesi ini.
2. Identifikasi pola yang layak jadi instinct (berulang / mahal bila terlupa).
3. Cek `.claude/instincts/` — bila mirip yang ada, NAIKKAN confidence & perkaya
   Evidence, jangan buat duplikat.
4. Tulis/utak instinct. Confidence awal 0.4–0.5; ≥0.8 = pola mapan.
5. Bila ≥3 instinct saling terkait matang, usulkan konsolidasi jadi skill/rule.

## Prinsip
- Spesifik & bisa ditindaklanjuti; hindari nasihat generik.
- Instinct bertentangan → simpan keduanya dengan Evidence, biarkan confidence
  yang memutuskan seiring waktu.
