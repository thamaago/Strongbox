---
description: Tinjau/kelola register temuan (bug, error, celah keamanan)
---
Baca `.claude/temuan.md` dan laporkan:
1. Ringkasan status (berapa BARU/DITUGASKAN/DIPERBAIKI/TERVERIFIKASI per severity).
2. Semua temuan KRITIS/TINGGI yang belum TERVERIFIKASI — ini memblokir rilis.
3. Temuan `DIPERBAIKI` yang menunggu bukti (mis. build CI hijau, uji perangkat).
4. Pola berulang antar-temuan → usulkan instinct baru via `/belajar`.

Bila pengguna meminta perubahan status, hanya `auditor-akhir` yang boleh menulis
ke register; pastikan ada bukti verifikasi sebelum menandai TERVERIFIKASI.
