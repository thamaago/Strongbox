// Setup — jembatan ke SetupPlugin.kt: aktivasi isi-otomatis SATU KETUKAN
// lewat dialog sistem resmi (ACTION_REQUEST_SET_AUTOFILL_SERVICE), tanpa
// menyuruh pengguna menjelajah Setelan Android yang jalurnya beda-beda
// antar merek perangkat.
import { registerPlugin } from '@capacitor/core';

export interface SetupPlugin {
  /** Status isi-otomatis: didukung perangkat & sudah aktif untuk app ini? */
  autofillStatus(): Promise<{ supported: boolean; enabled: boolean }>;
  /** Tampilkan dialog sistem "Jadikan Strongbox layanan isi otomatis?". */
  requestAutofill(): Promise<{ enabled: boolean }>;
}

export const Setup = registerPlugin<SetupPlugin>('Setup');
