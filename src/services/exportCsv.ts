// Ekspor vault ke CSV — untuk berpindah ke pengelola lain (Samsung Pass,
// Chrome, Bitwarden, dll.) atau sekadar cadangan yang bisa dibaca manusia.
//
// Format kolom mengikuti gaya Chrome (`name,url,username,password,note,totp`)
// karena itulah dialek CSV yang paling luas diterima — termasuk oleh Samsung
// Pass dan Samsung Internet. Kolom `note`/`totp` di luar spesifikasi Chrome
// akan diabaikan dengan aman oleh pengimpor yang tidak mengenalinya.
//
// ⚠ BAHAYA YANG DISENGAJA: berkas hasil ekspor ini berisi sandi POLOS, tanpa
// enkripsi apa pun. Berbeda dari ekspor `.strongbox` yang terenkripsi penuh.
// UI WAJIB memperingatkan pengguna dan menyarankan penghapusan setelah dipakai.
// Fungsi ini hanya boleh dipanggil saat vault TERBUKA.

import { VaultRepository } from './VaultRepository';

/** Bungkus satu sel CSV sesuai RFC-4180 (kutip bila perlu, escape kutip ganda). */
function cell(v: string): string {
  const s = v ?? '';
  return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}

const HEADER = ['name', 'url', 'username', 'password', 'note', 'totp'];

/**
 * Rangkai seluruh isi vault menjadi teks CSV.
 * Label field dicocokkan longgar (case-insensitive) agar field kustom bernama
 * "Username"/"User"/"Email" tetap terpetakan ke kolom baku.
 */
export async function buildExportCsv(): Promise<{ csv: string; count: number }> {
  const entries = await VaultRepository.listEntries();
  const lines: string[] = [HEADER.join(',')];
  let count = 0;

  for (const e of entries) {
    const full = await VaultRepository.getEntry(e.id);
    if (!full) continue;
    const fields = full.fields;
    const find = (...names: string[]) => {
      const want = names.map((n) => n.toLowerCase());
      const f = fields.find((x) => want.includes((x.label ?? '').trim().toLowerCase()));
      return f?.value ?? '';
    };
    const username = find('username', 'user', 'user name', 'login', 'email', 'pengguna', 'benutzername', 'utilisateur', 'usuario', 'usuário');
    const password = find('password', 'pass', 'sandi', 'kata sandi', 'passwort', 'mot de passe', 'contraseña', 'senha');
    const totp = fields.find((x) => x.kind === 'totp')?.value ?? '';
    // Field kustom yang TIDAK terpetakan ke kolom baku ikut ke catatan agar
    // tidak hilang senyap saat pindah aplikasi.
    const mapped = new Set([username, password, totp].filter(Boolean));
    const extras = fields
      .filter((f) => f.value && !mapped.has(f.value))
      .map((f) => `${f.label}: ${f.value}`);
    const note = [e.notes ?? '', ...extras].filter(Boolean).join('\n');

    lines.push([
      cell(e.title ?? ''), cell(e.domain ?? ''), cell(username),
      cell(password), cell(note), cell(totp),
    ].join(','));
    count++;
  }
  return { csv: lines.join('\r\n') + '\r\n', count };
}
