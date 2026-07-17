---
description: Kerjakan tugas lewat tim subagen berwilayah, ditutup audit akhir wajib
---
Kerjakan permintaan pengguna dengan **tim subagen**:

1. **Petakan** tugas ke wilayah yang tersentuh (lihat tabel kepemilikan di CLAUDE.md).
   Sebutkan agen mana saja yang akan bekerja dan mengapa.
2. **Delegasikan** ke tiap agen pemilik. Agen HANYA menyentuh wilayahnya; kebutuhan
   lintas-wilayah disampaikan sebagai permintaan eksplisit ke agen pemiliknya,
   bukan dikerjakan sendiri.
3. Kumpulkan **Catatan Handoff** dari tiap agen (apa berubah, invarian tersentuh,
   apa yang perlu diuji di perangkat).
4. **WAJIB**: panggil subagen `auditor-akhir` untuk meninjau hasil GABUNGAN —
   fokus pada retakan antar-wilayah. Auditor mencatat temuan ke `.claude/temuan.md`.
5. Bila vonis `TERTAHAN`: kembalikan temuan ke agen pemiliknya, perbaiki, audit ulang.
   Bila `LULUS`: panggil subagen `riwayat-versi` untuk mencatat checkpoint baru di
   `.claude/riwayat-versi.md` (titik rollback bila muncul error nanti), perbarui
   CHANGELOG, re-zip deliverable, laporkan ke pengguna termasuk apa yang TIDAK
   bisa diverifikasi dari sandbox.

Pekerjaan tidak boleh dinyatakan selesai tanpa vonis auditor **dan** checkpoint
riwayat-versi.
