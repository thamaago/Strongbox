// Deteksi kebocoran password via Pwned Passwords (HaveIBeenPwned) dengan model
// k-anonymity: password di-hash SHA-1 SECARA LOKAL, lalu HANYA 5 karakter awal
// hash yang dikirim ke API. Server mengembalikan ±800 sufiks kandidat; pencocokan
// dilakukan lokal. Password utuh maupun hash utuh TIDAK pernah meninggalkan
// perangkat. Header Add-Padding menyamarkan ukuran respons.
// Dipanggil HANYA saat pengguna memintanya (opt-in), tidak pernah otomatis.

const API = 'https://api.pwnedpasswords.com/range/';

async function sha1Hex(text: string): Promise<string> {
  const data = new TextEncoder().encode(text);
  const digest = await crypto.subtle.digest('SHA-1', data);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, '0')).join('').toUpperCase();
}

export interface BreachResult {
  breached: boolean;
  /** Berapa kali muncul di kebocoran publik (0 bila tidak ditemukan). */
  count: number;
}

/** Cek satu password. Lempar Error('offline') bila jaringan gagal. */
export async function checkPassword(password: string): Promise<BreachResult> {
  const hash = await sha1Hex(password);
  const prefix = hash.slice(0, 5);
  const suffix = hash.slice(5);

  let res: Response;
  try {
    res = await fetch(API + prefix, { headers: { 'Add-Padding': 'true' } });
  } catch {
    throw new Error('offline');
  }
  if (!res.ok) throw new Error('offline');

  const body = await res.text();
  for (const line of body.split('\n')) {
    const [suf, cnt] = line.trim().split(':');
    if (suf === suffix) {
      const count = Number(cnt) || 0;
      if (count > 0) return { breached: true, count }; // padding memakai count 0
    }
  }
  return { breached: false, count: 0 };
}

/**
 * Cek banyak password dengan de-duplikasi + batas konkurensi kecil
 * (hemat jaringan; nilai sama hanya dicek sekali).
 * Mengembalikan Map nilai→hasil. Nilai yang gagal dicek tidak dimasukkan.
 */
export async function checkMany(
  values: string[],
  onProgress?: (done: number, total: number) => void,
): Promise<Map<string, BreachResult>> {
  const unique = Array.from(new Set(values.filter((v) => v.length > 0)));
  const out = new Map<string, BreachResult>();
  const CONCURRENCY = 3;
  let done = 0;
  for (let i = 0; i < unique.length; i += CONCURRENCY) {
    const batch = unique.slice(i, i + CONCURRENCY);
    const results = await Promise.allSettled(batch.map((v) => checkPassword(v)));
    results.forEach((r, j) => {
      if (r.status === 'fulfilled') out.set(batch[j], r.value);
    });
    done += batch.length;
    onProgress?.(Math.min(done, unique.length), unique.length);
  }
  return out;
}
