import { describe, it, expect } from 'vitest';
import { webcrypto } from 'node:crypto';
import { decryptSpass, parseSpassPayload, importSpass, SpassError } from '../src/services/importSpass';

/**
 * Membuat berkas .spass sintetis dengan skema yang SAMA seperti Samsung Pass:
 *   Base64( salt[20] ‖ IV[16] ‖ AES-256-CBC(payload) ),
 *   kunci = PBKDF2-HMAC-SHA256(password, salt, 70_000, 32 byte).
 * Dengan begitu uji ini benar-benar menguji jalur kripto kita, bukan tiruan.
 */
async function makeSpass(payload: string, password: string): Promise<string> {
  const salt = webcrypto.getRandomValues(new Uint8Array(20));
  const iv = webcrypto.getRandomValues(new Uint8Array(16));
  const baseKey = await webcrypto.subtle.importKey('raw', new TextEncoder().encode(password), 'PBKDF2', false, ['deriveKey']);
  const key = await webcrypto.subtle.deriveKey(
    { name: 'PBKDF2', salt, iterations: 70_000, hash: 'SHA-256' },
    baseKey, { name: 'AES-CBC', length: 256 }, false, ['encrypt']);
  const ct = new Uint8Array(await webcrypto.subtle.encrypt({ name: 'AES-CBC', iv }, key, new TextEncoder().encode(payload)));
  const all = new Uint8Array(salt.length + iv.length + ct.length);
  all.set(salt, 0); all.set(iv, salt.length); all.set(ct, salt.length + iv.length);
  return Buffer.from(all).toString('base64');
}

const b64 = (s: string) => Buffer.from(s, 'utf8').toString('base64');
const PW = 'PasswordEksporSaya123';

// Skema mengikuti layar "Tambahkan info masuk" Samsung Pass: satu field
// gabungan (aplikasi ATAU alamat web), ID Pengguna, Kata sandi, Catatan.
// Kolom `id` sengaja dipasang sebagai primary key — jebakan salah-petakan.
const PAYLOAD = [
  'next_table',
  'id;title;origin_url;user_id;password;memo',
  `1;${b64('Gmail')};${b64('https://mail.google.com')};${b64('budi@gmail.com')};${b64('s4ndi!')};${b64('utama')}`,
  `2;;${b64('android://com.whatsapp')};${b64('+628123')};${b64('wa-pass')};`,
  `3;${b64('Tokopedia')};${b64('tokopedia.com')};${b64('budi')};${b64('tp-pass')};`,
  'next_table',
  'card_name;card_number;expiry',
  `${b64('Visa')};${b64('4111111111111111')};${b64('12/28')}`,
].join('\n');

describe('Dekripsi .spass', () => {
  it('mendekripsi dengan password ekspor yang benar', async () => {
    const file = await makeSpass(PAYLOAD, PW);
    const out = await decryptSpass(file, PW);
    expect(out).toContain('next_table');
  });

  it('password salah ditolak dengan kode bad_password (bukan diam-diam kosong)', async () => {
    const file = await makeSpass(PAYLOAD, PW);
    await expect(decryptSpass(file, 'passwordSalah')).rejects.toMatchObject({ code: 'bad_password' });
  });

  it('berkas cacat / bukan base64 ditolak dengan kode bad_file', async () => {
    await expect(decryptSpass('ini bukan base64 !!!', PW)).rejects.toMatchObject({ code: 'bad_file' });
  });

  it('berkas terlalu pendek (tak cukup salt+IV+blok) ditolak', async () => {
    await expect(decryptSpass(Buffer.from('pendek').toString('base64'), PW)).rejects.toBeInstanceOf(SpassError);
  });
});

describe('Parsing payload .spass', () => {
  it('membaca entri kredensial dan melewati tabel kartu', () => {
    const r = parseSpassPayload(PAYLOAD);
    expect(r.items).toHaveLength(3);
    expect(r.items.some((i) => i.password === '4111111111111111')).toBe(false);
  });

  it('nilai kolom yang ter-base64 didekode', () => {
    const r = parseSpassPayload(PAYLOAD);
    expect(r.items[0]).toMatchObject({ title: 'Gmail', username: 'budi@gmail.com', password: 's4ndi!' });
  });

  it('entri APLIKASI android:// → packageName, bukan domain', () => {
    const r = parseSpassPayload(PAYLOAD);
    const wa = r.items.find((i) => i.packageName === 'com.whatsapp')!;
    expect(wa).toBeDefined();
    expect(wa.domain).toBeUndefined();
    expect(wa.title).toBe('Whatsapp'); // judul otomatis dari nama paket
  });

  it('entri situs → domain, bukan packageName', () => {
    const r = parseSpassPayload(PAYLOAD);
    const g = r.items.find((i) => i.title === 'Gmail')!;
    expect(g.domain).toBe('mail.google.com');
    expect(g.packageName).toBeUndefined();
  });

  it('kolom `id` (primary key) TIDAK salah dipakai sebagai username', () => {
    const r = parseSpassPayload(PAYLOAD);
    expect(r.items.map((i) => i.username)).not.toContain('1');
    expect(r.items[0].username).toBe('budi@gmail.com');
  });

  it('payload tak dikenali menghasilkan nol entri, bukan exception', () => {
    expect(() => parseSpassPayload('sembarang teks\ntanpa tabel')).not.toThrow();
    expect(parseSpassPayload('sembarang teks').items).toHaveLength(0);
  });
});

describe('Alur importSpass ujung ke ujung', () => {
  it('berkas + password benar → entri siap simpan', async () => {
    const file = await makeSpass(PAYLOAD, PW);
    const r = await importSpass(file, PW);
    expect(r.items).toHaveLength(3);
  });

  it('dekripsi sukses tapi tata letak asing → kode `empty`, dibedakan dari password salah', async () => {
    const file = await makeSpass('halo dunia\nbukan tabel apa pun', PW);
    await expect(importSpass(file, PW)).rejects.toMatchObject({ code: 'empty' });
  });
});
