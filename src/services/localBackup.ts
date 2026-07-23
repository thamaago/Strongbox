import { registerPlugin } from '@capacitor/core';

export interface RemoteMeta { configured: boolean; exists: boolean; ts?: number; sha256?: string }
export interface BackupState { scheduled: boolean; running: boolean; lastTime: number; lastStatus: '' | 'ok' | 'fail' }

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

  /**
   * Sinkron antar-perangkat TANPA akun/OAuth: memakai folder SAF yang sama
   * dengan backup otomatis. Bila folder itu ada di app cloud (Drive/Dropbox/
   * OneDrive/dll.), app itu sendiri yang mengantar berkas ke perangkat lain.
   */
  remoteMeta(): Promise<RemoteMeta>;
  /** Timpa berkas sinkron tunggal di folder terkonfigurasi. */
  syncPush(): Promise<{ ok: true; time: number; sha256: string }>;
  /** Unduh + verifikasi integritas berkas sinkron, lalu timpa DB lokal. */
  syncPull(): Promise<{ ok: true; size: number; time: number }>;

  /** Siapkan vault remote (ekstrak app.db terenkripsi) utk merge per-entri. */
  stageRemoteDb(): Promise<{ path: string; ts: number; sha256: string }>;
  /** Hapus salinan vault remote setelah merge selesai. */
  clearStagedDb(): Promise<{ ok: true }>;

  /** Jadwalkan/batalkan backup+sinkron periodik (WorkManager). */
  setAutoBackup(opts: { enabled: boolean; intervalHours?: number }): Promise<{ enabled: boolean; intervalHours?: number }>;
  /** Status WorkManager + waktu/hasil run terakhir (untuk UI). */
  getBackupState(): Promise<BackupState>;
}

export const LocalBackup = registerPlugin<LocalBackupPlugin>('LocalBackup');
