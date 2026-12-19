// Merge sinkron PER-ENTRI — didelegasikan penuh ke `NativeMergeEngine` (CP-041.2).
// Tidak ada SQL generik yang dieksekusi dari lapisan JS.

import { VaultDb, type MergeReportRecord } from './db';
import { LocalBackup } from './localBackup';
import { SyncState } from './syncState';

export type MergeReport = MergeReportRecord;

/**
 * Gabungkan vault remote ke vault lokal. WAJIB dipanggil saat vault TERBUKA.
 * Seluruh ATTACH, transaksi LWW, tombstone, merge passkey, dan DETACH
 * dijalankan secara atomik di native Kotlin.
 */
export async function mergeRemoteIntoLocal(): Promise<MergeReport> {
  const staged = await LocalBackup.stageRemoteDb();
  try {
    const report = await VaultDb.mergeRemoteVault({ path: staged.path });
    await SyncState.touch();
    return report;
  } finally {
    await LocalBackup.clearStagedDb().catch(() => { /* best effort */ });
  }
}
