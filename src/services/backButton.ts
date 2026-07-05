// Penanganan tombol Back perangkat (Android).
//
// Model: tumpukan handler (LIFO). Saat Back ditekan, handler teratas ke bawah
// dicoba satu per satu; yang mengembalikan `true` berarti menanganinya
// (mis. menutup sheet, keluar mode seleksi, mundur satu layar).
// Bila TIDAK ada yang menangani (sudah di layar akar), app di-MINIMIZE —
// perilaku Android yang benar — bukan ditutup paksa, dan vault otomatis
// terkunci oleh listener appStateChange di VaultService.

import { App as CapacitorApp } from '@capacitor/app';

type BackHandler = () => boolean; // true = ditangani

const stack: BackHandler[] = [];

/** Daftarkan handler; kembalikan fungsi pelepas. Panggil lewat hook useBack. */
export function pushBackHandler(h: BackHandler): () => void {
  stack.push(h);
  return () => {
    const i = stack.lastIndexOf(h);
    if (i >= 0) stack.splice(i, 1);
  };
}

let armed = false;

/** Pasang listener global sekali (dipanggil dari App saat mount). */
export function initBackButton(): void {
  if (armed) return;
  armed = true;
  void CapacitorApp.addListener('backButton', () => {
    for (let i = stack.length - 1; i >= 0; i--) {
      try {
        if (stack[i]()) return;
      } catch { /* handler rusak: lanjut ke bawah */ }
    }
    // Layar akar → serahkan ke sistem: minimize (Home), jangan exit paksa.
    void CapacitorApp.minimizeApp();
  });
}
