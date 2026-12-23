// Analisis keamanan vault & HIBP k-anonymity native (CP-041.4).
// Tidak ada password mentah, secret TOTP, hash penuh, sufiks, maupun prefix
// yang masuk ke memori WebView.

import { VaultRepository } from './VaultRepository';
import type { HibpCheckResponse, HibpStatus } from './db';

export type { HibpStatus, HibpCheckResponse };

export interface AuditIssueItem { entryId: string; entryTitle: string; label: string }
export interface AuditStats {
  total: number;
  weak: AuditIssueItem[];
  reused: Array<AuditIssueItem & { shared: number }>;
  score: number;
  safeCount: number;
  issueEntryCount: number;
  reusedGroupCount: number;
  breachCheckAvailable: boolean;
  breachStatus: HibpStatus;
  breachedCount: number;
  unavailableCount: number;
  lastAuditAt: number | null;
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
    reusedGroupCount: s.reusedGroupCount ?? 0,
    breachCheckAvailable: s.breachCheckAvailable,
    breachStatus: s.breachStatus ?? 'not_checked',
    breachedCount: s.breachedCount ?? 0,
    unavailableCount: s.unavailableCount ?? 0,
    lastAuditAt: s.lastAuditAt ?? null,
  };
}

/** Jalankan pengecekan kebocoran HIBP k-anonymity native (opt-in eksplisit). */
export async function runHibpCheck(): Promise<HibpCheckResponse> {
  return VaultRepository.runHibpBreachCheck();
}
