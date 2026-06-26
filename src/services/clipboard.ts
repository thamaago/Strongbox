import { Clipboard } from '@capacitor/clipboard';
import { Preferences } from '@capacitor/preferences';

/**
 * clipboard — penyalinan dengan AUTO-CLEAR.
 *
 * Password yang disalin tidak boleh menetap di clipboard. Setelah `clearMs`,
 * isi clipboard dikosongkan — TAPI hanya jika masih berisi nilai yang kita
 * tulis (agar tidak menghapus sesuatu yang baru disalin pengguna).
 *
 * Tradeoff: pengecekan via Clipboard.read() pada Android 12+ memicu notifikasi
 * "menempel dari clipboard". Karena itu pengecekan dibungkus best-effort; bila
 * gagal, kita tetap menimpa kosong demi keamanan.
 */

const KEY_CLEAR_MS = 'clipboard.clearMs';
const DEFAULT_CLEAR_MS = 30_000;

let clearMs = DEFAULT_CLEAR_MS;
let pending: ReturnType<typeof setTimeout> | null = null;
let lastWritten: string | null = null;

export const ClipboardSvc = {
  async init() {
    const v = (await Preferences.get({ key: KEY_CLEAR_MS })).value;
    if (v) clearMs = Number(v);
  },
  getClearMs() { return clearMs; },
  async setClearMs(ms: number) {
    clearMs = Math.max(0, ms); // 0 = nonaktifkan auto-clear
    await Preferences.set({ key: KEY_CLEAR_MS, value: String(clearMs) });
  },

  /** Salin teks. Jika `secret`, jadwalkan auto-clear. */
  async copy(text: string, opts: { secret?: boolean } = {}) {
    await Clipboard.write({ string: text });
    if (pending) { clearTimeout(pending); pending = null; }
    if (opts.secret && clearMs > 0) {
      lastWritten = text;
      pending = setTimeout(() => void this.clearIfUnchanged(), clearMs);
    }
  },

  async clearIfUnchanged() {
    pending = null;
    const mine = lastWritten;
    lastWritten = null;
    if (mine == null) return;
    try {
      const cur = (await Clipboard.read()).value;
      if (cur !== mine) return; // pengguna sudah menyalin hal lain → jangan ganggu
    } catch {
      /* gagal baca → tetap timpa demi keamanan */
    }
    try { await Clipboard.write({ string: '' }); } catch { /* noop */ }
  },
};
