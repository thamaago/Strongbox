import { useEffect, useState } from 'react';
import { ClipboardSvc } from '../services/clipboard';
import { VaultRepository, Group } from '../services/VaultRepository';
import { useT } from '../i18n/i18n';

interface EditField { label: string; value: string; secret: boolean }

export function EntryEditor(props: {
  entryId?: string;
  readOnly: boolean;
  onBack: () => void;
  onSaved: () => void;
  onEdit: (id: string) => void;
  onCopy: (msg: string) => void;
  onOpenGenerator: () => void;
}) {
  const { t } = useT();
  const { entryId, readOnly } = props;
  const [title, setTitle] = useState('');
  const [domain, setDomain] = useState('');
  const [groupId, setGroupId] = useState<string>('');
  const [groups, setGroups] = useState<Group[]>([]);
  const [newGroup, setNewGroup] = useState<string | null>(null); // null = tidak sedang membuat
  const [fields, setFields] = useState<EditField[]>([
    { label: t('editor.f.username'), value: '', secret: false },
    { label: t('editor.f.password'), value: '', secret: true },
  ]);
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
          setFields(e.fields.map((f) => ({ label: f.label, value: f.value, secret: f.secret })));
        }
        setLoaded(true);
      }
    })();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [entryId]);

  async function createGroupInline() {
    const name = (newGroup ?? '').trim();
    if (!name) { setNewGroup(null); return; }
    const g = await VaultRepository.createGroup(name);
    await refreshGroups();
    setGroupId(g.id);
    setNewGroup(null);
  }

  async function copy(value: string, label: string, secret: boolean) {
    await ClipboardSvc.copy(value, { secret });
    props.onCopy(secret ? t('editor.copiedSecret', { label }) : t('editor.copied', { label }));
  }

  async function save() {
    await VaultRepository.saveEntry({
      id: entryId, groupId, title: title.trim(),
      domain: domain.trim() || undefined,
      fields: fields.filter((f) => f.label.trim() && f.value !== ''),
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
      <div className="topbar between">
        <button className="icon-btn" onClick={props.onBack}>‹</button>
        <h2>{readOnly ? title || t('editor.credential') : entryId ? t('editor.edit') : t('editor.new')}</h2>
        {readOnly
          ? <button className="icon-btn" title={t('editor.edit')} onClick={() => entryId && props.onEdit(entryId)}>✎</button>
          : <button className="btn btn-primary" disabled={!title.trim()} onClick={save}>{t('editor.save')}</button>}
      </div>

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

        {readOnly && currentGroup && (
          <span className="entry-sub">{t('editor.group')}: {currentGroup.title}</span>
        )}

        <div className="panel">
          {fields.map((f, i) => (
            <div key={i}>
              {i > 0 && <hr className="divider" />}
              <div className="stack" style={{ gap: 8, padding: 16 }}>
                {readOnly ? (
                  <>
                    <div className="row between">
                      <span className="entry-sub">{f.label}</span>
                      <div className="row" style={{ gap: 8 }}>
                        {f.secret && (
                          <button className="icon-btn" title={revealed[i] ? t('editor.hide') : t('editor.reveal')}
                            onClick={() => setRevealed((r) => ({ ...r, [i]: !r[i] }))}>
                            {revealed[i] ? '🙈' : '👁'}
                          </button>
                        )}
                        <button className="icon-btn" title={t('editor.copy')} onClick={() => copy(f.value, f.label, f.secret)}>⧉</button>
                      </div>
                    </div>
                    <div className={`cred ${f.secret && !revealed[i] ? 'hidden' : ''}`}>
                      {f.secret && !revealed[i] ? '•'.repeat(Math.min(16, f.value.length || 8)) : f.value}
                    </div>
                  </>
                ) : (
                  <>
                    <input className="input" value={f.label}
                      onChange={(e) => setFields((fs) => fs.map((x, j) => j === i ? { ...x, label: e.target.value } : x))}
                      placeholder={t('editor.label.ph')} />
                    <div className="row" style={{ gap: 8 }}>
                      <input className="input mono grow" value={f.value}
                        onChange={(e) => setFields((fs) => fs.map((x, j) => j === i ? { ...x, value: e.target.value } : x))}
                        placeholder={t('editor.value.ph')} autoCapitalize="none" />
                      {f.secret && (
                        <button className="btn btn-ghost" title={t('gen.title')}
                          onClick={props.onOpenGenerator}>⌗</button>
                      )}
                    </div>
                  </>
                )}
              </div>
            </div>
          ))}
        </div>

        {!readOnly && (
          <button className="btn btn-ghost btn-block"
            onClick={() => setFields((fs) => [...fs, { label: '', value: '', secret: false }])}>
            {t('editor.addField')}
          </button>
        )}
        {readOnly && entryId && (
          <button className="btn btn-danger btn-block" onClick={remove}>{t('editor.delete')}</button>
        )}
      </div>
    </>
  );
}
