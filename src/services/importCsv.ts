// Impor CSV dari pengelola sandi lain — parsing 100% lokal di perangkat.
// Format dikenali dari header: Chrome/Edge, Bitwarden, LastPass, atau generik
// (mencocokkan nama kolom umum). Kolom TOTP ikut terbawa bila ada.
// CATATAN: file CSV berisi sandi POLOS — UI mengingatkan pengguna
// untuk menghapus file itu setelah impor.

export interface ParsedItem {
  title: string;
  domain?: string;
  username?: string;
  password?: string;
  totp?: string;
  notes?: string;
}

export interface ImportResult { items: ParsedItem[]; format: string; skipped: number }

/** Parser CSV RFC-4180: kutip ganda, koma/; dalam kutipan, newline dalam kutipan. */
export function parseCsv(text: string, delim: ',' | ';'): string[][] {
  const rows: string[][] = [];
  let row: string[] = [], cell = '', inQuotes = false;
  const src = text.replace(/^\uFEFF/, ''); // buang BOM
  for (let i = 0; i < src.length; i++) {
    const ch = src[i];
    if (inQuotes) {
      if (ch === '"') {
        if (src[i + 1] === '"') { cell += '"'; i++; }
        else inQuotes = false;
      } else cell += ch;
    } else if (ch === '"') inQuotes = true;
    else if (ch === delim) { row.push(cell); cell = ''; }
    else if (ch === '\n' || ch === '\r') {
      if (ch === '\r' && src[i + 1] === '\n') i++;
      row.push(cell); cell = '';
      if (row.length > 1 || row[0] !== '') rows.push(row);
      row = [];
    } else cell += ch;
  }
  row.push(cell);
  if (row.length > 1 || row[0] !== '') rows.push(row);
  return rows;
}

function hostOf(url: string): string | undefined {
  const v = url.trim();
  if (!v) return undefined;
  try {
    const u = new URL(v.includes('://') ? v : `https://${v}`);
    return u.hostname.replace(/^www\./, '') || undefined;
  } catch { return undefined; }
}

/** Cari indeks kolom berdasarkan kandidat nama (case-insensitive, exact). */
function col(header: string[], ...names: string[]): number {
  const h = header.map((x) => x.trim().toLowerCase());
  for (const n of names) { const i = h.indexOf(n); if (i >= 0) return i; }
  return -1;
}

export function parseImportCsv(text: string): ImportResult {
  // deteksi delimiter dari baris pertama
  const firstLine = text.slice(0, text.indexOf('\n') < 0 ? text.length : text.indexOf('\n'));
  const delim: ',' | ';' = (firstLine.split(';').length > firstLine.split(',').length) ? ';' : ',';
  const rows = parseCsv(text, delim);
  if (rows.length < 2) return { items: [], format: 'unknown', skipped: 0 };

  const header = rows[0];
  const data = rows.slice(1);

  // deteksi format dari kombinasi kolom khas
  let format = 'generic';
  if (col(header, 'login_username') >= 0 && col(header, 'login_password') >= 0) format = 'bitwarden';
  else if (col(header, 'grouping') >= 0 && col(header, 'extra') >= 0) format = 'lastpass';
  else if (col(header, 'name') >= 0 && col(header, 'url') >= 0 && col(header, 'username') >= 0 && col(header, 'password') >= 0) format = 'chrome';

  const idx = {
    title: format === 'bitwarden' ? col(header, 'name')
      : format === 'lastpass' ? col(header, 'name')
      : col(header, 'name', 'title', 'judul', 'account'),
    url: format === 'bitwarden' ? col(header, 'login_uri')
      : col(header, 'url', 'uri', 'website', 'web site', 'login_uri', 'situs'),
    user: format === 'bitwarden' ? col(header, 'login_username')
      : col(header, 'username', 'user', 'login', 'email', 'login name', 'pengguna'),
    pass: format === 'bitwarden' ? col(header, 'login_password')
      : col(header, 'password', 'pass', 'sandi', 'kata sandi'),
    totp: format === 'bitwarden' ? col(header, 'login_totp')
      : col(header, 'totp', 'otp', 'otpauth', '2fa'),
    notes: format === 'lastpass' ? col(header, 'extra')
      : col(header, 'notes', 'note', 'catatan', 'comments', 'extra'),
    type: format === 'bitwarden' ? col(header, 'type') : -1,
  };
  if (idx.pass < 0 && idx.user < 0) return { items: [], format: 'unknown', skipped: data.length };

  const items: ParsedItem[] = [];
  let skipped = 0;
  for (const r of data) {
    if (idx.type >= 0 && (r[idx.type] ?? '').trim() !== '' && (r[idx.type] ?? '').trim() !== 'login') { skipped++; continue; }
    const get = (i: number) => (i >= 0 ? (r[i] ?? '').trim() : '');
    const title = get(idx.title);
    const domain = hostOf(get(idx.url));
    const username = get(idx.user);
    const password = get(idx.pass);
    const totp = get(idx.totp);
    const notes = get(idx.notes);
    if (!title && !username && !password) { skipped++; continue; }
    items.push({
      title: title || domain || username || 'Tanpa judul',
      domain, username: username || undefined, password: password || undefined,
      totp: totp || undefined, notes: notes || undefined,
    });
  }
  return { items, format, skipped };
}
