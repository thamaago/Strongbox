// Analisis keamanan vault yang dipakai bersama: layar Checkup + badge di tab bar.
// Murah (satu query + estimasi lokal); di-cache oleh pemanggil, dihitung ulang
// saat unlock dan setelah perubahan entri — bukan tiap render.

import { VaultRepository } from './VaultRepository';
import { estimateStrength } from './passwordStrength';
import { Preferences } from '@capacitor/preferences';

export interface SecretRow { entryId: string; entryTitle: string; label: string; value: string }
export interface AuditStats {
  total: number;                          // jumlah field rahasia (kandidat password)
  weak: SecretRow[];
  reused: Array<SecretRow & { shared: number }>;
  /** skor kesehatan 0–100 = entri aman / total entri unik */
  score: number;
  safeCount: number;
  issueEntryCount: number;
  rows: SecretRow[];
}

export async function analyzeVault(): Promise<AuditStats> {
  const rows = await VaultRepository.listSecretFields();
  const weak = rows.filter((r) => estimateStrength(r.value).score === 0);

  const byValue = new Map<string, SecretRow[]>();
  for (const r of rows) {
    const list = byValue.get(r.value) ?? [];
    list.push(r); byValue.set(r.value, list);
  }
  const reused: Array<SecretRow & { shared: number }> = [];
  for (const list of byValue.values()) {
    const entryIds = new Set(list.map((r) => r.entryId));
    if (entryIds.size > 1) for (const r of list) reused.push({ ...r, shared: entryIds.size });
  }

  const allEntries = new Set(rows.map((r) => r.entryId));
  const issueEntries = new Set([...weak, ...reused].map((r) => r.entryId));
  const safeCount = Math.max(0, allEntries.size - issueEntries.size);
  const score = allEntries.size === 0 ? 100 : Math.round((safeCount / allEntries.size) * 100);

  return { total: rows.length, weak, reused, score, safeCount, issueEntryCount: issueEntries.size, rows };
}

// ── status cek kebocoran terakhir (untuk kartu pasif di Checkup + badge) ──

const BREACH_KEY = 'vault.breachLast';
export interface BreachStatus { time: number; found: number; checked: number }

export async function getBreachStatus(): Promise<BreachStatus | null> {
  const v = (await Preferences.get({ key: BREACH_KEY })).value;
  if (!v) return null;
  try { return JSON.parse(v) as BreachStatus; } catch { return null; }
}

export async function setBreachStatus(s: BreachStatus): Promise<void> {
  await Preferences.set({ key: BREACH_KEY, value: JSON.stringify(s) });
}
