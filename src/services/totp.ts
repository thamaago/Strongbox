// TOTP (RFC 6238) sepenuhnya lokal via crypto.subtle — tanpa dependensi.
// Menerima secret base32 mentah ("JBSWY3DP…") ATAU URI otpauth://totp/…
// Kode dihitung dari waktu perangkat; tidak ada jaringan yang terlibat.

export interface TotpParams {
  secret: string;            // base32 (tanpa spasi)
  digits: number;            // 6 (umum) / 8
  period: number;            // detik, umum 30
  algorithm: 'SHA-1' | 'SHA-256' | 'SHA-512';
  label?: string;            // akun (dari URI), opsional
}

const B32_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';

function base32Decode(s: string): Uint8Array {
  const clean = s.toUpperCase().replace(/[\s=-]/g, '');
  let bits = 0, buffer = 0;
  const out: number[] = [];
  for (const ch of clean) {
    const v = B32_ALPHABET.indexOf(ch);
    if (v < 0) throw new Error('invalid_base32');
    buffer = (buffer << 5) | v; bits += 5;
    if (bits >= 8) { bits -= 8; out.push((buffer >> bits) & 0xff); }
  }
  if (out.length === 0) throw new Error('invalid_base32');
  return new Uint8Array(out);
}

/** Parse nilai simpanan: URI otpauth:// atau secret base32 mentah. */
export function parseTotp(value: string): TotpParams {
  const v = value.trim();
  if (v.toLowerCase().startsWith('otpauth://')) {
    const u = new URL(v);
    const q = u.searchParams;
    const secret = (q.get('secret') ?? '').trim();
    if (!secret) throw new Error('invalid_totp');
    const algoRaw = (q.get('algorithm') ?? 'SHA1').toUpperCase();
    const algorithm = algoRaw === 'SHA256' ? 'SHA-256' : algoRaw === 'SHA512' ? 'SHA-512' : 'SHA-1';
    return {
      secret,
      digits: Math.min(10, Math.max(4, Number(q.get('digits') ?? 6) || 6)),
      period: Math.max(5, Number(q.get('period') ?? 30) || 30),
      algorithm,
      label: decodeURIComponent(u.pathname.replace(/^\/+/, '')) || undefined,
    };
  }
  base32Decode(v); // validasi
  return { secret: v, digits: 6, period: 30, algorithm: 'SHA-1' };
}

export function isValidTotp(value: string): boolean {
  try { parseTotp(value); return true; } catch { return false; }
}

/** Kode saat ini + sisa detik pada jendela berjalan. */
export async function totpNow(value: string, at = Date.now()): Promise<{ code: string; remaining: number; period: number }> {
  const p = parseTotp(value);
  const counter = Math.floor(at / 1000 / p.period);
  const remaining = p.period - (Math.floor(at / 1000) % p.period);

  // counter → 8 byte big-endian
  const msg = new Uint8Array(8);
  let c = counter;
  for (let i = 7; i >= 0; i--) { msg[i] = c & 0xff; c = Math.floor(c / 256); }

  const keyBytes = base32Decode(p.secret);
  const key = await crypto.subtle.importKey(
    'raw',
    keyBytes.buffer.slice(keyBytes.byteOffset, keyBytes.byteOffset + keyBytes.byteLength) as ArrayBuffer,
    { name: 'HMAC', hash: p.algorithm },
    false, ['sign'],
  );
  const mac = new Uint8Array(await crypto.subtle.sign('HMAC', key, msg.buffer as ArrayBuffer));

  // truncation dinamis (RFC 4226)
  const off = mac[mac.length - 1] & 0x0f;
  const bin = ((mac[off] & 0x7f) << 24) | (mac[off + 1] << 16) | (mac[off + 2] << 8) | mac[off + 3];
  const code = String(bin % 10 ** p.digits).padStart(p.digits, '0');
  return { code, remaining, period: p.period };
}

/** Format tampilan "123 456" (kelompok 3 untuk 6 digit, 4 untuk 8). */
export function formatCode(code: string): string {
  const g = code.length % 4 === 0 ? 4 : 3;
  return code.replace(new RegExp(`(.{${g}})`, 'g'), '$1 ').trim();
}
