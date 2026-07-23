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

/**
 * Deteksi berkas ekspor Samsung Pass (.spass) yang TERENKRIPSI.
 *
 * Isinya base64 dari ciphertext (entropi ~8.0 bit/byte, tanpa tanda tangan
 * format). Kuncinya diturunkan dari Samsung Account + Knox pada perangkat
 * asal — TIDAK ada di dalam berkas. Karena itu berkas ini tidak mungkin
 * didekripsi oleh app mana pun di luar ekosistem Samsung; ini batas
 * arsitektur, bukan soal usaha. Kita deteksi agar bisa memberi arahan
 * yang benar (pakai menu ekspor CSV Samsung Pass), bukan gagal senyap.
 */
export function looksLikeEncryptedSpass(text: string, filename = ''): boolean {
  if (/\.spass$/i.test(filename)) return true;
  const head = text.slice(0, 4096).trim();
  if (head.length < 512) return false;
  // base64 murni panjang tanpa koma/newline = ciri ekspor terenkripsi,
  // bukan CSV (CSV selalu punya pemisah kolom di baris pertama).
  return /^[A-Za-z0-9+/=]+$/.test(head) && !head.includes(',') && !head.includes(';');
}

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
    // Alias sengaja LUAS: ekspor CSV Samsung Pass / Samsung Internet dan
    // pengelola lain memakai penamaan header yang berbeda-beda. Mencocokkan
    // banyak alias jauh lebih tahan-banting daripada mengunci satu format.
    title: format === 'bitwarden' ? col(header, 'name')
      : format === 'lastpass' ? col(header, 'name')
      : col(header, 'name', 'title', 'judul', 'account', 'account name', 'site name', 'site', 'app', 'app name', 'label'),
    url: format === 'bitwarden' ? col(header, 'login_uri')
      : col(header, 'url', 'uri', 'website', 'web site', 'login_uri', 'situs', 'login url', 'login_url', 'sign-on url', 'origin', 'origin_url', 'hostname', 'domain', 'address'),
    user: format === 'bitwarden' ? col(header, 'login_username')
      : col(header, 'username', 'user', 'login', 'email', 'login name', 'pengguna', 'user name', 'user id', 'userid', 'id', 'account id', 'e-mail', 'email address'),
    pass: format === 'bitwarden' ? col(header, 'login_password')
      : col(header, 'password', 'pass', 'sandi', 'kata sandi', 'pwd', 'passwd', 'password value'),
    totp: format === 'bitwarden' ? col(header, 'login_totp')
      : col(header, 'totp', 'otp', 'otpauth', '2fa', 'otp secret', 'totp secret', 'two-factor secret'),
    notes: format === 'lastpass' ? col(header, 'extra')
      : col(header, 'notes', 'note', 'catatan', 'comments', 'extra', 'memo', 'description', 'remark'),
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
    // Lewati baris yang TIDAK punya isi apa pun selain label. Ekspor CSV kerap
    // memuat baris penanda kategori / baris ekor kosong; tanpa penjaga ini
    // mereka jadi entri hampa yang mengotori vault (T-031, ditemukan uji).
    // Sengaja KONSERVATIF: url/catatan/TOTP saja sudah cukup untuk disimpan —
    // yang dibuang hanya baris yang benar-benar tak berisi apa-apa.
    const hasContent = Boolean(username || password || totp || notes || domain);
    if (!hasContent) { skipped++; continue; }
    items.push({
      title: title || domain || username || 'Tanpa judul',
      domain, username: username || undefined, password: password || undefined,
      totp: totp || undefined, notes: notes || undefined,
    });
  }
  return { items, format, skipped };
}
