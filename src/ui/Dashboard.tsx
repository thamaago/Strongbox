import { useEffect, useMemo, useRef, useState } from 'react';
import { VaultRepository, Entry, Group } from '../services/VaultRepository';
import { ClipboardSvc } from '../services/clipboard';
import { analyzeVault, getBreachStatus } from '../services/auditStats';
import { Preferences } from '@capacitor/preferences';
import { LocalBackup } from '../services/localBackup';
import { VaultService } from '../services/VaultService';
import { Setup } from '../services/setup';
import { EntryEditor } from './EntryEditor';
import { GeneratorScreen } from './GeneratorScreen';
import { Settings } from './Settings';
import { GroupsScreen } from './GroupsScreen';
import { AuditScreen } from './AuditScreen';
import { ChangePasswordScreen } from './ChangePasswordScreen';

/** Berapa entri yang dirender ke DOM per tahap (lihat "RENDER BERTAHAP"). */
const LIST_PAGE = 150;
import { PasskeysScreen } from './PasskeysScreen';
import { DiagnosticsScreen } from './DiagnosticsScreen';
import { useT } from '../i18n/i18n';
import { Icon, IconButton, Empty, IconName } from './kit';
import { useBack } from './useBack';

type Tab = 'vault' | 'generate' | 'checkup' | 'settings';
type Sub =
  | null
  | { name: 'detail'; id: string }
  | { name: 'edit'; id?: string }
  | { name: 'groups' }
  | { name: 'changePw' }
  | { name: 'passkeys' }
  | { name: 'diagnostics' };

export function Dashboard({ onLock }: { onLock: () => void }) {
  const { t } = useT();
  const [tab, setTab] = useState<Tab>('vault');
  const [sub, setSub] = useState<Sub>(null);
  const [entries, setEntries] = useState<Entry[]>([]);
  const [groups, setGroups] = useState<Array<Group & { count: number }>>([]);
  const [activeGroup, setActiveGroup] = useState<string | null>(null);
  const [q, setQ] = useState('');
  const [toast, setToast] = useState<string | null>(null);
  const [issueCount, setIssueCount] = useState(0);
  const [backupNudge, setBackupNudge] = useState(false);
  const [autofillOn, setAutofillOn] = useState<boolean | null>(null); // null = tak didukung/tak diketahui
  // mode seleksi (operasi massal)
  const [sel, setSel] = useState<Set<string> | null>(null);
  const [pickGroup, setPickGroup] = useState(false);
  const lp = useRef<{ timer?: ReturnType<typeof setTimeout>; fired: boolean }>({ fired: false });

  const reload = async () => {
    setEntries(await VaultRepository.listEntries());
    setGroups(await VaultRepository.listGroupsWithCounts());
    // badge Checkup: entri bermasalah + temuan kebocoran terakhir (di-cache, bukan per render)
    try {
      const stats = await analyzeVault();
      const breach = await getBreachStatus();
      setIssueCount(stats.issueEntryCount + (breach?.found ?? 0));
    } catch { /* vault mungkin terkunci di tengah jalan */ }
    // Panduan cepat: tampil selama salah satu dari (isi-otomatis, folder backup)
    // belum beres — dua hal yang paling menyulitkan orang awam. Bisa ditutup.
    try {
      const dismissed = (await Preferences.get({ key: 'nudge.backup.done' })).value === '1';
      const af = await Setup.autofillStatus().catch(() => ({ supported: false, enabled: false }));
      setAutofillOn(af.supported ? af.enabled : null);
      if (dismissed) { setBackupNudge(false); return; }
      const localSt = await LocalBackup.autoStatus().catch(() => ({ configured: false, lastAuto: 0 }));
      // tampil bila folder BELUM dipilih ATAU isi-otomatis didukung tapi belum aktif
      setBackupNudge(!localSt.configured || (af.supported && !af.enabled));
    } catch { setBackupNudge(false); }
  };

  async function dismissNudge(goSettings: boolean) {
    await Preferences.set({ key: 'nudge.backup.done', value: '1' });
    setBackupNudge(false);
    if (goSettings) setTab('settings');
  }

  /** Aktivasi isi-otomatis SATU KETUKAN: dialog konfirmasi sistem, bukan
   *  menyuruh pengguna menjelajah Setelan Android. */
  async function enableAutofill() {
    try {
      VaultService.expectSystemPicker(); // dialog sistem autofill = background sesaat
      const r = await Setup.requestAutofill();
      setAutofillOn(r.enabled);
      if (r.enabled) flash(t('setup.autofill.on'));
    } catch { /* perangkat tak mendukung — baris sudah tersembunyi */ }
  }
  useEffect(() => { void reload(); }, []);

  function flash(msg: string) { setToast(msg); setTimeout(() => setToast(null), 1400); }

  // ── seleksi (tekan-tahan) ──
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
    if (lp.current.fired) { lp.current.fired = false; return; }
    if (sel) toggleSel(e.id);
    else setSub({ name: 'detail', id: e.id });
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

  // salin password entri sekali-ketuk (baris daftar & kartu favorit)
  async function copyEntryPassword(id: string) {
    const e = await VaultRepository.getEntry(id);
    const f = e?.fields.find((x) => x.secret && x.kind !== 'totp');
    if (!f) { flash(t('dash.noPass')); return; }
    const val = f.value ?? await VaultRepository.revealField(id, f.id);
    if (!val) { flash(t('dash.noPass')); return; }
    await ClipboardSvc.copy(val, { secret: true });
    flash(t('editor.copiedSecret', { label: f.label }));
  }

  function closeSub(after?: Tab) {
    setSub(null);
    if (after) setTab(after);
    void reload();
  }

  // ── Tombol Back perangkat (model tab, konvensi Android) ──
  // Lapisan terdalam dulu → sub-layar → tab lain → tab Vault → cari → akar (minimize).
  // Handler anak (sheet Settings, input Groups, panel Unlock) berjalan lebih dulu (LIFO).
  useBack(() => {
    if (pickGroup) { setPickGroup(false); return true; }
    if (sel) { exitSel(); return true; }
    if (sub) {
      if (sub.name === 'edit') setSub(sub.id ? { name: 'detail', id: sub.id } : null);
      else if (sub.name === 'groups' || sub.name === 'changePw' || sub.name === 'passkeys' || sub.name === 'diagnostics') closeSub('settings');
      else closeSub(); // detail → daftar
      if (sub.name === 'edit' && !sub.id) void reload();
      return true;
    }
    if (tab !== 'vault') { setTab('vault'); return true; } // konvensi: back → tab utama dulu
    if (q) { setQ(''); return true; }
    return false; // akar Vault → minimize oleh service
  });

  const filtered = useMemo(() => {
    const term = q.trim().toLowerCase();
    return entries.filter((e) => {
      if (activeGroup && e.groupId !== activeGroup) return false;
      if (!term) return true;
      return e.title.toLowerCase().includes(term) || (e.domain ?? '').includes(term);
    });
  }, [entries, q, activeGroup]);

  const favorites = useMemo(() => entries.filter((e) => e.favorite).slice(0, 4), [entries]);

  // ═════ RENDER BERTAHAP (hemat memori WebView) ═════
  // Vault besar (ribuan entri) sebelumnya dirender SEKALIGUS ke DOM. Data entri
  // sendiri kecil, tapi ribuan node DOM + handler-nya membengkakkan memori
  // WebView dan bikin scroll tersendat. Kini hanya LIST_PAGE entri pertama yang
  // masuk DOM; sisanya menyusul otomatis saat pengguna menggulir mendekati ujung.
  // Murni soal berapa banyak yang di-DOM — hasil filter/pencarian tidak berubah.
  const [shown, setShown] = useState(LIST_PAGE);
  useEffect(() => { setShown(LIST_PAGE); }, [q, activeGroup, entries.length]);
  const moreRef = useRef<HTMLDivElement | null>(null);
  useEffect(() => {
    const el = moreRef.current;
    if (!el || filtered.length <= shown) return;
    const io = new IntersectionObserver(
      (ents) => { if (ents.some((x) => x.isIntersecting)) setShown((n) => n + LIST_PAGE); },
      { rootMargin: '400px' }, // muat lebih awal agar tak terasa menunggu
    );
    io.observe(el);
    return () => io.disconnect();
  }, [filtered.length, shown]);

  // ═════ SUB-LAYAR (layar penuh, tab bar tersembunyi) ═════
  if (sub?.name === 'groups')
    return <GroupsScreen onBack={() => closeSub('settings')} onMsg={flash} />;

  if (sub?.name === 'changePw')
    return <ChangePasswordScreen onBack={() => closeSub('settings')}
      onDone={(msg) => { flash(msg); closeSub('settings'); }} />;

  if (sub?.name === 'passkeys')
    return <PasskeysScreen onBack={() => closeSub('settings')} onMsg={flash} />;
  if (sub?.name === 'diagnostics')
    return <DiagnosticsScreen onBack={() => closeSub('settings')} onMsg={flash} />;

  if (sub?.name === 'edit' || sub?.name === 'detail') {
    const s = sub;
    return (
      <EntryEditor
        entryId={s.id}
        readOnly={s.name === 'detail'}
        onBack={() => {
          if (s.name === 'edit' && s.id) setSub({ name: 'detail', id: s.id });
          else closeSub();
        }}
        onSaved={() => closeSub()}
        onEdit={(id) => setSub({ name: 'edit', id })}
        onCopy={flash}
      />
    );
  }

  // ═════ KONTEN TAB (hanya tab aktif yang di-mount) ═════
  return (
    <>
      {tab === 'vault' && (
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
                <span className="eyebrow">{t('dash.itemsEyebrow', { n: entries.length })}</span>
                <h2 style={{ fontSize: 22 }}>Strongbox Vault</h2>
              </div>
              <button className="icon-btn" style={{ border: '1px solid var(--line-2)' }}
                title={t('dash.tip.lock')} aria-label={t('dash.tip.lock')} onClick={onLock}>
                <Icon name="lock" />
              </button>
            </header>
          )}

          <div className="pad" style={{ paddingTop: 4, paddingBottom: 8 }}>
            <div className="search-wrap">
              <span className="search-ic"><Icon name="search" size={18} /></span>
              <input className="input" placeholder={t('dash.search')} style={{ borderRadius: 14 }}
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

          {!sel && !q && backupNudge && entries.length > 0 && (
            <div className="pad" style={{ paddingTop: 0, paddingBottom: 8 }}>
              <div className="panel" style={{ padding: 14, borderColor: 'rgba(203,164,94,.3)' }}>
                <div className="row" style={{ gap: 12, marginBottom: 10 }}>
                  <div className="grow">
                    <div className="entry-title" style={{ fontSize: 15 }}>{t('setup.title')}</div>
                    <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('setup.sub')}</div>
                  </div>
                  <IconButton icon="close" label={t('nudge.backup.later')} onClick={() => void dismissNudge(false)} />
                </div>
                {autofillOn !== null && (
                  <div className="row between" style={{ gap: 10, padding: '8px 0' }}>
                    <span className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                      {autofillOn ? '✓ ' : '1. '}{t('setup.autofill.row')}
                    </span>
                    {!autofillOn && (
                      <button className="btn btn-primary" style={{ minHeight: 38, padding: '0 14px' }}
                        onClick={() => void enableAutofill()}>{t('setup.enable')}</button>
                    )}
                  </div>
                )}
                <div className="row between" style={{ gap: 10, padding: '8px 0' }}>
                  <span className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                    {autofillOn !== null ? '2. ' : '1. '}{t('nudge.backup.sub')}
                  </span>
                  <button className="btn btn-ghost" style={{ minHeight: 38, padding: '0 14px' }}
                    onClick={() => void dismissNudge(true)}>{t('nudge.backup.cta')}</button>
                </div>
              </div>
            </div>
          )}

          {!sel && !q && favorites.length > 0 && (
            <div className="pad" style={{ paddingTop: 4, paddingBottom: 0 }}>
              <span className="section-label">{t('dash.favorites')}</span>
              <div className="fav-grid">
                {favorites.map((e) => (
                  <button key={e.id} className="fav-card" onClick={() => void copyEntryPassword(e.id)}>
                    <div className="avatar" style={{ width: 38, height: 38, borderRadius: 11 }}>
                      {e.title.charAt(0).toUpperCase()}
                    </div>
                    <div>
                      <div className="entry-title" style={{ fontSize: 15 }}>{e.title}</div>
                      <div className="hint">{t('dash.copyHint')}</div>
                    </div>
                  </button>
                ))}
              </div>
            </div>
          )}

          <div className="pad" style={{ paddingTop: favorites.length && !q ? 12 : 4 }}>
            {(!q && filtered.length > 0) && <span className="section-label">{t('dash.allItems')}</span>}
            <div className="panel">
              {filtered.length === 0 ? (
                <Empty icon={q ? 'search' : 'lock'}
                  title={q ? t('dash.emptySearch') : t('dash.empty')}
                  hint={q ? undefined : t('dash.emptyHint')} />
              ) : filtered.slice(0, shown).map((e, i) => (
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
                      {(e.username || e.domain) && (
                        <div className="entry-sub">{e.username || e.domain}</div>
                      )}
                    </div>
                    {!sel && (
                      <button className="icon-btn" style={{ width: 40, height: 40 }}
                        title={t('dash.copyPass')} aria-label={t('dash.copyPass')}
                        onClick={(ev) => { ev.stopPropagation(); void copyEntryPassword(e.id); }}>
                        <Icon name="copy" size={18} />
                      </button>
                    )}
                  </div>
                </div>
              ))}
              {filtered.length > shown && (
                // Sentinel tak terlihat: memicu pemuatan tahap berikutnya saat
                // tergulir mendekat. Tanpa teks → tak perlu key i18n baru.
                <div ref={moreRef} style={{ height: 1 }} aria-hidden="true" />
              )}
            </div>
          </div>

          {!sel && (
            <button className="fab" title={t('dash.tip.add')} aria-label={t('dash.tip.add')}
              onClick={() => setSub({ name: 'edit' })}>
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
        </>
      )}

      {tab === 'generate' && <GeneratorScreen onCopy={flash} />}

      {tab === 'checkup' && (
        <AuditScreen
          onFix={(id) => setSub({ name: 'edit', id })}
          onOpenEntry={(id) => setSub({ name: 'detail', id })}
          onStatsChanged={() => void reload()}
        />
      )}

      {tab === 'settings' && (
        <Settings onMsg={flash}
          onManageGroups={() => setSub({ name: 'groups' })}
          onManagePasskeys={() => setSub({ name: 'passkeys' })}
          onDiagnostics={() => setSub({ name: 'diagnostics' })}
          onChangePw={() => setSub({ name: 'changePw' })} />
      )}

      {/* ── bottom tab bar (tersembunyi saat mode seleksi) ── */}
      {!sel && (
        <nav className="tabbar" aria-label="Navigasi utama">
          {([
            ['vault', 'lock', t('tab.vault'), 0],
            ['generate', 'generate', t('tab.generate'), 0],
            ['checkup', 'shield', t('tab.checkup'), issueCount],
            ['settings', 'settings', t('tab.settings'), 0],
          ] as Array<[Tab, IconName, string, number]>).map(([id, icon, label, badge]) => (
            <button key={id} className={`tab ${tab === id ? 'active' : ''}`}
              aria-label={label} aria-current={tab === id}
              onClick={() => { setTab(id); if (id === 'vault') void reload(); }}>
              <Icon name={icon} size={22} />
              <span>{label}</span>
              {badge > 0 && <span className="badge">{badge > 9 ? '9+' : badge}</span>}
            </button>
          ))}
        </nav>
      )}

      {toast && <div className="toast"><span className="tk"><Icon name="check" size={16} /></span>{toast}</div>}
    </>
  );
}
