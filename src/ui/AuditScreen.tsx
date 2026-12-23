import { useEffect, useState } from 'react';
import {
  analyzeVault,
  runHibpCheck,
  AuditStats,
  AuditIssueItem,
  HibpStatus,
} from '../services/auditStats';
import type { AuditBreachedItem } from '../services/db';
import { useT } from '../i18n/i18n';
import { Icon, Empty } from './kit';

type Issue = AuditIssueItem & { kind: 'weak' | 'reused' | 'breached'; extra?: number };

export function AuditScreen({ onFix, onOpenEntry }: {
  onFix: (id: string) => void;
  onOpenEntry: (id: string) => void;
  onStatsChanged?: () => void;
}) {
  const { t } = useT();
  const [stats, setStats] = useState<AuditStats | null>(null);
  const [breachedItems, setBreachedItems] = useState<AuditBreachedItem[]>([]);
  const [checking, setChecking] = useState(false);

  useEffect(() => {
    (async () => {
      setStats(await analyzeVault());
    })();
  }, []);

  async function onRunBreachCheck() {
    if (checking) return;
    setChecking(true);
    try {
      const res = await runHibpCheck();
      setBreachedItems(res.breached);
      setStats((prev) => prev ? {
        ...prev,
        breachStatus: res.status,
        breachedCount: res.breachedCount,
        unavailableCount: res.unavailableCount,
        lastAuditAt: res.checkedAt,
      } : prev);
    } catch {
      setStats((prev) => prev ? {
        ...prev,
        breachStatus: 'unavailable',
      } : prev);
    } finally {
      setChecking(false);
    }
  }

  if (!stats) return (
    <><header className="topbar"><div className="brand" style={{ padding: '0 4px' }}>
      <span className="eyebrow">{t('tab.toolsEyebrow')}</span><h2 style={{ fontSize: 24 }}>{t('audit.title')}</h2>
    </div></header><div className="pad" /></>
  );

  const issues: Issue[] = [
    ...breachedItems.map((r) => ({ entryId: r.entryId, entryTitle: r.entryTitle, label: r.label, kind: 'breached' as const, extra: r.count })),
    ...stats.weak.map((r) => ({ ...r, kind: 'weak' as const })),
    ...stats.reused.map((r) => ({ ...r, kind: 'reused' as const, extra: r.shared })),
  ];
  const score = stats.score;
  const ringColor = score >= 80 ? 'var(--good)' : score >= 50 ? '#D9A556' : 'var(--alert)';
  const ago = stats.lastAuditAt ? relAgo(Date.now() - stats.lastAuditAt, t) : null;
  const breachStatus: HibpStatus = stats.breachStatus;

  const breachTitle = (() => {
    switch (breachStatus) {
      case 'breached':
        return t('chk.breach.found', { n: stats.breachedCount });
      case 'clean':
        return t('chk.breach.none');
      case 'unavailable':
        return t('audit.breachOffline');
      case 'not_checked':
      default:
        return t('chk.breach.never');
    }
  })();

  const breachColor = (() => {
    switch (breachStatus) {
      case 'breached': return 'var(--alert)';
      case 'clean': return 'var(--good)';
      case 'unavailable': return '#D9A556';
      case 'not_checked':
      default: return 'var(--mist)';
    }
  })();

  const breachBg = (() => {
    switch (breachStatus) {
      case 'breached': return 'rgba(219,115,89,.12)';
      case 'clean': return 'rgba(84,186,133,.12)';
      case 'unavailable': return 'rgba(217,165,86,.12)';
      case 'not_checked':
      default: return 'rgba(136,143,156,.14)';
    }
  })();

  return (
    <>
      <header className="topbar">
        <div className="brand" style={{ padding: '0 4px' }}>
          <span className="eyebrow">{t('tab.toolsEyebrow')}</span>
          <h2 style={{ fontSize: 24 }}>{t('audit.title')}</h2>
        </div>
      </header>

      <div className="stack pad" style={{ paddingTop: 4 }}>
        {stats.total === 0 ? (
          <div className="panel"><Empty icon="shield" title={t('audit.empty')} /></div>
        ) : (
          <>
            {/* kartu kesehatan vault */}
            <div className="panel row" style={{ padding: 16, gap: 16 }}>
              <div className="ring" style={{ width: 88, height: 88, background: `conic-gradient(${ringColor} ${score}%, var(--panel2) 0)` }}>
                <div className="ring-in" style={{ width: 72, height: 72, fontSize: 24, fontWeight: 700 }}>{score}</div>
              </div>
              <div className="grow">
                <div className="entry-title" style={{ fontSize: 17 }}>{t('chk.health')}</div>
                <div className="entry-sub" style={{ fontFamily: 'var(--body)', marginTop: 4 }}>
                  {issues.length === 0
                    ? t('chk.allGood')
                    : t('chk.healthSub', { safe: stats.safeCount, total: stats.safeCount + stats.issueEntryCount, n: stats.issueEntryCount })}
                </div>
              </div>
            </div>

            {/* perlu perhatian */}
            <div className="stack" style={{ gap: 0 }}>
              <span className="section-label">{t('chk.attention')}</span>
              <div className="panel">
                {issues.length === 0 ? (
                  <div style={{ padding: 16 }}>
                    <span className="entry-sub" style={{ fontFamily: 'var(--body)', color: 'var(--good)' }}>{t('audit.clean')}</span>
                  </div>
                ) : issues.map((r, i) => {
                  const tint = r.kind === 'weak' || r.kind === 'breached' ? 'var(--alert)' : '#D9A556';
                  const bg = r.kind === 'reused' ? 'rgba(217,165,86,.12)' : 'rgba(219,115,89,.12)';
                  const issueText = r.kind === 'weak' ? t('chk.issue.weak')
                    : r.kind === 'reused' ? t('chk.issue.reused', { n: r.extra ?? 2 })
                    : t('chk.issue.breached', { n: (r.extra ?? 0).toLocaleString() });
                  return (
                    <div key={`${r.kind}:${r.entryId}:${r.label}:${i}`}>
                      {i > 0 && <hr className="divider" />}
                      <div className="entry" onClick={() => onOpenEntry(r.entryId)}>
                        <div className="tile" style={{ background: bg, color: tint }}>{r.entryTitle.charAt(0).toUpperCase()}</div>
                        <div className="grow">
                          <div className="entry-title">{r.entryTitle}</div>
                          <div className="entry-sub" style={{ fontFamily: 'var(--body)', color: tint }}>{issueText}</div>
                        </div>
                        <button className="pill-fix"
                          onClick={(ev) => { ev.stopPropagation(); onFix(r.entryId); }}>{t('chk.fix')}</button>
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>

            {/* kebocoran data — HIBP k-anonymity native (opt-in eksplisit) */}
            <div className="stack" style={{ gap: 0 }}>
              <span className="section-label">{t('audit.sec.breach')}</span>
              <div className="panel">
                <div className="entry">
                  <div className="tile" style={{ background: breachBg, color: breachColor }}>
                    <Icon name="shield" size={20} />
                  </div>
                  <div className="grow">
                    <div className="entry-title">{breachTitle}</div>
                    <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                      {ago ? `${t('chk.breach.checked', { ago })} · ` : ''}
                      {t('audit.breachPrivacy')}
                    </div>
                  </div>
                  <button
                    className="pill-fix"
                    disabled={checking || !stats.breachCheckAvailable}
                    onClick={() => void onRunBreachCheck()}
                  >
                    {checking ? '…' : breachStatus === 'unavailable' ? t('audit.breachRetry') : t('audit.breachRun')}
                  </button>
                </div>
              </div>
            </div>
            <p className="muted" style={{ margin: '-6px 4px 0', fontSize: 12 }}>{t('audit.tip')}</p>
          </>
        )}
      </div>
    </>
  );
}

function relAgo(ms: number, t: (k: string, p?: Record<string, string | number>) => string): string {
  const m = Math.floor(ms / 60_000);
  if (m < 60) return t('rel.min', { n: Math.max(1, m) });
  const h = Math.floor(m / 60);
  if (h < 24) return t('rel.hour', { n: h });
  return t('rel.day', { n: Math.floor(h / 24) });
}
