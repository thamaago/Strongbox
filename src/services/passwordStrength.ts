// Estimator kekuatan untuk password ARBITRER (ketikan pengguna) — dipakai di
// setup & ganti master password. Berbeda dari entropyBits() generator yang
// menghitung dari opsi; di sini kita menaksir dari isi string:
// entropi dasar (panjang × log2 ukuran pool) dikurangi penalti pola umum.
// Perhitungan 100% lokal — password tidak pernah meninggalkan perangkat.

import type { StrengthKey } from './passwordGenerator';

const SEQUENCES = [
  'abcdefghijklmnopqrstuvwxyz',
  'qwertyuiopasdfghjklzxcvbnm', // baris keyboard digabung
  '0123456789',
];

// Kata yang sangat umum dalam password (global + Indonesia). Cek substring.
const COMMON = [
  'password', 'passwd', 'letmein', 'welcome', 'admin', 'login', 'master',
  'qwerty', 'asdf', 'zxcv', 'iloveyou', 'dragon', 'monkey', 'football',
  'sandi', 'katasandi', 'rahasia', 'bismillah', 'indonesia', 'jakarta',
  'sayang', 'cinta', 'bandung', 'surabaya',
];

export interface StrengthResult {
  bits: number;          // taksiran entropi efektif
  score: 0 | 1 | 2 | 3;  // 0 lemah … 3 sangat kuat (selaras StrengthKey)
  key: StrengthKey;
  /** Kunci i18n saran perbaikan (maks 1, yang paling berdampak). */
  hintKey?: string;
}

export function estimateStrength(pw: string): StrengthResult {
  if (!pw) return { bits: 0, score: 0, key: 'weak', hintKey: 'strength.hint.length' };

  // Ukuran pool dari kelas karakter yang benar-benar dipakai.
  let pool = 0;
  if (/[a-z]/.test(pw)) pool += 26;
  if (/[A-Z]/.test(pw)) pool += 26;
  if (/[0-9]/.test(pw)) pool += 10;
  if (/[^A-Za-z0-9]/.test(pw)) pool += 33;

  let bits = pw.length * Math.log2(Math.max(pool, 2));

  const lower = pw.toLowerCase();
  let hintKey: string | undefined;

  // Penalti kata umum: bagian itu nyaris tanpa entropi.
  for (const w of COMMON) {
    if (lower.includes(w)) { bits -= w.length * Math.log2(26) * 0.9; hintKey ??= 'strength.hint.common'; }
  }

  // Penalti deret (abc/123/qwerty) ≥3: karakter lanjutan mudah ditebak.
  let seqRun = 0;
  for (let i = 1; i < lower.length; i++) {
    const isSeq = SEQUENCES.some((s) => {
      const a = s.indexOf(lower[i - 1]); 
      return a >= 0 && (s[a + 1] === lower[i] || s[a - 1] === lower[i]);
    });
    if (isSeq) { seqRun++; if (seqRun >= 2) { bits -= 4; hintKey ??= 'strength.hint.sequence'; } }
    else seqRun = 0;
  }

  // Penalti pengulangan karakter sama berturut (aaa, 111).
  for (let i = 2; i < pw.length; i++) {
    if (pw[i] === pw[i - 1] && pw[i] === pw[i - 2]) { bits -= 3; hintKey ??= 'strength.hint.repeat'; }
  }

  // Penalti pola tanggal/tahun (1990–2029) — sangat umum.
  if (/(19[5-9]\d|20[0-2]\d)/.test(pw)) { bits -= 8; hintKey ??= 'strength.hint.year'; }

  bits = Math.max(0, Math.round(bits));

  // Ambang sedikit lebih ketat dari generator (manusia memilih non-acak).
  const score: StrengthResult['score'] = bits < 40 ? 0 : bits < 60 ? 1 : bits < 80 ? 2 : 3;
  const key: StrengthKey = (['weak', 'fair', 'strong', 'veryStrong'] as const)[score];
  if (score === 0 && !hintKey) hintKey = pw.length < 12 ? 'strength.hint.length' : 'strength.hint.variety';
  if (score > 0) hintKey = undefined; // saran hanya saat lemah
  return { bits, score, key, hintKey };
}
