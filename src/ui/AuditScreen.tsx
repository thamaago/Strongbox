import { useEffect, useMemo, useState } from 'react';
import { VaultRepository } from '../services/VaultRepository';
import { estimateStrength } from '../services/passwordStrength';
import { checkMany } from '../services/breachCheck';
import { useT } from '../i18n/i18n';
import { Header, Icon, Empty } from './kit';

interface SecretRow { entryId: string; entryTitle: string; label: string; value: string }
type BreachState =
  | { phase: 'idle' }
  | { phase: 'running'; done: number; total: number }
  | { phase: 'done'; hits: Array<SecretRow & { count: number }>; checked: number }
  | { phase: 'offline' };

export function AuditScreen({ onBack, onOpenEntry }: {
  onBack: () => void; onOpenEntry: (id: string) => void;
}) {
  const { t } = useT();
  const [rows, setRows] = useState<SecretRow[] | null>(null);
  const [breach, setBreach] = useState<BreachState>({ phase: 'idle' });

  useEffect(() => { (async () => setRows(await VaultRepository.listSecretFields()))(); }, []);

  // Analisis lokal (instan, tanpa jaringan): lemah & dipakai ulang.
  const { weak, reused } = useMemo(() => {
    if (!rows) return { weak: [], reused: [] as Array<SecretRow & { shared: number }> };
    const weak = rows.filter((r) => estimateStrength(r.value).score === 0);
    const byValue = new Map<string, SecretRow[]>();
    for (const r of rows) {
      const list = byValue.get(r.value) ?? [];
      list.push(r); byValue.set(r.value, list);
    }
    const reused: Array<SecretRow & { shared: number }> = [];
    for (const list of byValue.values()) {
      // dipakai ulang = nilai sama muncul di >1 ENTRI berbeda
      const entryIds = new Set(list.map((r) => r.entryId));
      if (entryIds.size > 1) for (const r of list) reused.push({ ...r, shared: entryIds.size });
    }
    return { weak, reused };
  }, [rows]);

  async function runBreachCheck() {
    if (!rows || rows.length === 0) return;
    setBreach({ phase: 'running', done: 0, total: 0 });
    try {
      const map = await checkMany(rows.map((r) => r.value),
        (done, total) => setBreach({ phase: 'running', done, total }));
      if (map.size === 0) { setBreach({ phase: 'offline' }); return; }
      const hits = rows
        .filter((r) => map.get(r.value)?.breached)
        .map((r) => ({ ...r, count: map.get(r.value)!.count }));
      setBreach({ phase: 'done', hits, checked: map.size });
    } catch {
      setBreach({ phase: 'offline' });
    }
  }

  const Item = ({ r, sub }: { r: SecretRow; sub: string }) => (
    <div className="entry" onClick={() => onOpenEntry(r.entryId)}>
      <div className="grow">
        <div className="entry-title">{r.entryTitle}</div>
        <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{r.label} · {sub}</div>
      </div>
      <span className="chev"><Icon name="next" size={18} /></span>
    </div>
  );

  const List = ({ items, renderSub }: { items: SecretRow[]; renderSub: (r: any) => string }) =>
    items.length === 0
      ? <div className="pad" style={{ padding: 16 }}><span className="entry-sub" style={{ fontFamily: 'var(--body)', color: 'var(--good)' }}>{t('audit.clean')}</span></div>
      : <>{items.map((r, i) => (
          <div key={`${r.entryId}:${r.label}:${i}`}>
            {i > 0 && <hr className="divider" />}
            <Item r={r} sub={renderSub(r)} />
          </div>
        ))}</>;

  if (rows === null) return <><Header title={t('audit.title')} onBack={onBack} /><div className="pad" /></>;

  const total = rows.length;
  const okCount = Math.max(0, total - weak.length);

  return (
    <>
      <Header title={t('audit.title')} onBack={onBack} />
      <div className="stack pad" style={{ paddingTop: 4 }}>

        {total === 0 ? (
          <div className="panel"><Empty icon="shield" title={t('audit.empty')} /></div>
        ) : (
          <>
            {/* ringkasan */}
            <div className="panel row" style={{ padding: 16, gap: 0 }}>
              {[
                { n: okCount, k: 'audit.sum.ok', color: 'var(--good)' },
                { n: weak.length, k: 'audit.sum.weak', color: weak.length ? 'var(--alert)' : 'var(--mist)' },
                { n: new Set(reused.map((r) => r.entryId)).size, k: 'audit.sum.reused', color: reused.length ? '#D9A556' : 'var(--mist)' },
              ].map((s) => (
                <div key={s.k} className="grow" style={{ textAlign: 'center' }}>
                  <div style={{ fontFamily: 'var(--display)', fontWeight: 700, fontSize: 24, color: s.color }}>{s.n}</div>
                  <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t(s.k)}</div>
                </div>
              ))}
            </div>

            <div className="stack" style={{ gap: 0 }}>
              <span className="section-label">{t('audit.sec.weak')}</span>
              <div className="panel"><List items={weak} renderSub={() => t('audit.weakSub')} /></div>
            </div>

            <div className="stack" style={{ gap: 0 }}>
              <span className="section-label">{t('audit.sec.reused')}</span>
              <div className="panel"><List items={reused} renderSub={(r) => t('audit.reusedSub', { n: r.shared })} /></div>
            </div>

            <div className="stack" style={{ gap: 0 }}>
              <span className="section-label">{t('audit.sec.breach')}</span>
              <div className="panel">
                {breach.phase === 'idle' && (
                  <div className="stack" style={{ gap: 12, padding: 16 }}>
                    <p className="muted" style={{ margin: 0, fontSize: 13 }}>{t('audit.breachPrivacy')}</p>
                    <button className="btn btn-ghost btn-block" onClick={runBreachCheck}>
                      <Icon name="shield" size={18} /> {t('audit.breachRun')}
                    </button>
                  </div>
                )}
                {breach.phase === 'running' && (
                  <div className="stack" style={{ gap: 10, padding: 16 }}>
                    <span className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                      {t('audit.breachProgress', { done: breach.done, total: breach.total || '…' })}
                    </span>
                    <div className="bar"><span style={{
                      width: breach.total ? `${Math.round((breach.done / breach.total) * 100)}%` : '10%',
                      background: 'var(--brass)',
                    }} /></div>
                  </div>
                )}
                {breach.phase === 'offline' && (
                  <div className="stack" style={{ gap: 12, padding: 16 }}>
                    <span className="entry-sub" style={{ fontFamily: 'var(--body)', color: 'var(--alert)' }}>{t('audit.breachOffline')}</span>
                    <button className="btn btn-ghost btn-block" onClick={runBreachCheck}>{t('audit.breachRetry')}</button>
                  </div>
                )}
                {breach.phase === 'done' && (
                  breach.hits.length === 0
                    ? <div className="pad" style={{ padding: 16 }}>
                        <span className="entry-sub" style={{ fontFamily: 'var(--body)', color: 'var(--good)' }}>
                          {t('audit.breachClean', { n: breach.checked })}
                        </span>
                      </div>
                    : <>
                        <div className="row" style={{ padding: '12px 16px', gap: 8, color: 'var(--alert)' }}>
                          <Icon name="alert" size={18} />
                          <span className="entry-sub" style={{ fontFamily: 'var(--body)', color: 'var(--alert)' }}>
                            {t('audit.breachFound', { n: breach.hits.length })}
                          </span>
                        </div>
                        <hr className="divider" />
                        {breach.hits.map((r, i) => (
                          <div key={`${r.entryId}:${r.label}:${i}`}>
                            {i > 0 && <hr className="divider" />}
                            <Item r={r} sub={t('audit.breachSub', { n: r.count.toLocaleString() })} />
                          </div>
                        ))}
                      </>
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
