#!/usr/bin/env node
// Hook SessionStart: muat instinct confidence tinggi + pengingat invarian.
// Output ke stdout menjadi konteks tambahan di awal sesi.
const fs = require('fs');
const path = require('path');
try {
  const dir = path.join('.claude', 'instincts');
  const lines = ['[strongbox-devkit] Instinct aktif (confidence >= 0.8):'];
  if (fs.existsSync(dir)) {
    for (const f of fs.readdirSync(dir)) {
      if (!f.endsWith('.md')) continue;
      const src = fs.readFileSync(path.join(dir, f), 'utf8');
      const conf = parseFloat((src.match(/confidence:\s*([0-9.]+)/) || [])[1] || '0');
      const slug = (src.match(/slug:\s*(\S+)/) || [])[1] || f.replace('.md', '');
      const action = (src.split('## Action')[1] || '').split('##')[0].trim().split(String.fromCharCode(10))[0];
      if (conf >= 0.8) lines.push(' - [' + conf + '] ' + slug + ': ' + action);
    }
  }
  lines.push('Ingat: edit native/ bukan android/; DEK tak pernah ke JS; i18n paritas id+en; CI = sumber kebenaran build.');
  process.stdout.write(lines.join(String.fromCharCode(10)) + String.fromCharCode(10));
} catch (e) { /* senyap */ }
process.exit(0);
