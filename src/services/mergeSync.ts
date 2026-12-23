// Merge sinkron PER-ENTRI — didelegasikan penuh ke `NativeMergeEngine` (CP-041.2 Remediasi).
// WebView tidak pernah mengirim path filesystem ke lapisan native.

import { VaultDb, type MergeReportRecord } from './db';
import { LocalBackup } from './localBackup';
import { SyncState } from './syncState';

export type MergeReport = MergeReportRecord;

/**
 * Gabungkan vault remote ke vault lokal. WAJIB dipanggil saat vault TERBUKA.
 * Seluruh validasi staging internal, ATTACH, transaksi LWW, tombstone, merge
 * passkey, dan DETACH dijalankan secara atomik di native Kotlin.
 */
export async function mergeRemoteIntoLocal(): Promise<MergeReport> {
  await LocalBackup.stageRemoteDb();
  try {
    const report = await VaultDb.mergeRemoteVault();
    await SyncState.touch();
    return report;
  } finally {
    await LocalBackup.clearStagedDb().catch(() => { /* best effort */ });
  }
}
