---
description: Verifikasi lokal menyeluruh (pengganti build yang tak tersedia)
---
Jalankan dan laporkan hasil:

```bash
# sintaks semua service TS — pakai import() nyata (lihat skill verification-loop,
# instinct verify-import-not-check: `--check` gagal-palsu pada sebagian file)
for f in src/services/*.ts; do
  node --experimental-strip-types -e "import('./$f').catch(e=>{
    if(!/Cannot find (module|package)/.test(e.message)) console.log('$f: '+e.message)})" 2>/dev/null
done
# paritas i18n: setiap kunci muncul tepat 6x (id/en/de/fr/es/pt).
# CATATAN: kamus baru pakai kutip-ganda, regex harus menerima keduanya.
# Saat menambah bahasa, angka 6 di bawah WAJIB ikut dinaikkan.
node -e "const s=require('fs').readFileSync('src/i18n/strings.ts','utf8');const k=[...s.matchAll(/['\"]([a-zA-Z][a-zA-Z0-9_.]+)['\"]:/g)].map(m=>m[1]);const c={};k.forEach(x=>c[x]=(c[x]||0)+1);const bad=Object.entries(c).filter(([,n])=>n!==6);console.log(bad.length?bad:'paritas i18n 6-bahasa ✓')"
# ikon yang dipakai ada di kit
grep -rhoE 'icon=\"[a-zA-Z]+\"|name=\"[a-zA-Z]+\"' src/ui/*.tsx | grep -oE '\"[a-zA-Z]+\"' | tr -d '\"' | sort -u | while read n; do grep -q \"  $n:\" src/ui/kit.tsx || echo \"ikon HILANG: $n\"; done
# keseimbangan kurung file besar + node --check skrip build
node --check scripts/apply-native.mjs
# tidak ada console.log / rahasia ter-log
grep -rn "console\.log" src/ && echo "^ BERSIHKAN" || echo "console.log bersih ✓"
```
Ditambah: keseimbangan `{}()[]` file .tsx/.kt yang diubah, dan YAML workflow
via `python3 -c "import yaml,sys;yaml.safe_load(open('.github/workflows/build-apk.yml'))"`.
