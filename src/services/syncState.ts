// Penanda "tulisan lokal terakhir" — modul mungil agar VaultRepository bisa
// menandai tiap mutasi tanpa impor melingkar ke mesin sinkron.
import { Preferences } from '@capacitor/preferences';

export const SyncState = {
  async touch(): Promise<void> {
    await Preferences.set({ key: 'sync.lastWrite', value: String(Date.now()) });
  },
  async lastWrite(): Promise<number> {
    return Number((await Preferences.get({ key: 'sync.lastWrite' })).value ?? 0);
  },
};
