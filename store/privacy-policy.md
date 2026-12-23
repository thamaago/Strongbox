# Kebijakan Privasi Strongbox / Strongbox Privacy Policy

*Berlaku sejak / Effective: 31 Desember 2026 (December 31, 2026)* · *Kontak / Contact: tmdigitalshop.id@gmail.com*

---

## Bahasa Indonesia

**Ringkasan: Strongbox tidak mengumpulkan, menyimpan, menjual, atau membagikan data pribadi Anda. Kami tidak memiliki server. Seluruh data Anda berada di perangkat Anda, terenkripsi.**

### 1. Data yang kami kumpulkan
Tidak ada. Strongbox tidak memiliki akun pengguna, tidak memuat iklan, tidak memakai analitik ataupun pelacak, dan tidak mengirimkan data pribadi apa pun kepada pengembang atau pihak ketiga.

### 2. Penyimpanan data di perangkat
Kredensial, catatan, dan pengaturan Anda disimpan secara lokal dalam basis data terenkripsi (SQLCipher, AES-256). Kunci enkripsi diturunkan dari master password Anda menggunakan Argon2id dan tidak pernah meninggalkan perangkat. Bila buka-cepat biometrik diaktifkan, kunci pembungkus tambahan disimpan di Android Keystore milik perangkat Anda.

### 3. Fitur opsional yang menggunakan jaringan
Strongbox bekerja sepenuhnya offline. Fitur jaringan bersifat **opsional** dan hanya berjalan saat Anda memicunya:

- **Cek kebocoran sandi (opsional)** — menggunakan API Have I Been Pwned dengan model k-anonymity langsung dari lapisan native: hanya 5 karakter pertama dari hash SHA-1 sandi yang dikirim melalui HTTPS. Sandi Anda, hash lengkapnya, maupun identitas Anda tidak pernah dikirim. Hasilnya diproses di perangkat dan hanya metadata status audit non-rahasia yang disimpan lokal.
- **Verifikasi tautan aplikasi/situs (Digital Asset Links)** — bila diperlukan untuk verifikasi sumber Autofill/kredensial terhadap domain web terkait.

**Cadangan & sinkronisasi folder pilihan pengguna (SAF):**
Strongbox tidak memiliki fitur login Google maupun integrasi OAuth. Cadangan terenkripsi (`.strongbox`) ditulis hanya ke **folder lokal atau folder aplikasi cloud yang Anda pilih sendiri** melalui dialog sistem Android (Storage Access Framework / SAF). Bila Anda memilih folder yang dikelola aplikasi pihak ketiga (mis. Google Drive, Dropbox, OneDrive, Nextcloud, atau Syncthing), sinkronisasi jaringan sepenuhnya ditangani oleh aplikasi tersebut sesuai kebijakan privasinya.

### 4. Izin aplikasi
- **Internet**: hanya untuk cek kebocoran sandi opsional (HIBP k-anonymity) dan verifikasi Digital Asset Links.
- **Biometrik**: buka-cepat dengan sidik jari/biometrik; data biometrik ditangani sistem Android, tidak pernah diakses aplikasi.
- **Layanan Autofill**: mengisi kredensial di aplikasi/situs lain atas perintah Anda; pencocokan paket/domain terjadi di perangkat.

### 5. Penghapusan data
Seluruh data di perangkat dapat dihapus kapan saja dengan fitur "Reset vault" di aplikasi atau dengan mencopot pemasangan aplikasi. File cadangan `.strongbox` yang Anda simpan di folder pilihan (lokal atau layanan cloud pihak ketiga) dapat Anda hapus langsung dari folder tersebut.

### 6. Anak-anak
Aplikasi ini tidak ditujukan untuk anak di bawah 13 tahun dan tidak mengumpulkan data dari siapa pun, termasuk anak-anak.

### 7. Perubahan kebijakan
Perubahan akan diumumkan melalui halaman ini dan catatan rilis aplikasi.

---

## English

**Summary: Strongbox does not collect, store, sell, or share your personal data. We operate no servers. All of your data stays on your device, encrypted.**

### 1. Data we collect
None. Strongbox has no user accounts, shows no ads, uses no analytics or trackers, and transmits no personal data to the developer or any third party.

### 2. On-device storage
Your credentials, notes, and settings are stored locally in an encrypted database (SQLCipher, AES-256). The encryption key is derived from your master password using Argon2id and never leaves the device. If biometric quick-unlock is enabled, an additional wrapping key is held in your device's Android Keystore.

### 3. Optional network features
Strongbox works fully offline. Network features are **optional** and only run when triggered:

- **Password breach check (optional)** — uses the Have I Been Pwned API with the k-anonymity model directly from native code: only the first 5 characters of a password's SHA-1 hash are sent over HTTPS. Your password, its full hash, and your identity are never transmitted. Results are processed on-device and only non-secret audit status metadata is stored locally.
- **App/website link verification (Digital Asset Links)** — used when verifying Autofill/credential sources against associated web domains.

**User-chosen folder backup & sync (SAF):**
Strongbox has no Google sign-in or OAuth integration. Encrypted backups (`.strongbox`) are written only to a **local folder or cloud-synced folder you explicitly choose** through Android's system picker (Storage Access Framework / SAF). If you choose a folder managed by a third-party app (e.g., Google Drive, Dropbox, OneDrive, Nextcloud, or Syncthing), any network transfer is handled by that app under its own privacy policy.

### 4. App permissions
- **Internet**: only for the optional password breach check (HIBP k-anonymity) and Digital Asset Links verification.
- **Biometrics**: fingerprint/biometric quick-unlock; biometric data is handled by Android and never accessed by the app.
- **Autofill service**: fills credentials into other apps/sites at your request; package/domain matching happens on-device.

### 5. Data deletion
All on-device data can be erased at any time via "Reset vault" in the app or by uninstalling it. Encrypted `.strongbox` backup files saved to your chosen folder (local or third-party cloud) can be deleted directly from that folder.

### 6. Children
The app is not directed at children under 13 and collects no data from anyone, including children.

### 7. Changes
Changes will be announced on this page and in the app's release notes.
