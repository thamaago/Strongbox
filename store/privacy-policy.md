# Kebijakan Privasi Strongbox / Strongbox Privacy Policy

*Berlaku sejak / Effective: [ISI TANGGAL PUBLISH]* · *Kontak / Contact: [EMAIL ANDA]*

---

## Bahasa Indonesia

**Ringkasan: Strongbox tidak mengumpulkan, menyimpan, menjual, atau membagikan data pribadi Anda. Kami tidak memiliki server. Seluruh data Anda berada di perangkat Anda, terenkripsi.**

### 1. Data yang kami kumpulkan
Tidak ada. Strongbox tidak memiliki akun pengguna, tidak memuat iklan, tidak memakai analitik ataupun pelacak, dan tidak mengirimkan data pribadi apa pun kepada pengembang atau pihak ketiga.

### 2. Penyimpanan data di perangkat
Kredensial, catatan, dan pengaturan Anda disimpan secara lokal dalam basis data terenkripsi (SQLCipher, AES-256). Kunci enkripsi diturunkan dari master password Anda menggunakan Argon2id dan tidak pernah meninggalkan perangkat. Bila buka-cepat biometrik diaktifkan, kunci pembungkus tambahan disimpan di Android Keystore milik perangkat Anda.

### 3. Fitur opsional yang menggunakan jaringan
Strongbox bekerja sepenuhnya offline. Dua fitur opsional berikut menggunakan internet **hanya bila Anda menjalankannya**:

- **Cek kebocoran sandi** — menggunakan API Have I Been Pwned dengan model k-anonymity: hanya 5 karakter pertama dari hash SHA-1 sandi yang dikirim. Sandi Anda, hash lengkapnya, maupun identitas Anda tidak pernah dikirim. Hasilnya diproses sesaat di perangkat dan tidak disimpan oleh kami.
- **Cadangan Google Drive** — bila Anda masuk dengan akun Google Anda sendiri, aplikasi mengunggah **hanya file brankas yang sudah terenkripsi** ke Drive Anda. Kami tidak dapat membaca isinya dan tidak memiliki akses ke akun Google Anda. Login ditangani oleh layanan Google di perangkat.

### 4. Izin aplikasi
- **Internet**: hanya untuk dua fitur opsional di atas.
- **Biometrik**: buka-cepat dengan sidik jari; data biometrik ditangani sistem Android, tidak pernah diakses aplikasi.
- **Layanan Autofill**: mengisi kredensial di aplikasi/situs lain atas perintah Anda; pencocokan paket/domain terjadi di perangkat.

### 5. Penghapusan data
Seluruh data dapat dihapus kapan saja dengan fitur "Reset vault" di aplikasi atau dengan mencopot pemasangan aplikasi. Cadangan di Google Drive Anda dapat dihapus langsung dari Drive.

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
Strongbox works fully offline. Two optional features use the internet **only when you run them**:

- **Password breach check** — uses the Have I Been Pwned API with the k-anonymity model: only the first 5 characters of a password's SHA-1 hash are sent. Your password, its full hash, and your identity are never transmitted. Results are processed ephemerally on-device and are not stored by us.
- **Google Drive backup** — if you sign in with your own Google account, the app uploads **only the already-encrypted vault file** to your Drive. We cannot read it and have no access to your Google account. Sign-in is handled by Google services on the device.

### 4. App permissions
- **Internet**: only for the two optional features above.
- **Biometrics**: fingerprint quick-unlock; biometric data is handled by Android and never accessed by the app.
- **Autofill service**: fills credentials into other apps/sites at your request; package/domain matching happens on-device.

### 5. Data deletion
All data can be erased at any time via "Reset vault" in the app or by uninstalling it. Backups in your Google Drive can be deleted directly from Drive.

### 6. Children
The app is not directed at children under 13 and collects no data from anyone, including children.

### 7. Changes
Changes will be announced on this page and in the app's release notes.
