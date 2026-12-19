// Analisis keamanan vault native (CP-041.2 Remediasi).
// Tidak ada password mentah atau secret TOTP yang masuk ke memori WebView.

import { VaultRepository } from './VaultRepository';
import { Preferences } from '@capacitor/preferences';

export interface AuditIssueItem { entryId: string; entryTitle: string; label: string }
export interface AuditStats {
  total: number;
  weak: AuditIssueItem[];
  reused: Array<AuditIssueItem & { shared: number }>;
  score: number;
  safeCount: number;
  issueEntryCount: number;
  breachCheckAvailable: boolean;
}

export async function analyzeVault(): Promise<AuditStats> {
  const s = await VaultRepository.getSecurityAuditSummary();
  return {
    total: s.total,
    weak: s.weak.map((w) => ({ entryId: w.entryId, entryTitle: w.entryTitle, label: w.label })),
    reused: s.reused.map((r) => ({ entryId: r.entryId, entryTitle: r.entryTitle, label: r.label, shared: r.shared })),
    score: s.score,
    safeCount: s.safeCount,
    issueEntryCount: s.issueEntryCount,
    breachCheckAvailable: s.breachCheckAvailable,
  };
}

// ── status cek kebocoran terakhir (metadata saja) ──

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
