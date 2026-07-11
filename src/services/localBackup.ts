import { registerPlugin } from '@capacitor/core';

export interface LocalBackupPlugin {
  /** Ekspor cadangan terenkripsi (.strongbox) via dialog simpan berkas. */
  export(opts?: { filename?: string }): Promise<{ ok: true; size: number; time: number }>;
  /** Impor cadangan terenkripsi dari berkas yang dipilih (timpa DB lokal). */
  import(): Promise<{ ok: true; size: number }>;
  /** Pilih folder SAF utk backup otomatis (izin persisten) + tulis cadangan pertama. */
  pickAutoFolder(): Promise<{ configured: boolean; lastAuto: number }>;
  /** Status backup lokal otomatis. */
  autoStatus(): Promise<{ configured: boolean; lastAuto: number }>;
  /** Matikan backup lokal otomatis (lepas izin folder). */
  disableAutoFolder(): Promise<{ configured: boolean }>;
  /** Tulis cadangan otomatis sekarang juga (rotasi 7 berkas). */
  autoNow(): Promise<{ configured: boolean; lastAuto: number }>;
}

export const LocalBackup = registerPlugin<LocalBackupPlugin>('LocalBackup');
