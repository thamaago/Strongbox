import { useEffect, useState } from 'react';
import { ClipboardSvc } from '../services/clipboard';
import { VaultRepository, Group, FieldKind } from '../services/VaultRepository';
import { totpNow, formatCode, isValidTotp } from '../services/totp';
import { generatePassword, defaultOptions } from '../services/passwordGenerator';
import { estimateStrength } from '../services/passwordStrength';
import { useT } from '../i18n/i18n';
import { Header, IconButton, Icon, StrengthMeter } from './kit';

interface EditField { id?: string; label: string; value: string | null; hasValue?: boolean; secret: boolean; kind: FieldKind }

export function EntryEditor(props: {
  entryId?: string;
  readOnly: boolean;
  onBack: () => void;
  onSaved: () => void;
  onEdit: (id: string) => void;
  onCopy: (msg: string) => void;
}) {
  const { t } = useT();
  const { entryId, readOnly } = props;
  const [title, setTitle] = useState('');
  const [domain, setDomain] = useState('');
  const [groupId, setGroupId] = useState<string>('');
  const [groups, setGroups] = useState<Group[]>([]);
  const [newGroup, setNewGroup] = useState<string | null>(null); // null = tidak sedang membuat
  const [fields, setFields] = useState<EditField[]>([
    { label: t('editor.f.username'), value: '', secret: false, kind: 'text' },
    { label: t('editor.f.password'), value: '', secret: true, kind: 'text' },
  ]);
  const [notes, setNotes] = useState('');
  const [fav, setFav] = useState(false);
  const [updatedAt, setUpdatedAt] = useState<number | null>(null);
  const [revealed, setRevealed] = useState<Record<number, boolean>>({});
  const [loaded, setLoaded] = useState(!entryId);

  async function refreshGroups(): Promise<Group[]> {
    const gs = await VaultRepository.listGroups();
    setGroups(gs);
    return gs;
  }

  useEffect(() => {
    (async () => {
      let gs = await refreshGroups();
      if (gs.length === 0) { await VaultRepository.createGroup(t('editor.defaultGroup')); gs = await refreshGroups(); }
      setGroupId(gs[0].id);
      if (entryId) {
        const e = await VaultRepository.getEntry(entryId);
        if (e) {
          setTitle(e.title); setDomain(e.domain ?? ''); setGroupId(e.groupId);
          setNotes(e.notes ?? ''); setFav(e.favorite); setUpdatedAt(e.updatedAt);
          setFields(e.fields.map((f) => ({
            id: f.id,
            label: f.label,
            value: f.value,
            hasValue: f.hasValue,
            secret: f.secret,
            kind: f.kind,
          })));
        }
        setLoaded(true);
      }
    })();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [entryId]);

  async function ensureFieldValue(index: number): Promise<string | null> {
    const f = fields[index];
    if (!f) return null;
    if (f.value !== null) return f.value;
    if (!entryId || !f.id) return null;
    const val = await VaultRepository.revealField(entryId, f.id);
    setFields((fs) => fs.map((x, j) => (j === index ? { ...x, value: val, hasValue: val.length > 0 } : x)));
    return val;
  }

  async function toggleReveal(index: number) {
    const next = !revealed[index];
    if (next && fields[index]?.value === null) {
      await ensureFieldValue(index);
    }
    setRevealed((r) => ({ ...r, [index]: next }));
  }

  async function createGroupInline() {
    const name = (newGroup ?? '').trim();
    if (!name) { setNewGroup(null); return; }
    const g = await VaultRepository.createGroup(name);
    await refreshGroups();
    setGroupId(g.id);
    setNewGroup(null);
  }

  async function copy(index: number, label: string, secret: boolean) {
    const f = fields[index];
    if (!f) return;
    if (secret && entryId && f.id) {
      await VaultRepository.copyFieldToClipboard(entryId, f.id);
      props.onCopy(t('editor.copiedSecret', { label }));
      return;
    }
    const value = await ensureFieldValue(index);
    if (!value) return;
    await ClipboardSvc.copy(value, { secret });
    props.onCopy(secret ? t('editor.copiedSecret', { label }) : t('editor.copied', { label }));
  }

  async function toggleFav() {
    if (!entryId) return;
    const nv = !fav;
    setFav(nv);
    await VaultRepository.setFavorite(entryId, nv);
    props.onCopy(nv ? t('fav.added') : t('fav.removed'));
  }

  async function copyTotp(index: number, label: string) {
    try {
      const f = fields[index];
      if (!f) return;
      if (entryId && f.id) {
        const { code } = await VaultRepository.getTotpCode(entryId, f.id);
        await ClipboardSvc.copy(code, { secret: true });
        props.onCopy(t('editor.copiedSecret', { label }));
        return;
      }
      if (!f.value) return;
      const { code } = await totpNow(f.value);
      await ClipboardSvc.copy(code, { secret: true });
      props.onCopy(t('editor.copiedSecret', { label }));
    } catch { props.onCopy(t('editor.totpInvalid')); }
  }

  async function save() {
    await VaultRepository.saveEntry({
      id: entryId, groupId, title: title.trim(),
      domain: domain.trim() || undefined,
      notes: notes.trim() || undefined,
      fields: fields
        .filter((f) => f.label.trim() && (f.value !== null ? f.value !== '' : Boolean(f.hasValue && f.id)))
        .map((f) => ({
          id: f.id,
          label: f.label.trim(),
          value: f.value,
          secret: f.secret,
          kind: f.kind,
          preserveExisting: f.value === null && Boolean(f.hasValue && f.id),
        })),
    });
    props.onSaved();
  }

  async function remove() {
    if (entryId && confirm(t('editor.confirmDelete'))) {
      await VaultRepository.deleteEntry(entryId);
      props.onSaved();
    }
  }

  if (!loaded) return <div className="pad" />;
  const currentGroup = groups.find((g) => g.id === groupId);

  return (
    <>
      <Header
        title={readOnly ? '' : entryId ? t('editor.edit') : t('editor.new')}
        onBack={props.onBack}
        right={readOnly
          ? <>
              <button className="icon-btn" title={fav ? t('fav.remove') : t('fav.add')} aria-label={fav ? t('fav.remove') : t('fav.add')}
                style={fav ? { color: 'var(--brass)' } : undefined} onClick={toggleFav}>
                <Icon name="star" />
              </button>
              <IconButton icon="edit" label={t('editor.edit')} onClick={() => entryId && props.onEdit(entryId)} />
            </>
          : <button className="btn btn-primary" disabled={!title.trim()} onClick={save}>{t('editor.save')}</button>}
      />

      <div className="stack pad" style={{ paddingTop: 4 }}>
        {!readOnly && (
          <>
            <div className="field">
              <label>{t('editor.field.name')}</label>
              <input className="input" value={title} onChange={(e) => setTitle(e.target.value)}
                placeholder={t('editor.field.name.ph')} autoFocus />
            </div>
            <div className="field">
              <label>{t('editor.field.domain')}</label>
              <input className="input mono" value={domain} onChange={(e) => setDomain(e.target.value)}
                placeholder={t('editor.field.domain.ph')} autoCapitalize="none" />
            </div>

            <div className="field">
              <label>{t('editor.group')}</label>
              <div className="chips" style={{ padding: 0 }}>
                {groups.map((g) => (
                  <button key={g.id} type="button"
                    className={`chip ${groupId === g.id ? 'active' : ''}`}
                    onClick={() => setGroupId(g.id)}>{g.title}</button>
                ))}
                {newGroup === null ? (
                  <button type="button" className="chip" onClick={() => setNewGroup('')}>＋ {t('groups.new')}</button>
                ) : (
                  <input className="input" autoFocus value={newGroup}
                    style={{ width: 160, padding: '8px 12px' }}
                    placeholder={t('groups.newPh')}
                    onChange={(e) => setNewGroup(e.target.value)}
                    onBlur={createGroupInline}
                    onKeyDown={(e) => { if (e.key === 'Enter') createGroupInline(); if (e.key === 'Escape') setNewGroup(null); }} />
                )}
              </div>
            </div>
          </>
        )}

        {readOnly && (
          <div className="stack" style={{ alignItems: 'center', gap: 10, paddingTop: 2 }}>
            <div className="avatar" style={{ width: 64, height: 64, borderRadius: 18, fontSize: 26 }}>
              {title.charAt(0).toUpperCase()}
            </div>
            <h2 style={{ fontSize: 24, textAlign: 'center' }}>{title}</h2>
            <span className="entry-sub">
              {[domain || null, currentGroup?.title || null].filter(Boolean).join(' · ')}
            </span>
            <div className="qa-row" style={{ width: '100%', marginTop: 6 }}>
              {(() => {
                const userIdx = fields.findIndex((f) => !f.secret && f.kind !== 'totp');
                const passIdx = fields.findIndex((f) => f.secret && f.kind !== 'totp');
                const totpIdx = fields.findIndex((f) => f.kind === 'totp');
                const items = [
                  userIdx >= 0 && { label: t('qa.user'), fn: () => void copy(userIdx, fields[userIdx].label, false) },
                  passIdx >= 0 && { label: t('qa.pass'), fn: () => void copy(passIdx, fields[passIdx].label, true) },
                  totpIdx >= 0 && { label: t('qa.totp'), fn: () => void copyTotp(totpIdx, fields[totpIdx].label) },
                ].filter(Boolean) as Array<{ label: string; fn: () => void }>;
                return items.map((it) => (
                  <button key={it.label} className="qa" onClick={it.fn}
                    style={items.length === 2 ? { gridColumn: 'span 1' } : undefined}>
                    <Icon name="copy" size={19} />
                    <span>{it.label}</span>
                  </button>
                ));
              })()}
            </div>
          </div>
        )}

        <div className="panel">
          {fields.map((f, i) => (
            <div key={i}>
              {i > 0 && <hr className="divider" />}
              <div className="stack" style={{ gap: 8, padding: 16 }}>
                {readOnly ? (
                  f.kind === 'totp' ? (
                    <>
                      <div className="row between">
                        <span className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{f.label}</span>
                        <div className="row" style={{ gap: 2 }}>
                          <IconButton icon={revealed[i] ? 'eyeOff' : 'eye'}
                            label={revealed[i] ? t('editor.hide') : t('editor.totpShowSecret')}
                            onClick={() => void toggleReveal(i)} />
                          <IconButton icon="copy" label={t('editor.copy')} onClick={() => void copyTotp(i, f.label)} />
                        </div>
                      </div>
                      {entryId && f.id ? (
                        <TotpCode entryId={entryId} fieldId={f.id} invalidLabel={t('editor.totpInvalid')} />
                      ) : f.value !== null ? (
                        <TotpCode value={f.value} invalidLabel={t('editor.totpInvalid')} />
                      ) : null}
                      {revealed[i] && f.value !== null && <div className="cred" style={{ fontSize: 12, color: 'var(--mist)' }}>{f.value}</div>}
                    </>
                  ) : (
                  <>
                    <div className="row between">
                      <span className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{f.label}</span>
                      <div className="row" style={{ gap: 2 }}>
                        {f.secret && (
                          <IconButton icon={revealed[i] ? 'eyeOff' : 'eye'}
                            label={revealed[i] ? t('editor.hide') : t('editor.reveal')}
                            onClick={() => void toggleReveal(i)} />
                        )}
                        <IconButton icon="copy" label={t('editor.copy')} onClick={() => void copy(i, f.label, f.secret)} />
                      </div>
                    </div>
                    <div className={`cred ${f.secret && !revealed[i] ? 'hidden' : ''}`}>
                      {f.secret && (!revealed[i] || f.value === null)
                        ? '•'.repeat(Math.min(16, f.value?.length || 8))
                        : (f.value ?? '')}
                    </div>
                  </>
                  )
                ) : (
                  <>
                    <div className="row" style={{ gap: 8 }}>
                      <input className="input grow" value={f.label}
                        onChange={(e) => setFields((fs) => fs.map((x, j) => j === i ? { ...x, label: e.target.value } : x))}
                        placeholder={t('editor.label.ph')} />
                      <IconButton icon="close" label={t('editor.removeField')} danger
                        onClick={() => setFields((fs) => fs.filter((_, j) => j !== i))} />
                    </div>
                    <div className="row" style={{ gap: 8 }}>
                      <input className="input mono grow" value={f.value ?? ''}
                        onChange={(e) => setFields((fs) => fs.map((x, j) => j === i ? { ...x, value: e.target.value } : x))}
                        placeholder={f.value === null && f.hasValue ? '••••••••' : (f.kind === 'totp' ? t('editor.totp.ph') : t('editor.value.ph'))} autoCapitalize="none" />
                      {f.secret && f.kind !== 'totp' && (
                        <IconButton icon="generate" label={t('editor.genInline')}
                          onClick={() => setFields((fs) => fs.map((x, j) =>
                            j === i ? { ...x, value: generatePassword(defaultOptions) } : x))} />
                      )}
                    </div>
                    {f.secret && f.kind !== 'totp' && (f.value?.length ?? 0) > 0 && (
                      <StrengthMeter score={estimateStrength(f.value!).score}
                        label={t(`gen.strength.${estimateStrength(f.value!).key}`)} />
                    )}
                    {f.kind === 'totp' && (f.value?.length ?? 0) > 0 && !isValidTotp(f.value!) && (
                      <span className="entry-sub" style={{ fontFamily: 'var(--body)', color: 'var(--alert)' }}>{t('editor.totpInvalid')}</span>
                    )}
                  </>
                )}
              </div>
            </div>
          ))}
        </div>

        {!readOnly && (
          <div className="row" style={{ gap: 8 }}>
            <button className="btn btn-ghost grow"
              onClick={() => setFields((fs) => [...fs, { label: '', value: '', secret: false, kind: 'text' }])}>
              {t('editor.addField')}
            </button>
            {!fields.some((f) => f.kind === 'totp') && (
              <button className="btn btn-ghost grow"
                onClick={() => setFields((fs) => [...fs, { label: 'TOTP', value: '', secret: true, kind: 'totp' }])}>
                {t('editor.addTotp')}
              </button>
            )}
          </div>
        )}

        {!readOnly && (
          <div className="field">
            <label>{t('editor.notes')}</label>
            <textarea className="input" rows={4} value={notes}
              onChange={(e) => setNotes(e.target.value)}
              placeholder={t('editor.notes.ph')}
              style={{ resize: 'vertical', minHeight: 96, fontFamily: 'var(--body)' }} />
          </div>
        )}

        {readOnly && notes && (
          <div className="stack" style={{ gap: 0 }}>
            <span className="section-label">{t('editor.notes')}</span>
            <div className="panel" style={{ padding: 16 }}>
              <div className="cred" style={{ fontFamily: 'var(--body)', whiteSpace: 'pre-wrap', fontSize: 15 }}>{notes}</div>
            </div>
          </div>
        )}
        {readOnly && entryId && (
          <button className="btn btn-danger btn-block" onClick={remove}>{t('editor.delete')}</button>
        )}
        {readOnly && updatedAt && (() => {
          const pass = fields.find((f) => f.secret && f.kind !== 'totp');
          const sk = pass && pass.value !== null ? estimateStrength(pass.value).key : null;
          return (
            <p className="entry-sub" style={{ textAlign: 'center', margin: 0 }}>
              {t('detail.lastChanged', { when: relWhen(updatedAt, t) })}{sk ? ` · ${t(`gen.strength.${sk}`)}` : ''}
            </p>
          );
        })()}
      </div>
    </>
  );
}


/** Kode TOTP live: dihitung native via `VaultDb.getTotpCode` tanpa mengirim secret ke JS. */
function TotpCode({ entryId, fieldId, value, invalidLabel }: {
  entryId?: string; fieldId?: string; value?: string; invalidLabel: string;
}) {
  const [state, setState] = useState<{ code: string; remaining: number; period: number } | null | 'invalid'>(null);
  useEffect(() => {
    let alive = true;
    const tick = async () => {
      try {
        if (entryId && fieldId) {
          const r = await VaultRepository.getTotpCode(entryId, fieldId);
          if (alive) setState({ code: r.code, remaining: r.remainingSeconds, period: r.period });
        } else if (value) {
          const r = await totpNow(value);
          if (alive) setState(r);
        }
      } catch {
        if (alive) setState('invalid');
      }
    };
    void tick();
    const id = setInterval(tick, 1000);
    return () => { alive = false; clearInterval(id); };
  }, [entryId, fieldId, value]);

  if (state === 'invalid') return <span className="entry-sub" style={{ fontFamily: 'var(--body)', color: 'var(--alert)' }}>{invalidLabel}</span>;
  if (!state) return <div className="cred">··· ···</div>;
  const pct = Math.round((state.remaining / state.period) * 100);
  const ringColor = state.remaining <= 5 ? 'var(--alert)' : 'var(--good)';
  return (
    <div className="row between">
      <div className="cred" style={{ fontSize: 28, letterSpacing: '.06em' }}>{formatCode(state.code)}</div>
      <div className="ring" style={{ width: 44, height: 44, background: `conic-gradient(${ringColor} ${pct}%, var(--panel2) 0)` }}
        aria-label={`${state.remaining}s`}>
        <div className="ring-in" style={{ width: 34, height: 34, fontSize: 12 }}>{state.remaining}</div>
      </div>
    </div>
  );
}

/** Waktu relatif kasar untuk caption "Terakhir diubah …". */
function relWhen(ts: number, t: (k: string, p?: Record<string, string | number>) => string): string {
  const d = Math.floor((Date.now() - ts) / 86_400_000);
  if (d < 1) return t('rel.today');
  if (d < 30) return t('rel.days', { n: d });
  if (d < 365) return t('rel.months', { n: Math.floor(d / 30) });
  return t('rel.years', { n: Math.floor(d / 365) });
}
