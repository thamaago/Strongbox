import { registerPlugin } from '@capacitor/core';

export interface DriveStatus { signedIn: boolean; email: string }
export interface BackupState { scheduled: boolean; running: boolean; lastTime: number; lastStatus: '' | 'ok' | 'fail' }
export interface BackupResult { ok: true; fileId: string; size: number; sha256: string; time: number }
export interface RestoreResult { ok: true; size: number; time: number }

export interface DriveBackupPlugin {
  /** Login Google + minta izin scope drive.file. */
  signIn(): Promise<{ signedIn: boolean; email: string }>;
  remoteMeta(): Promise<{ signedIn: boolean; exists: boolean; ts?: number; sha256?: string }>;
  signOut(): Promise<{ signedIn: false }>;
  status(): Promise<DriveStatus>;
  /** Unggah file SQLCipher app.db (terenkripsi) + simpan SHA-256. */
  backup(): Promise<BackupResult>;
  /** Unduh + verifikasi integritas, lalu timpa DB lokal. DB harus tertutup dulu. */
  restore(): Promise<RestoreResult>;
  /** Jadwalkan/batalkan backup periodik latar belakang (WorkManager). */
  setAutoBackup(opts: { enabled: boolean; intervalHours?: number }): Promise<{ enabled: boolean; intervalHours?: number }>;
  /** Status WorkManager + waktu/hasil run terakhir (untuk UI). */
  getBackupState(): Promise<BackupState>;
}

export const DriveBackup = registerPlugin<DriveBackupPlugin>('DriveBackup');
