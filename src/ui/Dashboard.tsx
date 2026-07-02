import { useEffect, useMemo, useRef, useState } from 'react';
import { VaultRepository, Entry, Group } from '../services/VaultRepository';
import { EntryEditor } from './EntryEditor';
import { GeneratorScreen } from './GeneratorScreen';
import { Settings } from './Settings';
import { GroupsScreen } from './GroupsScreen';
import { AuditScreen } from './AuditScreen';
import { useT } from '../i18n/i18n';
import { Icon, IconButton, Empty } from './kit';

type Screen =
  | { name: 'list' }
  | { name: 'detail'; id: string }
  | { name: 'edit'; id?: string }
  | { name: 'generator' }
  | { name: 'settings' }
  | { name: 'groups' }
  | { name: 'audit' };

export function Dashboard({ onLock }: { onLock: () => void }) {
  const { t } = useT();
  const [screen, setScreen] = useState<Screen>({ name: 'list' });
  const [entries, setEntries] = useState<Entry[]>([]);
  const [groups, setGroups] = useState<Array<Group & { count: number }>>([]);
  const [activeGroup, setActiveGroup] = useState<string | null>(null); // null = semua
  const [q, setQ] = useState('');
  const [toast, setToast] = useState<string | null>(null);
  // mode seleksi (operasi massal): null = normal
  const [sel, setSel] = useState<Set<string> | null>(null);
  const [pickGroup, setPickGroup] = useState(false);
  const lp = useRef<{ timer?: ReturnType<typeof setTimeout>; fired: boolean }>({ fired: false });

  function pressStart(id: string) {
    lp.current.fired = false;
    lp.current.timer = setTimeout(() => {
      lp.current.fired = true;
      setSel((s) => { const n = new Set(s ?? []); n.add(id); return n; });
    }, 450);
  }
  function pressCancel() { if (lp.current.timer) clearTimeout(lp.current.timer); }
  function toggleSel(id: string) {
    setSel((s) => { const n = new Set(s ?? []); n.has(id) ? n.delete(id) : n.add(id); return n; });
  }
  function entryTap(e: Entry) {
    if (lp.current.fired) { lp.current.fired = false; return; } // klik sisa long-press
    if (sel) toggleSel(e.id);
    else setScreen({ name: 'detail', id: e.id });
  }
  function exitSel() { setSel(null); setPickGroup(false); }

  async function bulkDelete() {
    if (!sel?.size) return;
    if (!confirm(t('sel.deleteConfirm', { n: sel.size }))) return;
    const n = sel.size;
    await VaultRepository.bulkDelete([...sel]);
    exitSel(); await reload(); flash(t('sel.deleted', { n }));
  }
  async function bulkMoveTo(groupId: string) {
    if (!sel?.size) return;
    const n = sel.size;
    await VaultRepository.bulkMove([...sel], groupId);
    exitSel(); await reload(); flash(t('sel.moved', { n }));
  }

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
      onManageGroups={() => setScreen({ name: 'groups' })}
      onOpenAudit={() => setScreen({ name: 'audit' })} />;

  if (screen.name === 'audit')
    return <AuditScreen onBack={() => setScreen({ name: 'list' })}
      onOpenEntry={(id) => setScreen({ name: 'detail', id })} />;

  if (screen.name === 'groups')
    return <GroupsScreen onBack={async () => { await reload(); setScreen({ name: 'settings' }); }} onMsg={flash} />;

  if (screen.name === 'edit' || screen.name === 'detail')
    return (
      <EntryEditor
        entryId={screen.id}
        readOnly={screen.name === 'detail'}
        onBack={async () => { await reload(); setScreen({ name: 'list' }); }}
        onSaved={async () => { await reload(); setScreen({ name: 'list' }); }}
        onEdit={(id) => setScreen({ name: 'edit', id })}
        onCopy={flash}
        onOpenGenerator={() => setScreen({ name: 'generator' })}
      />
    );

  return (
    <>
      {sel ? (
        <header className="topbar between">
          <IconButton icon="close" label={t('sel.cancel')} onClick={exitSel} />
          <h2 className="topbar-title" style={{ textAlign: 'left' }}>{t('sel.count', { n: sel.size })}</h2>
          <div className="row" style={{ gap: 2 }}>
            <IconButton icon="folder" label={t('sel.move')} disabled={!sel.size} onClick={() => setPickGroup(true)} />
            <IconButton icon="trash" label={t('sel.delete')} danger disabled={!sel.size} onClick={bulkDelete} />
          </div>
        </header>
      ) : (
      <header className="topbar between">
        <div className="brand">
          <span className="eyebrow">{t('common.vault')}</span>
          <h2>Strongbox</h2>
        </div>
        <div className="row" style={{ gap: 2 }}>
          <IconButton icon="shield" label={t('dash.tip.audit')} onClick={() => setScreen({ name: 'audit' })} />
          <IconButton icon="generate" label={t('dash.tip.generator')} onClick={() => setScreen({ name: 'generator' })} />
          <IconButton icon="settings" label={t('dash.tip.settings')} onClick={() => setScreen({ name: 'settings' })} />
          <IconButton icon="lock" label={t('dash.tip.lock')} onClick={onLock} />
        </div>
      </header>
      )}

      <div className="pad" style={{ paddingTop: 4, paddingBottom: 8 }}>
        <div className="search-wrap">
          <span className="search-ic"><Icon name="search" size={18} /></span>
          <input className="input" placeholder={t('dash.search')}
            value={q} onChange={(e) => setQ(e.target.value)} autoCapitalize="none" />
        </div>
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

      <div className="pad" style={{ paddingTop: 4 }}>
        <div className="panel">
          {filtered.length === 0 ? (
            <Empty icon={q ? 'search' : 'lock'}
              title={q ? t('dash.emptySearch') : t('dash.empty')}
              hint={q ? undefined : t('dash.emptyHint')} />
          ) : filtered.map((e, i) => (
            <div key={e.id}>
              {i > 0 && <hr className="divider" />}
              <div className={`entry ${sel?.has(e.id) ? 'selected' : ''}`}
                onClick={() => entryTap(e)}
                onPointerDown={() => pressStart(e.id)}
                onPointerUp={pressCancel} onPointerLeave={pressCancel} onPointerMove={pressCancel}
                onContextMenu={(ev) => ev.preventDefault()}>
                <div className={`avatar ${sel?.has(e.id) ? 'checked' : ''}`}>
                  {sel?.has(e.id) ? <Icon name="check" size={18} /> : e.title.charAt(0).toUpperCase()}
                </div>
                <div className="grow">
                  <div className="entry-title row" style={{ gap: 6 }}>
                    {e.favorite && <span style={{ color: 'var(--brass)', display: 'inline-flex' }}><Icon name="star" size={13} /></span>}
                    <span>{e.title}</span>
                  </div>
                  {e.domain && <div className="entry-sub">{e.domain}</div>}
                </div>
                {!sel && <span className="chev"><Icon name="next" size={18} /></span>}
              </div>
            </div>
          ))}
        </div>
      </div>

      {!sel && (
        <button className="fab" title={t('dash.tip.add')} aria-label={t('dash.tip.add')} onClick={() => setScreen({ name: 'edit' })}>
          <Icon name="plus" size={26} />
        </button>
      )}

      {pickGroup && sel && (
        <>
          <div className="sheet-backdrop" onClick={() => setPickGroup(false)} />
          <div className="sheet">
            <div className="pad" style={{ paddingBottom: 8 }}>
              <span className="section-label" style={{ padding: 0 }}>{t('sel.pickGroup')}</span>
            </div>
            {groups.map((g, i) => (
              <div key={g.id}>
                {i > 0 && <hr className="divider" />}
                <div className="entry" onClick={() => void bulkMoveTo(g.id)}>
                  <div className="avatar" style={{ width: 36, height: 36, borderRadius: 10 }}><Icon name="folder" size={16} /></div>
                  <div className="grow"><div className="entry-title">{g.title}</div></div>
                  <span className="entry-sub">{g.count}</span>
                </div>
              </div>
            ))}
          </div>
        </>
      )}
      {toast && <div className="toast"><span className="tk"><Icon name="check" size={16} /></span>{toast}</div>}
    </>
  );
}
