import { useEffect, useState } from 'react';
import { VaultRepository, Group } from '../services/VaultRepository';
import { useT } from '../i18n/i18n';

type GroupCount = Group & { count: number };

export function GroupsScreen({ onBack, onMsg }: { onBack: () => void; onMsg: (m: string) => void }) {
  const { t } = useT();
  const [groups, setGroups] = useState<GroupCount[]>([]);
  const [editing, setEditing] = useState<string | null>(null);
  const [draft, setDraft] = useState('');
  const [creating, setCreating] = useState<string | null>(null);

  const reload = async () => setGroups(await VaultRepository.listGroupsWithCounts());
  useEffect(() => { void reload(); }, []);

  async function create() {
    const name = (creating ?? '').trim();
    if (!name) { setCreating(null); return; }
    await VaultRepository.createGroup(name);
    setCreating(null); await reload(); onMsg(t('groups.added'));
  }

  async function rename(id: string) {
    const name = draft.trim();
    if (name) { await VaultRepository.renameGroup(id, name); onMsg(t('groups.renamed')); }
    setEditing(null); await reload();
  }

  async function remove(g: GroupCount) {
    if (groups.length <= 1) { onMsg(t('groups.cantDeleteLast')); return; }
    const target = groups.find((x) => x.id !== g.id)!;
    if (confirm(t('groups.deleteConfirm', { name: g.title, target: target.title }))) {
      await VaultRepository.deleteGroup(g.id, target.id);
      await reload(); onMsg(t('groups.deleted'));
    }
  }

  return (
    <>
      <div className="topbar between">
        <button className="icon-btn" onClick={onBack}>‹</button>
        <h2>{t('groups.manage')}</h2>
        <button className="icon-btn" title={t('groups.new')} onClick={() => setCreating('')}>＋</button>
      </div>

      <div className="stack pad" style={{ paddingTop: 4 }}>
        {creating !== null && (
          <input className="input" autoFocus value={creating} placeholder={t('groups.newPh')}
            onChange={(e) => setCreating(e.target.value)} onBlur={create}
            onKeyDown={(e) => { if (e.key === 'Enter') create(); if (e.key === 'Escape') setCreating(null); }} />
        )}

        <div className="panel">
          {groups.length === 0 ? (
            <div className="pad" style={{ textAlign: 'center' }}>
              <p className="muted" style={{ margin: 0 }}>{t('groups.empty')}</p>
            </div>
          ) : groups.map((g, i) => (
            <div key={g.id}>
              {i > 0 && <hr className="divider" />}
              <div className="row between" style={{ padding: '12px 16px', gap: 10 }}>
                {editing === g.id ? (
                  <input className="input grow" autoFocus value={draft}
                    onChange={(e) => setDraft(e.target.value)} onBlur={() => rename(g.id)}
                    onKeyDown={(e) => { if (e.key === 'Enter') rename(g.id); if (e.key === 'Escape') setEditing(null); }} />
                ) : (
                  <div className="grow" onClick={() => { setEditing(g.id); setDraft(g.title); }} style={{ cursor: 'pointer' }}>
                    <div className="entry-title">{g.title}</div>
                    <div className="entry-sub">{t('groups.count', { n: g.count })}</div>
                  </div>
                )}
                <div className="row" style={{ gap: 6 }}>
                  <button className="icon-btn" title={t('groups.rename')}
                    onClick={() => { setEditing(g.id); setDraft(g.title); }}>✎</button>
                  <button className="icon-btn" title={t('groups.delete')}
                    style={{ color: 'var(--alert)' }} onClick={() => remove(g)}>🗑</button>
                </div>
              </div>
            </div>
          ))}
        </div>
      </div>
    </>
  );
}
