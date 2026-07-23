// Sinkronisasi antar perangkat lewat folder SAF (BUKAN akun Google) — model
// last-write-wins pada level FILE vault terenkripsi, dengan penjaga konflik.
//
// Folder SAF yang dipakai adalah folder yang SAMA dengan backup otomatis
// (Settings → "Folder Cadangan"). Bila folder itu berada di dalam app cloud
// (Google Drive, Dropbox, OneDrive, dll.), app itu sendiri yang mengantar
// berkas sinkron ke perangkat lain — tidak ada OAuth/API key di app ini.
//
// Kebenaran waktu: meta.json di dalam berkas sinkron (diisi saat push) vs dua
// penanda lokal: sync.lastWrite (mutasi vault terakhir, dari SyncState.touch)
// dan sync.lastTs/lastSha (kondisi terakhir yang diketahui SAMA dengan folder).
//
// Keputusan (dievaluasi saat vault TERKUNCI, sebelum unlock — titik teraman
// karena tidak ada koneksi DB terbuka dan tidak ada editan berjalan):
//   remoteBaru && !lokalKotor → PULL otomatis (aman, tanpa kehilangan apa pun)
//   remoteBaru &&  lokalKotor → KONFLIK → pengguna memilih
//   !remoteBaru && lokalKotor → PUSH (file terenkripsi bisa ditulis saat terkunci)
//   selain itu               → seimbang

import { Preferences } from '@capacitor/preferences';
import { LocalBackup } from './localBackup';
import { mergeRemoteIntoLocal, type MergeReport } from './mergeSync';

export type SyncDecision =
  | { kind: 'off' | 'inSync' | 'noRemote' }
  | { kind: 'pull'; remoteTs: number }
  | { kind: 'push' }
  | { kind: 'conflict'; remoteTs: number };

const K = { auto: 'sync.auto', lastTs: 'sync.lastTs', lastSha: 'sync.lastSha', lastWrite: 'sync.lastWrite', pendingMerge: 'sync.pendingMerge' };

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
    const meta = await LocalBackup.remoteMeta();
    if (!meta.configured) return { kind: 'off' };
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

  /** Unduh vault dari folder sinkron menggantikan lokal (panggil hanya saat TERKUNCI). */
  async pull(): Promise<void> {
    await LocalBackup.syncPull();
    const meta = await LocalBackup.remoteMeta();
    await Preferences.set({ key: K.lastTs, value: String(meta.ts ?? Date.now()) });
    await Preferences.set({ key: K.lastSha, value: meta.sha256 ?? '' });
    await Preferences.set({ key: K.lastWrite, value: String(meta.ts ?? Date.now()) });
  },

  /** Unggah vault lokal (aman saat terkunci — hanya membaca file terenkripsi). */
  async push(): Promise<void> {
    // Pakai sha/ts yang DIKEMBALIKAN oleh penulisan itu sendiri. Membaca ulang
    // lewat remoteMeta() akan memaksa provider SAF membuka berkas lagi — sia-sia,
    // dan pada folder cloud bisa berarti round-trip jaringan tambahan.
    const r = await LocalBackup.syncPush();
    await Preferences.set({ key: K.lastTs, value: String(r.time) });
    await Preferences.set({ key: K.lastSha, value: r.sha256 ?? '' });
  },

  /**
   * Selesaikan KONFLIK tanpa membuang perubahan siapa pun: gabungkan vault
   * remote ke lokal per-entri, lalu dorong hasil gabungan.
   *
   * Berbeda dari pull(), ini WAJIB dipanggil saat vault TERBUKA — merge butuh
   * kunci aktif untuk membaca vault remote. Karena itu UI memanggilnya setelah
   * unlock, bukan di layar kunci.
   */
  /** Tandai bahwa konflik menunggu digabung setelah vault dibuka. */
  async markPendingMerge(): Promise<void> {
    await Preferences.set({ key: K.pendingMerge, value: '1' });
  },
  async hasPendingMerge(): Promise<boolean> { return (await get(K.pendingMerge)) === '1'; },
  async clearPendingMerge(): Promise<void> { await Preferences.remove({ key: K.pendingMerge }); },

  async merge(): Promise<MergeReport> {
    const report = await mergeRemoteIntoLocal();
    await this.push();          // hasil gabungan jadi kebenaran baru di folder
    return report;
  },

  /** Dipanggil saat vault terkunci (checkpoint aman): dorong perubahan lokal. */
  async onLocked(): Promise<void> {
    try {
      const d = await this.decide();
      if (d.kind === 'push') await this.push();
    } catch { /* offline / folder belum dipilih — biarkan */ }
  },
};
