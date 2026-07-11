// Sinkronisasi antar perangkat (akun Google sama) — model last-write-wins
// pada level FILE vault terenkripsi, dengan penjaga konflik.
//
// Kebenaran waktu: appProperties.ts di Drive (diisi saat unggah) vs dua penanda
// lokal: sync.lastWrite (mutasi vault terakhir, dari SyncState.touch) dan
// sync.lastTs/lastSha (kondisi terakhir yang diketahui SAMA dengan cloud).
//
// Keputusan (dievaluasi saat vault TERKUNCI, sebelum unlock — titik teraman
// karena tidak ada koneksi DB terbuka dan tidak ada editan berjalan):
//   remoteBaru && !lokalKotor → PULL otomatis (aman, tanpa kehilangan apa pun)
//   remoteBaru &&  lokalKotor → KONFLIK → pengguna memilih
//   !remoteBaru && lokalKotor → PUSH (file terenkripsi bisa diunggah saat terkunci)
//   selain itu               → seimbang

import { Preferences } from '@capacitor/preferences';
import { DriveBackup } from './driveBackup';

export type SyncDecision =
  | { kind: 'off' | 'inSync' | 'noRemote' }
  | { kind: 'pull'; remoteTs: number }
  | { kind: 'push' }
  | { kind: 'conflict'; remoteTs: number };

const K = { auto: 'sync.auto', lastTs: 'sync.lastTs', lastSha: 'sync.lastSha', lastWrite: 'sync.lastWrite' };

async function get(key: string): Promise<string | null> {
  return (await Preferences.get({ key })).value;
}

export const SyncService = {
  async isAuto(): Promise<boolean> { return (await get(K.auto)) === '1'; },
  async setAuto(on: boolean): Promise<void> {
    await Preferences.set({ key: K.auto, value: on ? '1' : '0' });
  },

  /** Evaluasi kondisi. Aman dipanggil saat terkunci; tidak menyentuh vault. */
  async decide(): Promise<SyncDecision> {
    if (!(await this.isAuto())) return { kind: 'off' };
    const meta = await DriveBackup.remoteMeta();
    if (!meta.signedIn) return { kind: 'off' };
    const lastTs = Number((await get(K.lastTs)) ?? 0);
    const lastSha = (await get(K.lastSha)) ?? '';
    const lastWrite = Number((await get(K.lastWrite)) ?? 0);
    const localDirty = lastWrite > lastTs;

    if (!meta.exists) return localDirty || lastWrite > 0 ? { kind: 'push' } : { kind: 'noRemote' };
    const remoteNewer = (meta.ts ?? 0) > lastTs && (meta.sha256 ?? '') !== lastSha;

    if (remoteNewer && !localDirty) return { kind: 'pull', remoteTs: meta.ts ?? 0 };
    if (remoteNewer && localDirty) return { kind: 'conflict', remoteTs: meta.ts ?? 0 };
    if (localDirty) return { kind: 'push' };
    return { kind: 'inSync' };
  },

  /** Unduh vault cloud menggantikan lokal (panggil hanya saat TERKUNCI). */
  async pull(): Promise<void> {
    await DriveBackup.restore();
    const meta = await DriveBackup.remoteMeta();
    await Preferences.set({ key: K.lastTs, value: String(meta.ts ?? Date.now()) });
    await Preferences.set({ key: K.lastSha, value: meta.sha256 ?? '' });
    await Preferences.set({ key: K.lastWrite, value: String(meta.ts ?? Date.now()) });
  },

  /** Unggah vault lokal (aman saat terkunci — hanya membaca file terenkripsi). */
  async push(): Promise<void> {
    const r = await DriveBackup.backup();
    await Preferences.set({ key: K.lastTs, value: String(r.time) });
    await Preferences.set({ key: K.lastSha, value: r.sha256 ?? '' });
  },

  /** Dipanggil saat vault terkunci (checkpoint aman): dorong perubahan lokal. */
  async onLocked(): Promise<void> {
    try {
      const d = await this.decide();
      if (d.kind === 'push') await this.push();
    } catch { /* offline / belum sign-in — biarkan */ }
  },
};
