---
name: verification-loop
description: Loop verifikasi lokal pengganti build (tak ada Gradle di sandbox). Dipanggil /verifikasi.
---

# Skill: Verification Loop

Build sesungguhnya hanya di GitHub Actions. Sebelum menyerahkan perubahan,
jalankan loop ini; laporkan hasil ringkas.

## Langkah
1. **Sintaks/tipe TS services** — `--check` TIDAK andal untuk semua file (kadang
   gagal palsu pada file tanpa `import`). Metode benar: coba `import()` nyata dan
   ABAIKAN error `Cannot find module/package` (itu dependensi `@capacitor/*` yang
   memang tak terpasang di sandbox — bukan bug). Hanya `SyntaxError` yang nyata.
   ```bash
   for f in src/services/*.ts; do
     node --experimental-strip-types -e "import('./$f').catch(e=>{
       if(!/Cannot find (module|package)/.test(e.message)) console.log('$f: '+e.message)})" 2>/dev/null
   done   # output kosong = semua sintaks bersih
   ```
2. **Web build** (bila ada perubahan UI berat): `npm run build`
3. **Paritas i18n**: setiap kunci muncul 2× (id+en).
4. **Ikon**: semua `name=/icon=` dipakai ada di `kit.tsx`.
5. **Overlay**: `node --check scripts/apply-native.mjs`.
6. **Rahasia**: tak ada `console.log` di `src/`; tak ada `Log.d` memuat rahasia.
7. **Keseimbangan kurung** `{}()[]` pada file .tsx/.kt yang diubah.
8. **YAML workflow** valid.
9. **Kontrak sinkron**: mutasi repository baru memanggil `SyncState.touch()`.
10. **Back-button**: layar/panel baru mendaftarkan `useBack`.

## Prinsip
Sumber kebenaran build = log CI. Jangan pernah menulis "build berhasil" dari sini.
Bila satu langkah gagal, perbaiki sebelum lanjut — jangan menumpuk.
