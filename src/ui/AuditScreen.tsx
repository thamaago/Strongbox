import { useEffect, useState } from 'react';
import { analyzeVault, getBreachStatus, setBreachStatus, AuditStats, SecretRow, BreachStatus } from '../services/auditStats';
import { checkMany } from '../services/breachCheck';
import { useT } from '../i18n/i18n';
import { Icon, Empty } from './kit';

type Issue = SecretRow & { kind: 'weak' | 'reused' | 'breached'; extra?: number };

export function AuditScreen({ onFix, onOpenEntry, onStatsChanged }: {
  onFix: (id: string) => void;
  onOpenEntry: (id: string) => void;
  onStatsChanged?: () => void;
}) {
  const { t } = useT();
  const [stats, setStats] = useState<AuditStats | null>(null);
  const [breach, setBreach] = useState<BreachStatus | null>(null);
  const [breachHits, setBreachHits] = useState<Issue[]>([]);
  const [checking, setChecking] = useState<{ done: number; total: number } | null>(null);
  const [offline, setOffline] = useState(false);

  useEffect(() => {
    (async () => {
      setStats(await analyzeVault());
      setBreach(await getBreachStatus());
    })();
  }, []);

  async function runBreachCheck() {
    if (!stats || stats.rows.length === 0) return;
    setOffline(false);
    setChecking({ done: 0, total: 0 });
    try {
      const map = await checkMany(stats.rows.map((r) => r.value),
        (done, total) => setChecking({ done, total }));
      if (map.size === 0) { setOffline(true); setChecking(null); return; }
      const hits: Issue[] = stats.rows
        .filter((r) => map.get(r.value)?.breached)
        .map((r) => ({ ...r, kind: 'breached', extra: map.get(r.value)!.count }));
      setBreachHits(hits);
      const st = { time: Date.now(), found: hits.length, checked: map.size };
      await setBreachStatus(st);
      setBreach(st);
      onStatsChanged?.();
    } catch { setOffline(true); }
    finally { setChecking(null); }
  }

  if (!stats) return (
    <><header className="topbar"><div className="brand" style={{ padding: '0 4px' }}>
      <span className="eyebrow">{t('tab.toolsEyebrow')}</span><h2 style={{ fontSize: 24 }}>{t('audit.title')}</h2>
    </div></header><div className="pad" /></>
  );

  const issues: Issue[] = [
    ...stats.weak.map((r) => ({ ...r, kind: 'weak' as const })),
    ...stats.reused.map((r) => ({ ...r, kind: 'reused' as const, extra: r.shared })),
    ...breachHits,
  ];
  const score = stats.score;
  const ringColor = score >= 80 ? 'var(--good)' : score >= 50 ? '#D9A556' : 'var(--alert)';
  const ago = breach ? relAgo(Date.now() - breach.time, t) : null;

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

            {/* kebocoran data — kartu status pasif */}
            <div className="stack" style={{ gap: 0 }}>
              <span className="section-label">{t('audit.sec.breach')}</span>
              <div className="panel">
                {checking ? (
                  <div className="stack" style={{ gap: 10, padding: 16 }}>
                    <span className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                      {t('audit.breachProgress', { done: checking.done, total: checking.total || '…' })}
                    </span>
                    <div className="bar"><span style={{
                      width: checking.total ? `${Math.round((checking.done / checking.total) * 100)}%` : '10%',
                      background: 'var(--brass)' }} /></div>
                  </div>
                ) : (
                  <div className="entry" onClick={() => void runBreachCheck()}>
                    <div className="tile" style={{
                      background: breach && breach.found > 0 ? 'rgba(219,115,89,.12)' : 'rgba(111,181,138,.14)',
                      color: breach && breach.found > 0 ? 'var(--alert)' : 'var(--good)' }}>
                      <Icon name={breach && breach.found > 0 ? 'alert' : 'check'} size={20} />
                    </div>
                    <div className="grow">
                      <div className="entry-title">
                        {offline ? t('audit.breachOffline')
                          : !breach ? t('chk.breach.never')
                          : breach.found > 0 ? t('chk.breach.found', { n: breach.found })
                          : t('chk.breach.none')}
                      </div>
                      <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                        {breach ? t('chk.breach.checked', { ago: ago ?? '' }) : t('audit.breachPrivacy')}
                      </div>
                    </div>
                    <span className="icon-btn" style={{ width: 40, height: 40 }}><Icon name="refresh" size={18} /></span>
                  </div>
                )}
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
