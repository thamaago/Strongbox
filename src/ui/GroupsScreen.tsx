import { useEffect, useState } from 'react';
import { VaultRepository, Group } from '../services/VaultRepository';
import { useT } from '../i18n/i18n';
import { Header, IconButton, Empty } from './kit';
import { useBack } from './useBack';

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

  // Back perangkat: batalkan input yang sedang aktif dulu.
  useBack(() => {
    if (creating !== null) { setCreating(null); return true; }
    if (editing !== null) { setEditing(null); return true; }
    return false; // diteruskan ke Dashboard (groups → settings)
  });

  return (
    <>
      <Header title={t('groups.manage')} onBack={onBack}
        right={<IconButton icon="plus" label={t('groups.new')} onClick={() => setCreating('')} />} />

      <div className="stack pad" style={{ paddingTop: 4 }}>
        {creating !== null && (
          <input className="input" autoFocus value={creating} placeholder={t('groups.newPh')}
            onChange={(e) => setCreating(e.target.value)} onBlur={create}
            onKeyDown={(e) => { if (e.key === 'Enter') create(); if (e.key === 'Escape') setCreating(null); }} />
        )}

        <div className="panel">
          {groups.length === 0 ? (
            <Empty icon="settings" title={t('groups.empty')} />
          ) : groups.map((g, i) => (
            <div key={g.id}>
              {i > 0 && <hr className="divider" />}
              <div className="row between" style={{ padding: '10px 12px 10px 16px', gap: 10 }}>
                {editing === g.id ? (
                  <input className="input grow" autoFocus value={draft}
                    onChange={(e) => setDraft(e.target.value)} onBlur={() => rename(g.id)}
                    onKeyDown={(e) => { if (e.key === 'Enter') rename(g.id); if (e.key === 'Escape') setEditing(null); }} />
                ) : (
                  <div className="grow" onClick={() => { setEditing(g.id); setDraft(g.title); }} style={{ cursor: 'pointer' }}>
                    <div className="entry-title">{g.title}</div>
                    <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('groups.count', { n: g.count })}</div>
                  </div>
                )}
                <div className="row" style={{ gap: 2 }}>
                  <IconButton icon="edit" label={t('groups.rename')} onClick={() => { setEditing(g.id); setDraft(g.title); }} />
                  <IconButton icon="trash" label={t('groups.delete')} danger onClick={() => remove(g)} />
                </div>
              </div>
            </div>
          ))}
        </div>
        <p className="muted" style={{ margin: '-6px 4px 0', fontSize: 12 }}>{t('groups.caption')}</p>
      </div>
    </>
  );
}
