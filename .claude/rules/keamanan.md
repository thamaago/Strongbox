# Aturan Keamanan — selalu berlaku

Proyek ini password manager: standar bukti, bukan niat.

1. **Rahasia tidak pernah bocor ke saluran mana pun**: tidak ada `console.log`/`Log.d`
   berisi password, DEK, token, kunci pemulihan, atau isi field secret — bahkan
   sementara "untuk debug". Hook akan memperingatkan; hapus sebelum commit.
2. **DEK tetap di native.** JS hanya memegang hex kunci DB dari plugin. Jangan
   pernah menurunkan/menyimpan materi kunci di JS/Preferences.
3. **SQL selalu terparametrisasi** — termasuk klausa `IN` (bangun placeholder
   `?,?,?`, jangan interpolasi).
4. **CSPRNG saja** untuk hal acak (`crypto.getRandomValues` via util yang ada);
   dilarang `Math.random` untuk apa pun yang menyentuh keamanan.
5. **Jaringan hanya dua fitur opt-in**: HIBP (prefiks 5 hex SHA-1, tidak lebih)
   dan Drive (file terenkripsi utuh saja). Fitur baru yang menyentuh jaringan =
   diskusikan dulu, jangan implementasi diam-diam.
6. **Perubahan kripto/migrasi/backup** membutuhkan: penjelasan dampak pada data
   lama, jalur mundur (rollback), dan verifikasi restore lintas-versi.
7. Setelah perubahan berarti pada services/native: tawarkan **audit 5-putaran**
   (`/audit`) — pola bug historis proyek ini: duplikasi scrobble-style race,
   `finally` terlepas, koneksi DB pasca-migrasi, mutex/deadlock, kehilangan data
   saat restore.
