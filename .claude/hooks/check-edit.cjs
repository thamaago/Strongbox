#!/usr/bin/env node
// Hook PostToolUse (Edit/Write): peringatan dini, tidak pernah memblokir.
// Membaca payload JSON dari stdin, memeriksa file yang baru diedit.
// Catatan gaya: regex memakai kelas karakter [.] agar bebas backslash
// (tahan terhadap mangling shell/heredoc saat file ini disalin-salin).
let raw = '';
process.stdin.on('data', (d) => (raw += d));
process.stdin.on('end', () => {
  try {
    const p = JSON.parse(raw);
    const fp = (p && p.tool_input && p.tool_input.file_path) || '';
    if (!/[.](ts|tsx|kt)$/.test(fp)) return process.exit(0);
    const fs = require('fs');
    if (!fs.existsSync(fp)) return process.exit(0);
    const src = fs.readFileSync(fp, 'utf8');
    const warns = [];
    if (/[.](ts|tsx)$/.test(fp) && /console[.]log/.test(src))
      warns.push('console.log terdeteksi - dilarang di proyek password manager');
    if (/[.]kt$/.test(fp) && /Log[.][dive][(]/.test(src))
      warns.push('android.util.Log terdeteksi - pastikan TIDAK memuat rahasia');
    if (/pocket/i.test(src))
      warns.push('kata "pocket" muncul - brand lama, seharusnya sudah tidak ada');
    if (/Math[.]random[(][)]/.test(src))
      warns.push('Math.random() - pakai CSPRNG untuk apa pun yang menyentuh keamanan');
    if (warns.length)
      console.error('[strongbox-hook] ' + fp + String.fromCharCode(10) + ' - ' + warns.join(String.fromCharCode(10) + ' - '));
  } catch (e) { /* jangan pernah gagal keras */ }
  process.exit(0);
});
