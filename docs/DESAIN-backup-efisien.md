# Desain teknis: backup efisien (dedup + kompaksi)

Status: **SPEC — belum diimplementasikan.** Untuk fase native terverifikasi
berikutnya. Tidak mengubah perilaku sampai diterapkan + lolos CI + device-verify.

Tujuan: menghentikan penumpukan backup di penyimpanan perangkat/cloud tanpa
mengorbankan keandalan restore, pada arsitektur backup **whole-file terenkripsi**
Strongbox (satu `app.db` SQLCipher per berkas `.strongbox`).

Konteks kode aktual (LocalBackupPlugin.kt):
- `writeBackupZip(ctx, os)` — menulis ZIP { meta.json, app.db }. Sudah menghitung
  `sha = sha256File(dbFile)` (streaming, 8 KB, hemat RAM) dan menaruhnya di meta.
- `runAutoLocal(ctx)` — auto-backup: buat `strongbox-auto-<tgl>.strongbox`, rotasi KEEP=7.
- `runAutoSyncPush(ctx)` — tulis/timpa `strongbox-sync.strongbox` tunggal.
- `sha256File(file)` — util SHA-256 streaming yang sudah ada.

Karena DB terenkripsi = entropi tinggi, **kompresi ZIP hampir nol manfaat**.
Pengurangan datang dari dua arah: (A) jangan tulis salinan identik; (B) perkecil
sumbernya.

---

## Bagian A — Deduplikasi (skip-if-unchanged) — DAMPAK TERTINGGI, RISIKO RENDAH

### Ide
Sebelum menulis backup ke SAF (operasi lambat, apalagi bila folder di cloud),
hitung "kunci-dedup" dari isi vault. Bila sama dengan backup terakhir untuk
target itu **dan** berkas target masih ada → **lewati penulisan sepenuhnya**.

### Kunci-dedup (BENAR secara korektnes)
```
dedupKey = SHA256( dbSha  + "|" + salt + "|" + wrapPw + "|" + kdf )
  dbSha = sha256File(app.db)          // sudah ada
  salt/wrapPw/kdf = prefs vault.*     // sudah dibaca writeBackupZip utk meta
```
**Kenapa material kunci ikut:** ganti master password me-*rewrap* DEK →
`wrapPw` berubah TAPI byte `app.db` bisa TIDAK berubah (bila DEK/DB tak di-rekey).
Dedup pada `dbSha` saja akan salah melewati backup, meninggalkan `meta.wrapPw`
lama → restore dgn password baru GAGAL. Menyertakan salt/wrapPw/kdf menutup ini.
(Bila implementasi rekey-DB saat ganti password → dbSha pun berubah; tetap benar.)

### Algoritma (di `runAutoLocal` dan `runAutoSyncPush`, SEBELUM buka stream SAF)
```
val key = dedupKey(ctx)
val prefKey = "backup.dedup.<target>"   // "auto" atau "sync"
val last = prefs.getString(prefKey, null)
if (key == last && targetMasihAda()) {
    return SKIP                          // TIDAK ada tulis SAF sama sekali
}
... writeBackupZip(...) seperti biasa ...
prefs.edit().putString(prefKey, key).apply()
return WROTE
```
- `targetMasihAda()`:
  - auto: **selalu** dianggap "tak perlu cek" untuk keputusan lewati-buat-baru
    (melewati = tak membuat berkas dated baru; tak ada yang hilang). Cukup dedupKey.
  - sync: cek `findChildDocId(SYNC_FILE) != null`. Bila SYNC_FILE terhapus manual,
    JANGAN lewati (tulis ulang) meski hash sama.
- `<target>` terpisah agar skip auto & sync independen.
- Pertama kali (last == null) → selalu tulis.

### Efisiensi
- **Kasus tak-berubah (paling umum untuk backup periodik):** biaya = 1× baca lokal
  `app.db` untuk hash (cepat, ~ms untuk DB sandi kecil) + **menghindari upload SAF/
  cloud yang lambat**. Ini penghematan I/O terbesar.
- **Kasus berubah:** hash (1× baca) + tulis seperti sekarang. `writeBackupZip`
  sudah menghitung sha; agar tak menghitung 2×, refaktor kecil: hitung `dbSha`
  sekali di pemanggil, oper ke `writeBackupZip` (parameter opsional) agar dipakai
  ulang.
- **Bonus:** langsung menetralkan gejala T-058 (pilih-folder di vault kosong
  menulis backup kosong berulang → kini hash sama → dilewati, tak makan slot rotasi).

### Batas jujur
- Dedup TIDAK mengganti retensi. Bila vault berubah tiap hari, tetap ada 1 backup
  berubah/hari → butuh retensi bertingkat (Bagian C).

---

## Bagian B — Kompaksi DB (VACUUM) — PERKECIL SUMBER

SQLite/SQLCipher menyisakan halaman bebas setelah entri dihapus/diedit; berkas
hanya membesar. Kompaksi memadatkannya → tiap salinan whole-file lebih kecil.

### ⚠️ KEAMANAN — WAJIB DIVERIFIKASI DI PERANGKAT SEBELUM DIPAKAI
`VACUUM INTO 'file'` pada SQLCipher **bisa menghasilkan berkas PLAINTEXT** bila
target tak di-key dengan benar (perilaku bergantung versi). Backup plaintext =
kebocoran total vault. Karena itu:
- **Opsi B1 (disukai bila terbukti aman): `VACUUM INTO`** menghasilkan salinan
  terenkripsi TERPADAT tanpa menyentuh DB hidup. HANYA dipakai bila device-verify
  membuktikan output terenkripsi (buka hasilnya tanpa key HARUS gagal; header
  bukan `SQLite format 3\0` polos).
- **Opsi B2 (aman-default): `VACUUM` in-place** memadatkan DB hidup (tetap
  terenkripsi karena DB yang sama), lalu backup berkasnya seperti biasa.
  Kekurangan: menulis-ulang DB hidup (butuh koneksi terbuka + ~2× ruang sesaat).

Rekomendasi: **default B2** (dijamin terenkripsi); naikkan ke B1 hanya setelah
device-verify header terenkripsi.

### Kapan menjalankan (EFISIEN — jangan VACUUM tiap backup)
VACUUM itu I/O berat (~1× ukuran DB). Jalankan HANYA bila benar-benar berguna:
```
val pageCount = PRAGMA page_count
val freeCount = PRAGMA freelist_count
val wasteRatio = freeCount.toDouble() / pageCount
if (unlocked && wasteRatio > 0.25) runVacuum()   // ambang mis. 25% terbuang
```
- `PRAGMA freelist_count`/`page_count` sangat murah (baca header) → cek dulu.
- Hanya saat **unlocked** (butuh koneksi SQLCipher; worker latar saat terkunci
  melewati VACUUM → backup app.db apa adanya).
- Gabung dgn dedup: hanya relevan saat konten berubah.

### Kopling arsitektur
`LocalBackupPlugin` membaca `app.db` sebagai BERKAS (tak memegang koneksi). VACUUM
butuh koneksi (di `SqlCipherPlugin`). Tambah metode:
```
SqlCipher.compact(): { pageCount, freeCount, vacuumed: Boolean }
  // jalankan cek wasteRatio; bila > ambang & mode B2 → PRAGMA VACUUM;
  // (mode B1 → VACUUM INTO <cacheDir>/compact.db, kembalikan path)
```
Alur backup: bila unlocked → panggil `SqlCipher.compact()` lebih dulu; lalu
`writeBackupZip` membaca app.db (B2) atau berkas terpadat (B1). Bila `compact`
gagal → **fallback diam ke app.db apa adanya** (jangan pernah gagalkan backup
karena kompaksi gagal). Bersihkan temp di `finally`.

### Efisiensi
- Cek waste ratio ~gratis; VACUUM hanya saat >25% terbuang → jarang, tapi saat
  jalan memberi penyusutan nyata.
- Untuk DB sandi (tanpa lampiran berkas), ukuran kecil → VACUUM cepat.

---

## Bagian C — Retensi bertingkat (pelengkap, ringkas)

Ganti KEEP=7 datar (FIFO — rentan "error menular ke semua backup terbaru") dengan
GFS ringan, mis. simpan **3 harian + 2 mingguan + 1 bulanan** (referensi praktik
KeePass/GFS). Dapat diatur pengguna (jumlah/umur/ukuran-total). Rotasi **hapus-lunak**
ke subfolder `.trash` (bukan hapus permanen) agar rotasi tak langsung memusnahkan —
juga meredam T-058. Detail terpisah; utamakan A+B dulu.

---

## Testabilitas (mengikuti pola FieldClassifier yang sudah terbukti)

Ekstrak KEPUTUSAN murni ke unit tanpa dependensi Android/DB → uji di CI + cermin TS:
```
object BackupPolicy {
  fun shouldWrite(lastKey: String?, newKey: String, targetExists: Boolean): Boolean
  fun shouldVacuum(pageCount: Long, freeCount: Long, unlocked: Boolean,
                   thresholdRatio: Double = 0.25): Boolean
}
```
- Uji Kotlin (JUnit, `testReleaseUnitTest` — sudah jadi gate di CP-038) +
  cermin TS (vitest). Kasus: pertama-kali, tak-berubah, ganti-password (key
  berubah), target-hilang, waste di bawah/atas ambang, terkunci.
- Bagian yang butuh **device-verify**: skip SAF nyata, output VACUUM terenkripsi
  (Opsi B1!), ukuran backup mengecil, restore backup-terpadat tetap utuh.

## Kompatibilitas & migrasi
- Format `.strongbox` TIDAK berubah (tetap ZIP {meta.json(version:1), app.db}).
  app.db hanya lebih padat → backup lama tetap bisa direstore, backup baru tetap
  bisa direstore versi lama. Tak perlu naik versi meta.
- Pref baru `backup.dedup.*` — absen = perlakukan sbg pertama-kali (aman).

## Urutan penerapan (WAJIB)
1. Selesaikan konfirmasi bug restore (T-056/T-058) via log.
2. CI hijau (lima+ perubahan native yang menumpuk terverifikasi).
3. Implement A (dedup) — paling aman, dampak terbesar.
4. Implement B2 (VACUUM in-place, terjamin terenkripsi) + device-verify ukuran.
5. Opsional naik ke B1 hanya bila device-verify output VACUUM INTO terenkripsi.
6. C (retensi bertingkat) menyusul.

## Ringkas efisiensi
| Perubahan | Biaya no-change | Biaya on-change | Hemat |
|---|---|---|---|
| A Dedup | 1× baca lokal (hash) | sama spt sekarang | hindari upload SAF/cloud identik |
| B VACUUM | cek pragma (~gratis) | VACUUM hanya bila >25% terbuang | tiap salinan lebih kecil |
