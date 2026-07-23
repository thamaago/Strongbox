import { describe, it, expect } from 'vitest';
import { totpNow, parseTotp, isValidTotp, formatCode } from '../src/services/totp';

/** Secret uji resmi RFC 6238: ASCII "12345678901234567890" → base32. */
function toBase32(ascii: string): string {
  const A = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  let bits = '';
  for (const ch of ascii) bits += ch.charCodeAt(0).toString(2).padStart(8, '0');
  let out = '';
  for (let i = 0; i < bits.length; i += 5) out += A[parseInt(bits.slice(i, i + 5).padEnd(5, '0'), 2)];
  while (out.length % 8) out += '=';
  return out;
}
const RFC_SECRET = toBase32('12345678901234567890');

describe('TOTP — vektor resmi RFC 6238', () => {
  // Sumber kebenaran eksternal. Bila SALAH SATU gagal, implementasi HOTP/TOTP
  // rusak dan kode 2FA pengguna tak akan diterima server mana pun.
  const vectors: Array<[number, string]> = [
    [59, '287082'],
    [1111111109, '081804'],
    [1111111111, '050471'],
    [1234567890, '005924'],
    [2000000000, '279037'],
  ];
  for (const [unix, expected] of vectors) {
    it(`t=${unix} → ${expected}`, async () => {
      const r = await totpNow(RFC_SECRET, unix * 1000);
      expect(r.code).toBe(expected);
    });
  }

  it('sisa waktu selalu di dalam periode', async () => {
    const r = await totpNow(RFC_SECRET, 1234567890 * 1000);
    expect(r.period).toBe(30);
    expect(r.remaining).toBeGreaterThan(0);
    expect(r.remaining).toBeLessThanOrEqual(30);
  });

  it('kode berubah saat melewati batas periode', async () => {
    const a = await totpNow(RFC_SECRET, 1234567890 * 1000);
    const b = await totpNow(RFC_SECRET, (1234567890 + 30) * 1000);
    expect(a.code).not.toBe(b.code);
  });
});

describe('TOTP — parsing masukan', () => {
  it('menerima secret base32 polos', () => {
    expect(isValidTotp(RFC_SECRET)).toBe(true);
    expect(parseTotp(RFC_SECRET).secret.length).toBeGreaterThan(0);
  });

  it('menerima URI otpauth:// dan mengambil parameternya', () => {
    const uri = `otpauth://totp/Contoh:budi?secret=${RFC_SECRET}&issuer=Contoh&digits=6&period=30`;
    expect(isValidTotp(uri)).toBe(true);
    const p = parseTotp(uri);
    expect(p.digits).toBe(6);
    expect(p.period).toBe(30);
  });

  it('menolak masukan sampah', () => {
    expect(isValidTotp('bukan-secret-valid!!')).toBe(false);
    expect(isValidTotp('')).toBe(false);
  });

  it('memformat kode agar mudah dibaca', () => {
    expect(formatCode('287082')).toContain('287');
  });
});
