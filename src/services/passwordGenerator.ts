/**
 * passwordGenerator — generator password berbasis CSPRNG (crypto.getRandomValues).
 *
 * Anti-pola yang dihindari: Math.random() (tidak aman secara kriptografis) dan
 * modulo bias. Pemilihan karakter pakai rejection sampling agar terdistribusi
 * seragam.
 */

export interface GenOptions {
  length: number;
  lowercase: boolean;
  uppercase: boolean;
  digits: boolean;
  symbols: boolean;
  avoidAmbiguous: boolean; // hindari 0/O, 1/l/I, dst.
}

const SETS = {
  lowercase: 'abcdefghijklmnopqrstuvwxyz',
  uppercase: 'ABCDEFGHIJKLMNOPQRSTUVWXYZ',
  digits: '0123456789',
  symbols: '!@#$%^&*()-_=+[]{};:,.?/',
};
const AMBIGUOUS = new Set('0O1lI|`\'"{}[]()/\\'.split(''));

export const defaultOptions: GenOptions = {
  length: 20, lowercase: true, uppercase: true, digits: true, symbols: true, avoidAmbiguous: true,
};

/** Indeks acak seragam di [0, max) tanpa bias modulo (rejection sampling). */
function uniformIndex(max: number): number {
  const limit = Math.floor(0xffffffff / max) * max;
  const buf = new Uint32Array(1);
  let x: number;
  do { globalThis.crypto.getRandomValues(buf); x = buf[0]; } while (x >= limit);
  return x % max;
}

export function buildPool(opts: GenOptions): string {
  let pool = '';
  if (opts.lowercase) pool += SETS.lowercase;
  if (opts.uppercase) pool += SETS.uppercase;
  if (opts.digits) pool += SETS.digits;
  if (opts.symbols) pool += SETS.symbols;
  if (opts.avoidAmbiguous) pool = [...pool].filter((c) => !AMBIGUOUS.has(c)).join('');
  return pool;
}

export function generatePassword(opts: GenOptions): string {
  const pool = buildPool(opts);
  if (!pool.length) return '';
  const len = Math.max(4, Math.min(128, opts.length));
  // Jamin minimal satu karakter dari tiap set yang dipilih, lalu acak sisanya.
  const required: string[] = [];
  const groups = [
    opts.lowercase && SETS.lowercase, opts.uppercase && SETS.uppercase,
    opts.digits && SETS.digits, opts.symbols && SETS.symbols,
  ].filter(Boolean) as string[];
  const filtered = groups.map((g) =>
    opts.avoidAmbiguous ? [...g].filter((c) => !AMBIGUOUS.has(c)).join('') : g,
  );
  for (const g of filtered) if (g) required.push(g[uniformIndex(g.length)]);

  const out: string[] = [...required];
  for (let i = out.length; i < len; i++) out.push(pool[uniformIndex(pool.length)]);

  // Fisher–Yates dengan CSPRNG agar posisi karakter wajib tidak bisa ditebak.
  for (let i = out.length - 1; i > 0; i--) {
    const j = uniformIndex(i + 1);
    [out[i], out[j]] = [out[j], out[i]];
  }
  return out.join('');
}

/** Estimasi entropi (bit) = length * log2(poolSize). Untuk indikator kekuatan. */
export function entropyBits(opts: GenOptions): number {
  const pool = buildPool(opts).length;
  if (!pool) return 0;
  return Math.round(opts.length * Math.log2(pool));
}

export type StrengthKey = 'weak' | 'fair' | 'strong' | 'veryStrong';

export function strengthKey(bits: number): StrengthKey {
  if (bits < 50) return 'weak';
  if (bits < 75) return 'fair';
  if (bits < 110) return 'strong';
  return 'veryStrong';
}
