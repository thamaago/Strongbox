import { describe, it, expect } from 'vitest';
import { parseImportCsv, looksLikeEncryptedSpass } from '../src/services/importCsv';

describe('Impor CSV — dialek pengelola populer', () => {
  it('Chrome: name,url,username,password', () => {
    const r = parseImportCsv('name,url,username,password\nGmail,https://mail.google.com,budi@x.com,rahasia\n');
    expect(r.items).toHaveLength(1);
    expect(r.items[0]).toMatchObject({ title: 'Gmail', domain: 'mail.google.com', username: 'budi@x.com', password: 'rahasia' });
  });

  it('Bitwarden: kolom login_* dipetakan, bukan tertukar', () => {
    const r = parseImportCsv(
      'folder,favorite,type,name,notes,fields,login_uri,login_username,login_password,login_totp\n'
      + ',,login,Bank,catatan,,https://bca.co.id,budi,pw123,JBSWY3DPEHPK3PXP\n');
    expect(r.format).toBe('bitwarden');
    expect(r.items[0].username).toBe('budi');
    expect(r.items[0].password).toBe('pw123');
    expect(r.items[0].totp).toBe('JBSWY3DPEHPK3PXP');
  });

  it('LastPass: catatan diambil dari kolom extra', () => {
    const r = parseImportCsv('url,username,password,extra,name,grouping,fav\nhttps://x.com,u,p,catatan-saya,Situs X,,0\n');
    expect(r.items[0].notes).toBe('catatan-saya');
  });

  it('alias gaya Samsung/lain: Site Name / Login URL / User ID / Password Value', () => {
    const r = parseImportCsv('Site Name,Login URL,User ID,Password Value,Memo\nBank,https://bca.co.id,budi,pw,nota\n');
    expect(r.items[0]).toMatchObject({ title: 'Bank', domain: 'bca.co.id', username: 'budi', password: 'pw', notes: 'nota' });
  });
});

describe('Impor CSV — ketahanan format', () => {
  it('menghormati kutip RFC-4180: koma & newline di dalam sel', () => {
    const r = parseImportCsv('name,url,username,password,notes\n"Toko, Online",x.com,u,p,"baris1\nbaris2"\n');
    expect(r.items[0].title).toBe('Toko, Online');
    expect(r.items[0].notes).toContain('baris2');
  });

  it('kutip ganda ter-escape ("") dibaca sebagai satu kutip', () => {
    const r = parseImportCsv('name,url,username,password\n"Dia bilang ""hai""",x.com,u,p\n');
    expect(r.items[0].title).toBe('Dia bilang "hai"');
  });

  it('baris yang hanya berisi label (tanpa isi apa pun) dilewati', () => {
    const r = parseImportCsv('name,url,username,password\nKosong,,,\nIsi,x.com,u,p\n');
    expect(r.items).toHaveLength(1);
    expect(r.items[0].title).toBe('Isi');
    expect(r.skipped).toBeGreaterThan(0);
  });

  it('TAPI baris tanpa kredensial yang punya URL/catatan TETAP disimpan (jangan buang data)', () => {
    const r = parseImportCsv('name,url,username,password,notes\nBookmark,https://x.com,,,\nCatatan,,,,isi catatan\n');
    expect(r.items).toHaveLength(2);
    expect(r.items[0].domain).toBe('x.com');
    expect(r.items[1].notes).toBe('isi catatan');
  });

  it('file kosong tidak melempar exception', () => {
    expect(() => parseImportCsv('')).not.toThrow();
    expect(parseImportCsv('').items).toHaveLength(0);
  });

  it('CRLF (ekspor Windows) tertangani', () => {
    const r = parseImportCsv('name,url,username,password\r\nA,x.com,u,p\r\n');
    expect(r.items).toHaveLength(1);
  });
});

describe('Deteksi .spass terenkripsi', () => {
  const b64 = 'A'.repeat(2000);

  it('mengenali blob base64 panjang tanpa pemisah kolom', () => {
    expect(looksLikeEncryptedSpass(b64)).toBe(true);
  });

  it('mengenali lewat nama berkas', () => {
    expect(looksLikeEncryptedSpass('apa pun', 'export.spass')).toBe(true);
  });

  it('TIDAK salah menuduh CSV biasa sebagai .spass', () => {
    const csv = 'name,url,username,password\n' + 'Situs,x.com,u,p\n'.repeat(300);
    expect(looksLikeEncryptedSpass(csv)).toBe(false);
  });

  it('TIDAK salah menuduh teks pendek', () => {
    expect(looksLikeEncryptedSpass('AAAA')).toBe(false);
  });

  it('Apple/iCloud Keychain: Title,URL,Username,Password,Notes,OTPAuth', () => {
    // Header persis ekspor "Passwords" Apple (iOS/macOS). Header 'Title' (bukan
    // 'name') → jatuh ke jalur generik, yang memang mengenali title+otpauth.
    // Uji ini mengunci kompatibilitas iCloud agar tak regresi bila parser diubah.
    const r = parseImportCsv(
      'Title,URL,Username,Password,Notes,OTPAuth\n'
      + 'Instagram,https://www.instagram.com,@andi,secret1,,\n'
      + 'Instagram,https://instagram.com,@budi.kerja,secret2,akun kerja,otpauth://totp/x?secret=JBSWY3DPEHPK3PXP\n');
    expect(r.items).toHaveLength(2);
    expect(r.skipped).toBe(0);
    // dua akun pada domain sama, terbedakan oleh username
    expect(r.items.map((i) => i.username).sort()).toEqual(['@andi', '@budi.kerja']);
    expect(r.items[0].domain).toBe('instagram.com');
    const kerja = r.items.find((i) => i.username === '@budi.kerja')!;
    expect(kerja.totp).toContain('otpauth://'); // OTPAuth → TOTP ikut pindah
    expect(kerja.notes).toBe('akun kerja');
  });
});
