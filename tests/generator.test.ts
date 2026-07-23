import { describe, it, expect } from 'vitest';
import { generatePassword, buildPool, entropyBits, defaultOptions } from '../src/services/passwordGenerator';
import { estimateStrength } from '../src/services/passwordStrength';

const opts = (o: Partial<typeof defaultOptions> = {}) => ({ ...defaultOptions, ...o });

describe('Generator sandi', () => {
  it('menghormati panjang yang diminta', () => {
    for (const len of [8, 16, 32, 64]) {
      expect(generatePassword(opts({ length: len })).length).toBe(len);
    }
  });

  it('hanya memakai karakter dari pool yang dipilih', () => {
    const o = opts({ length: 200, lowercase: true, uppercase: false, digits: false, symbols: false });
    const pool = new Set(buildPool(o));
    for (const ch of generatePassword(o)) expect(pool.has(ch)).toBe(true);
  });

  it('mode hanya-angka menghasilkan PIN numerik', () => {
    const pin = generatePassword(opts({ length: 12, lowercase: false, uppercase: false, digits: true, symbols: false }));
    expect(pin).toMatch(/^[0-9]{12}$/);
  });

  it('opsi "hindari ambigu" membuang karakter yang mudah tertukar', () => {
    // l/I/1 dan O/0 adalah sumber salah-ketik saat menyalin manual
    const pw = generatePassword(opts({ length: 500, avoidAmbiguous: true }));
    for (const ch of ['l', 'I', 'O', '0', '1']) expect(pw).not.toContain(ch);
    // dan sebaliknya: tanpa opsi itu, pool memang memuat karakter tsb
    expect(buildPool(opts({ avoidAmbiguous: false }))).toContain('0');
  });

  it('CSPRNG: 200 generasi berturut-turut tidak ada yang kembar', () => {
    const set = new Set(Array.from({ length: 200 }, () => generatePassword(opts({ length: 16 }))));
    expect(set.size).toBe(200);
  });

  it('panjang di bawah 4 dinaikkan ke lantai minimum (invarian keamanan)', () => {
    // Lantai ini disengaja: PIN 1-3 digit tak layak disebut sandi.
    expect(generatePassword(opts({ length: 1 })).length).toBe(4);
    expect(generatePassword(opts({ length: 3 })).length).toBe(4);
  });

  it('distribusi karakter merata (deteksi kasar bias modulo)', () => {
    const o = opts({ length: 8, lowercase: false, uppercase: false, digits: true, symbols: false, avoidAmbiguous: false });
    const counts = new Map<string, number>();
    for (let i = 0; i < 1000; i++) {
      for (const ch of generatePassword(o)) counts.set(ch, (counts.get(ch) ?? 0) + 1);
    }
    expect(counts.size).toBe(10);                 // 8000 sampel atas 10 digit
    for (const n of counts.values()) {
      expect(n).toBeGreaterThan(650);             // harapan 800/digit
      expect(n).toBeLessThan(950);
    }
  });

  it('entropi naik seiring panjang dan keragaman pool', () => {
    expect(entropyBits(opts({ length: 20 }))).toBeGreaterThan(entropyBits(opts({ length: 10 })));
    const sempit = opts({ length: 16, uppercase: false, digits: false, symbols: false });
    expect(entropyBits(opts({ length: 16 }))).toBeGreaterThan(entropyBits(sempit));
  });
});

describe('Skoring kekuatan sandi', () => {
  it('sandi umum/pendek dinilai lemah', () => {
    for (const pw of ['password', '123456', 'qwerty', 'abc']) {
      expect(estimateStrength(pw).score).toBeLessThanOrEqual(1);
    }
  });

  it('sandi acak panjang dinilai kuat', () => {
    const pw = generatePassword(opts({ length: 24 }));
    expect(estimateStrength(pw).score).toBeGreaterThanOrEqual(3);
  });

  it('memberi saran perbaikan untuk sandi lemah', () => {
    expect(estimateStrength('abc').hintKey).toBeTruthy();
  });

  it('sandi kuat tidak diberi saran yang tak perlu', () => {
    expect(estimateStrength(generatePassword(opts({ length: 32 }))).hintKey).toBeUndefined();
  });

  it('sandi kosong tidak melempar exception', () => {
    expect(() => estimateStrength('')).not.toThrow();
    expect(estimateStrength('').score).toBe(0);
  });
});
