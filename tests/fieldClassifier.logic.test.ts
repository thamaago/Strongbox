import { describe, it, expect } from 'vitest';

/**
 * Cermin TypeScript dari FieldClassifier.kt (logika IDENTIK). Tujuannya
 * membuktikan LOGIKA deteksi field benar di sandbox (Kotlin tak bisa dijalankan
 * di sini). Bila logika ini diubah, ubah juga FieldClassifier.kt — dan sebaliknya.
 * Uji Kotlin sesungguhnya ada di FieldClassifierTest.kt (dijalankan oleh CI).
 */
type Role = 'USERNAME' | 'PASSWORD' | 'NONE';
interface Signals {
  isTextField: boolean;
  hasUsernameHint: boolean;
  hasPasswordHint: boolean;
  isPasswordInputType: boolean;
  isEmailInputType: boolean;
  htmlIsPassword: boolean;
  htmlIsUserish: boolean;
  text: string;
}
const USER_WORDS = ['email', 'e-mail', 'user', 'login', 'phone', 'telepon', 'username',
  'nama pengguna', 'account', 'akun', 'mobile', 'nomor'];
const PASS_WORDS = ['pass', 'sandi', 'kata sandi'];

function classify(s: Signals): Role {
  if (s.hasPasswordHint) return 'PASSWORD';
  if (s.hasUsernameHint) return 'USERNAME';
  if (s.isPasswordInputType || s.htmlIsPassword) return 'PASSWORD';
  if ((s.isEmailInputType || s.htmlIsUserish) && s.isTextField) return 'USERNAME';
  if (s.isTextField && !s.isPasswordInputType && PASS_WORDS.some((w) => s.text.includes(w))) return 'NONE';
  if (s.isTextField && USER_WORDS.some((w) => s.text.includes(w))) return 'USERNAME';
  return 'NONE';
}

const base: Signals = {
  isTextField: true, hasUsernameHint: false, hasPasswordHint: false,
  isPasswordInputType: false, isEmailInputType: false,
  htmlIsPassword: false, htmlIsUserish: false, text: '',
};

describe('FieldClassifier (deteksi field autofill)', () => {
  it('mengenali password dari inputType saja (Instagram: tanpa hint)', () => {
    expect(classify({ ...base, isPasswordInputType: true })).toBe('PASSWORD');
  });
  it('mengenali username dari inputType email saja', () => {
    expect(classify({ ...base, isEmailInputType: true })).toBe('USERNAME');
  });
  it('mengenali field WebView via htmlInfo type=password / autocomplete', () => {
    expect(classify({ ...base, htmlIsPassword: true })).toBe('PASSWORD');
    expect(classify({ ...base, htmlIsUserish: true })).toBe('USERNAME');
  });
  it('hint resmi mengalahkan sinyal lain', () => {
    expect(classify({ ...base, hasPasswordHint: true, isEmailInputType: true })).toBe('PASSWORD');
    expect(classify({ ...base, hasUsernameHint: true })).toBe('USERNAME');
  });
  it('cadangan teks: kata "username"/"nomor telepon" → USERNAME', () => {
    expect(classify({ ...base, text: 'nomor telepon, nama pengguna, atau email' })).toBe('USERNAME');
  });
  it('TIDAK menebak password dari teks pada input non-secure (hindari salah isi)', () => {
    expect(classify({ ...base, text: 'password', isPasswordInputType: false })).toBe('NONE');
  });
  it('field non-teks tanpa sinyal kuat → NONE', () => {
    expect(classify({ ...base, isTextField: false, text: 'user' })).toBe('NONE');
  });
  it('field kosong tanpa sinyal → NONE (tak over-trigger)', () => {
    expect(classify(base)).toBe('NONE');
  });
});
