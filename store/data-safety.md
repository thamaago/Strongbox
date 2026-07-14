# Formulir Data Safety (Play Console) — Jawaban

Isi di: Play Console → App content → Data safety.

## Ringkasan jawaban
| Pertanyaan | Jawaban |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |
| Is all of the user data collected by your app encrypted in transit? | (muncul bila menjawab Yes — tidak relevan) |
| Do you provide a way for users to request that their data is deleted? | Ditampilkan di kebijakan privasi: reset vault / uninstall |

**Dasar jawaban "No":**
- Tidak ada data yang dikirim ke pengembang: tanpa akun, analitik, iklan, crash reporting pihak ketiga.
- **Cek kebocoran (HIBP)**: prefiks 5 karakter hash SHA-1 dikirim via HTTPS dan diproses sesaat (ephemeral). Sesuai definisi Play, data yang diproses secara *ephemeral* dan bukan pengenal pribadi tidak wajib dideklarasikan sebagai "collected". Fitur ini juga opsional dan diinisiasi pengguna.
- **Backup & sinkron**: file terenkripsi ditulis ke **folder yang dipilih pengguna sendiri** lewat dialog sistem (SAF) atas perintah pengguna. App tidak punya akun, tidak memakai OAuth, dan tidak pernah menghubungi server pengembang. Bila pengguna memilih folder yang dikelola app cloud (Drive/Dropbox/dll.), app cloud itulah yang mentransfer — di luar cakupan app ini.

## Bagian "Security practices" (ditampilkan di listing)
- Data is encrypted in transit: **Yes** (semua lalu lintas opsional memakai HTTPS)
- You can request that data be deleted: **Yes** (reset vault di app / hapus berkas cadangan di folder pilihan / uninstall)

## Catatan
Bila kelak menambahkan crash reporting/analitik apa pun, formulir ini WAJIB diperbarui.
