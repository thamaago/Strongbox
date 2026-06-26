import { registerPlugin } from '@capacitor/core';

export interface LocalBackupPlugin {
  /** Ekspor cadangan terenkripsi (.pocketvault) via dialog simpan berkas. */
  export(opts?: { filename?: string }): Promise<{ ok: true; size: number; time: number }>;
  /** Impor cadangan terenkripsi dari berkas yang dipilih (timpa DB lokal). */
  import(): Promise<{ ok: true; size: number }>;
}

export const LocalBackup = registerPlugin<LocalBackupPlugin>('LocalBackup');
