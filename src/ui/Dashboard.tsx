import { useEffect, useMemo, useState } from 'react';
import { VaultRepository, Entry, Group } from '../services/VaultRepository';
import { EntryEditor } from './EntryEditor';
import { GeneratorScreen } from './GeneratorScreen';
import { Settings } from './Settings';
import { GroupsScreen } from './GroupsScreen';
import { useT } from '../i18n/i18n';

type Screen =
  | { name: 'list' }
  | { name: 'detail'; id: string }
  | { name: 'edit'; id?: string }
  | { name: 'generator' }
  | { name: 'settings' }
  | { name: 'groups' };

export function Dashboard({ onLock }: { onLock: () => void }) {
  const { t } = useT();
  const [screen, setScreen] = useState<Screen>({ name: 'list' });
  const [entries, setEntries] = useState<Entry[]>([]);
  const [groups, setGroups] = useState<Array<Group & { count: number }>>([]);
  const [activeGroup, setActiveGroup] = useState<string | null>(null); // null = semua
  const [q, setQ] = useState('');
  const [toast, setToast] = useState<string | null>(null);

  const reload = async () => {
    setEntries(await VaultRepository.listEntries());
    setGroups(await VaultRepository.listGroupsWithCounts());
  };
  useEffect(() => { void reload(); }, []);

  const filtered = useMemo(() => {
    const term = q.trim().toLowerCase();
    return entries.filter((e) => {
      if (activeGroup && e.groupId !== activeGroup) return false;
      if (!term) return true;
      return e.title.toLowerCase().includes(term) || (e.domain ?? '').includes(term);
    });
  }, [entries, q, activeGroup]);

  function flash(msg: string) { setToast(msg); setTimeout(() => setToast(null), 1400); }

  if (screen.name === 'generator')
    return <GeneratorScreen onBack={() => setScreen({ name: 'list' })} onCopy={flash} />;

  if (screen.name === 'settings')
    return <Settings onBack={() => setScreen({ name: 'list' })} onCopyMsg={flash}
      onManageGroups={() => setScreen({ name: 'groups' })} />;

  if (screen.name === 'groups')
    return <GroupsScreen onBack={async () => { await reload(); setScreen({ name: 'settings' }); }} onMsg={flash} />;

  if (screen.name === 'edit' || screen.name === 'detail')
    return (
      <EntryEditor
        entryId={screen.id}
        readOnly={screen.name === 'detail'}
        onBack={() => setScreen({ name: 'list' })}
        onSaved={async () => { await reload(); setScreen({ name: 'list' }); }}
        onEdit={(id) => setScreen({ name: 'edit', id })}
        onCopy={flash}
        onOpenGenerator={() => setScreen({ name: 'generator' })}
      />
    );

  return (
    <>
      <div className="topbar between">
        <div>
          <span className="eyebrow">{t('common.vault')}</span>
          <h2>Pocket</h2>
        </div>
        <div className="row">
          <button className="icon-btn" title={t('dash.tip.generator')} onClick={() => setScreen({ name: 'generator' })}>⌗</button>
          <button className="icon-btn" title={t('dash.tip.settings')} onClick={() => setScreen({ name: 'settings' })}>⚙</button>
          <button className="icon-btn" title={t('dash.tip.lock')} onClick={onLock}>⏻</button>
        </div>
      </div>

      <div className="pad" style={{ paddingTop: 0, paddingBottom: 8 }}>
        <input className="input" placeholder={t('dash.search')}
          value={q} onChange={(e) => setQ(e.target.value)} />
      </div>

      {groups.length > 0 && (
        <div className="chips">
          <button className={`chip ${activeGroup === null ? 'active' : ''}`} onClick={() => setActiveGroup(null)}>
            {t('groups.all')}<span className="count">{entries.length}</span>
          </button>
          {groups.map((g) => (
            <button key={g.id} className={`chip ${activeGroup === g.id ? 'active' : ''}`}
              onClick={() => setActiveGroup(g.id)}>
              {g.title}<span className="count">{g.count}</span>
            </button>
          ))}
        </div>
      )}

      <div className="panel" style={{ margin: '0 20px' }}>
        {filtered.length === 0 ? (
          <div className="pad" style={{ textAlign: 'center' }}>
            <p className="muted" style={{ margin: 0 }}>
              {q ? t('dash.emptySearch') : t('dash.empty')}
            </p>
          </div>
        ) : filtered.map((e, i) => (
          <div key={e.id}>
            {i > 0 && <hr className="divider" />}
            <div className="entry" onClick={() => setScreen({ name: 'detail', id: e.id })}>
              <div className="avatar">{e.title.charAt(0).toUpperCase()}</div>
              <div className="grow">
                <div className="entry-title">{e.title}</div>
                {e.domain && <div className="entry-sub">{e.domain}</div>}
              </div>
              <span className="muted">›</span>
            </div>
          </div>
        ))}
      </div>

      <button className="fab" title={t('dash.tip.add')} onClick={() => setScreen({ name: 'edit' })}>+</button>
      {toast && <div className="toast">{toast}</div>}
    </>
  );
}
