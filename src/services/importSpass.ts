// Impor Samsung Pass (.spass) — dekripsi + parsing 100% DI PERANGKAT.
//
// Format berkas (hasil rekayasa balik komunitas, dikonfirmasi terhadap berkas
// nyata): Base64( salt[20] ‖ IV[16] ‖ AES-256-CBC(payload) ), kunci diturunkan
// dengan PBKDF2-HMAC-SHA256, 70.000 iterasi, dari **password ekspor** yang
// pengguna tetapkan sendiri di Samsung Pass (Setelan → Ekspor data).
//
// PENTING: password ekspor TIDAK pernah dikirim ke mana pun — ia hanya masuk
// ke WebCrypto lokal. Berkas hasil dekripsi juga tak pernah ditulis ke disk;
// entri langsung masuk vault terenkripsi.
//
// Catatan kejujuran: tata letak DALAM payload (susunan tabel/kolom) berbeda
// antar versi Samsung Pass. Parser di bawah sengaja TOLERAN — ia mencari baris
// header yang dikenali lalu memetakan kolom secara longgar, dan melewati baris
// yang tak bisa dipahami alih-alih menggagalkan seluruh impor.

import type { ParsedItem } from './importCsv';

/**
 * Samsung Pass menyimpan entri APLIKASI (bukan hanya situs). Layar
 * "Tambahkan info masuk" memakai SATU field gabungan "nama aplikasi atau
 * alamat web", sehingga kolom URL pada ekspor bisa berisi `android://<paket>`.
 * Kita petakan itu ke `packageName` agar autofill juga bekerja di dalam
 * aplikasi, bukan cuma di browser.
 */
export interface SpassItem extends ParsedItem { packageName?: string }

const SALT_LEN = 20;
const IV_LEN = 16;
const PBKDF2_ITERATIONS = 70_000;

export type SpassErrorCode = 'bad_file' | 'bad_password' | 'empty';

export class SpassError extends Error {
  code: SpassErrorCode;
  constructor(code: SpassErrorCode, message: string) {
    super(message);
    this.code = code;
  }
}

function b64ToBytes(b64: string): Uint8Array {
  const clean = b64.replace(/\s+/g, '');
  const bin = atob(clean);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

/** Dekripsi berkas .spass menjadi teks payload. Melempar SpassError bila gagal. */
export async function decryptSpass(fileText: string, exportPassword: string): Promise<string> {
  let raw: Uint8Array;
  try { raw = b64ToBytes(fileText.trim()); }
  catch { throw new SpassError('bad_file', 'not base64'); }

  // Struktur minimum: salt + IV + setidaknya satu blok AES.
  if (raw.length < SALT_LEN + IV_LEN + 16 || (raw.length - SALT_LEN - IV_LEN) % 16 !== 0) {
    throw new SpassError('bad_file', 'unexpected layout');
  }
  const salt = raw.slice(0, SALT_LEN);
  const iv = raw.slice(SALT_LEN, SALT_LEN + IV_LEN);
  const body = raw.slice(SALT_LEN + IV_LEN);

  const baseKey = await crypto.subtle.importKey(
    'raw', new TextEncoder().encode(exportPassword), 'PBKDF2', false, ['deriveKey']);
  const key = await crypto.subtle.deriveKey(
    { name: 'PBKDF2', salt: salt as unknown as BufferSource, iterations: PBKDF2_ITERATIONS, hash: 'SHA-256' },
    baseKey, { name: 'AES-CBC', length: 256 }, false, ['decrypt']);

  let plain: ArrayBuffer;
  try {
    plain = await crypto.subtle.decrypt(
      { name: 'AES-CBC', iv: iv as unknown as BufferSource }, key,
      body as unknown as BufferSource);
  } catch {
    // AES-CBC tanpa AEAD: password salah biasanya terdeteksi lewat padding
    // PKCS#7 yang tidak valid. Inilah sinyal "password salah" kita.
    throw new SpassError('bad_password', 'padding check failed');
  }
  return new TextDecoder('utf-8', { fatal: false }).decode(plain);
}

/** Base64 → UTF-8 bila memungkinkan; jika bukan base64 valid, kembalikan apa adanya. */
function maybeB64(v: string): string {
  const s = v.trim();
  if (!s || s.length % 4 !== 0 || !/^[A-Za-z0-9+/]+={0,2}$/.test(s)) return s;
  try {
    const txt = new TextDecoder('utf-8', { fatal: true }).decode(b64ToBytes(s));
    return txt;
  } catch { return s; }
}

const COL = {
  title: ['title', 'name', 'site_name', 'sitename', 'app_name', 'label', 'display_name'],
  url: ['url', 'origin_url', 'origin', 'site', 'web_address', 'address', 'domain', 'action_url'],
  // 'id' SENGAJA tidak di sini: pada tabel ekspor, kolom bernama `id` hampir
  // selalu primary key baris, bukan ID pengguna. Dipakai hanya sebagai
  // cadangan terakhir (lihat userFallback) supaya tak salah memetakan.
  user: ['username', 'user_name', 'user_id', 'userid', 'login_id', 'login', 'email', 'account_id'],
  userFallback: ['id', 'account'],
  pass: ['password', 'password_value', 'pwd', 'passwd'],
  totp: ['otp', 'totp', 'otp_secret', 'two_factor'],
  notes: ['memo', 'note', 'notes', 'comment', 'description'],
};

function pick(header: string[], names: string[]): number {
  const h = header.map((x) => x.trim().toLowerCase().replace(/[\s-]+/g, '_'));
  for (const n of names) { const i = h.indexOf(n); if (i >= 0) return i; }
  return -1;
}

/** `android://com.contoh.app` atau `com.contoh.app` → nama paket. */
function packageOf(value: string): string | undefined {
  const v = value.trim();
  const m = v.match(/^android:\/\/([A-Za-z0-9_.]+)/i);
  if (m) return m[1];
  // string mirip paket (punya titik, tanpa skema/slash, bukan domain web biasa)
  if (/^[a-z][a-z0-9_]*(\.[a-z0-9_]+){2,}$/i.test(v) && !/\//.test(v)) return v;
  return undefined;
}

/** Nama paket → judul enak dibaca: com.whatsapp → Whatsapp */
function titleFromPackage(pkg: string): string {
  const last = pkg.split('.').filter(Boolean).pop() ?? pkg;
  return last.charAt(0).toUpperCase() + last.slice(1);
}

function hostOf(url: string): string | undefined {
  const v = url.trim();
  if (!v || v.startsWith('android://')) return undefined;
  try {
    const u = new URL(v.includes('://') ? v : `https://${v}`);
    return u.hostname.replace(/^www\./, '') || undefined;
  } catch { return undefined; }
}

export interface SpassResult { items: SpassItem[]; skipped: number; tables: number }

/**
 * Parsing payload .spass yang sudah didekripsi.
 * Payload berisi beberapa "tabel" (password, kartu, alamat, catatan). Hanya
 * tabel yang punya kolom password/username yang diambil; sisanya dilewati.
 */
export function parseSpassPayload(text: string): SpassResult {
  const lines = text.split(/\r?\n/);
  const items: SpassItem[] = [];
  let skipped = 0, tables = 0;

  let header: string[] | null = null;
  let idx = { title: -1, url: -1, user: -1, pass: -1, totp: -1, notes: -1 };

  const splitRow = (line: string): string[] =>
    line.includes(';') ? line.split(';') : line.split('\t');

  for (const line of lines) {
    const raw = line.trim();
    if (!raw) continue;
    // penanda batas tabel pada ekspor Samsung
    if (/^next_table/i.test(raw) || /^\[.*\]$/.test(raw)) { header = null; continue; }

    const cells = splitRow(raw);
    if (cells.length < 2) continue;

    // Baris header dikenali bila memuat nama kolom baku (belum di-base64).
    const asHeader = cells.map((c) => c.trim().toLowerCase().replace(/[\s-]+/g, '_'));
    const looksHeader = asHeader.some((c) => COL.pass.includes(c))
      || (asHeader.some((c) => COL.user.includes(c)) && asHeader.some((c) => COL.url.includes(c)));
    if (looksHeader) {
      header = cells;
      const user = pick(header, COL.user);
      idx = {
        title: pick(header, COL.title), url: pick(header, COL.url),
        user: user >= 0 ? user : pick(header, COL.userFallback),
        pass: pick(header, COL.pass),
        totp: pick(header, COL.totp), notes: pick(header, COL.notes),
      };
      tables++;
      continue;
    }
    if (!header) continue;                       // baris di luar tabel dikenal
    if (idx.pass < 0 && idx.user < 0) continue;  // tabel non-kredensial (kartu/alamat)

    const get = (i: number) => (i >= 0 ? maybeB64(cells[i] ?? '') : '');
    const title = get(idx.title);
    const urlRaw = get(idx.url);
    const username = get(idx.user);
    const password = get(idx.pass);
    const totp = get(idx.totp);
    const notes = get(idx.notes);
    if (!title && !username && !password) { skipped++; continue; }

    const packageName = packageOf(urlRaw);
    const domain = packageName ? undefined : hostOf(urlRaw);
    items.push({
      title: title || domain || (packageName ? titleFromPackage(packageName) : '')
        || username || urlRaw || 'Samsung Pass',
      domain, packageName,
      username: username || undefined,
      password: password || undefined,
      totp: totp || undefined,
      notes: [notes, !domain && !packageName && urlRaw ? urlRaw : ''].filter(Boolean).join('\n') || undefined,
    });
  }
  return { items, skipped, tables };
}

/** Alur lengkap: berkas .spass + password ekspor → entri siap disimpan. */
export async function importSpass(fileText: string, exportPassword: string): Promise<SpassResult> {
  const payload = await decryptSpass(fileText, exportPassword);
  const r = parseSpassPayload(payload);
  if (r.items.length === 0) {
    // Dekripsi berhasil (padding valid) tapi tata letak tak dikenali — bedakan
    // dari "password salah" agar pengguna tidak mengira passwordnya keliru.
    throw new SpassError('empty', `layout not recognised (tables=${r.tables})`);
  }
  return r;
}
