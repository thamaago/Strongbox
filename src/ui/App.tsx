import { useEffect, useState, useCallback } from 'react';
import { Preferences } from '@capacitor/preferences';
import { VaultService } from '../services/VaultService';
import { ClipboardSvc } from '../services/clipboard';
import { initLang, needsLangPick, useT } from '../i18n/i18n';
import { LANGS } from '../i18n/strings';
import { PREF_AUTOLOCK_MS } from './Settings';
import { initBackButton } from '../services/backButton';
import { SyncService } from '../services/sync';
import { Icon } from './kit';
import { UnlockScreen } from './UnlockScreen';
import { Dashboard } from './Dashboard';
import './theme.css';

type View = 'loading' | 'langpick' | 'locked' | 'unlocked';

/** Gabungkan perubahan dari perangkat lain bila ada konflik tertunda. */
async function runPendingMerge(): Promise<void> {
  try {
    if (!(await SyncService.hasPendingMerge())) return;
    await SyncService.merge();
    await SyncService.clearPendingMerge();
  } catch { /* biarkan penanda tetap ada — dicoba lagi saat pembukaan berikutnya */ }
}

export default function App() {
  const { t } = useT();
  const [view, setView] = useState<View>('loading');
  const [lockDeadline, setLockDeadline] = useState<number | null>(null);
  const [, setTick] = useState(0); // pemicu render ulang hitung-mundur

  // Lock gate: dengarkan perubahan status dari VaultService.
  useEffect(() => {
    let mounted = true;
    initBackButton();
    (async () => {
      await initLang();
      await ClipboardSvc.init();
      const ms = (await Preferences.get({ key: PREF_AUTOLOCK_MS })).value;
      if (ms) VaultService.setAutoLockMs(Number(ms));
      const unlocked = await VaultService.isUnlocked();
      // Pertama buka (belum pernah memilih bahasa): tampilkan pemilih bahasa
      // sebelum apa pun. Vault yang sudah terbuka tidak diinterupsi.
      if (mounted) setView(unlocked ? 'unlocked' : needsLangPick() ? 'langpick' : 'locked');
    })();
    const off = VaultService.onUnlockChange((u) => {
      // Jangan biarkan emisi 'terkunci' menutup pemilih bahasa pertama-buka —
      // pengguna belum memilih; unlock sungguhan tetap menang (u === true).
      setView((v) => (u ? 'unlocked' : v === 'langpick' ? v : 'locked'));
      // Konflik sinkron digabung SETELAH unlock — merge per-entri butuh kunci
      // aktif untuk membaca vault remote. Kegagalan tidak boleh menghalangi
      // pemakaian app: penanda tetap ada agar dicoba lagi pembukaan berikutnya.
      if (u) void runPendingMerge();
      if (!u) void SyncService.onLocked(); // checkpoint: dorong perubahan lokal ke folder sinkron
    });
    const offWarn = VaultService.onLockWarning(setLockDeadline);
    return () => { mounted = false; off(); offWarn(); };
  }, []);

  // Detik berjalan selama banner peringatan tampil.
  useEffect(() => {
    if (lockDeadline == null) return;
    const id = setInterval(() => setTick((x) => x + 1), 500);
    return () => clearInterval(id);
  }, [lockDeadline]);

  // Setiap interaksi menunda auto-lock (hanya saat terbuka).
  const onInteract = useCallback(() => {
    if (view === 'unlocked') VaultService.notifyActivity();
  }, [view]);

  if (view === 'loading') return <div className="app pad" />;
  if (view === 'langpick') return <LangPickScreen onDone={() => setView('locked')} />;

  return (
    <div
      className="app"
      onPointerDown={onInteract}
      onKeyDown={onInteract}
    >
      {view === 'unlocked'
        ? <Dashboard onLock={() => VaultService.lock()} />
        : <UnlockScreen onUnlocked={() => setView('unlocked')} />}
      {view === 'unlocked' && lockDeadline != null && lockDeadline > Date.now() && (
        <button className="lock-warn" onClick={() => VaultService.notifyActivity()}>
          <Icon name="lock" size={16} />
          <span>{t('lockwarn.msg', { n: Math.max(1, Math.ceil((lockDeadline - Date.now()) / 1000)) })}</span>
          <b>{t('lockwarn.stay')}</b>
        </button>
      )}
    </div>
  );
}

/** Layar pilih bahasa saat pertama kali app dibuka. Pilihan tersimpan lewat
 *  setLang; bisa diganti kapan saja di Pengaturan → Bahasa. */
function LangPickScreen({ onDone }: { onDone: () => void }) {
  const { t, lang, setLang } = useT();
  return (
    <div className="app pad" style={{ display: 'flex', flexDirection: 'column', justifyContent: 'center', minHeight: '100dvh' }}>
      <div style={{ maxWidth: 420, width: '100%', margin: '0 auto' }}>
        <div className="eyebrow">Strongbox Vault</div>
        <h1 style={{ margin: '4px 0 6px' }}>{t('langpick.title')}</h1>
        <p className="entry-sub" style={{ fontFamily: 'var(--body)', marginBottom: 18 }}>{t('langpick.sub')}</p>
        <div className="panel" role="listbox" aria-label={t('langpick.title')}>
          {LANGS.map((l, i) => (
            <div key={l}>
              {i > 0 && <hr className="divider" />}
              <div className="entry" role="option" aria-selected={lang === l}
                onClick={() => { void setLang(l); }}>
                <div className="grow"><span>{t(`lang.${l}`)}</span></div>
                {lang === l && <span style={{ color: 'var(--brass)', display: 'inline-flex' }}><Icon name="check" size={18} /></span>}
              </div>
            </div>
          ))}
        </div>
        <button className="btn btn-primary" style={{ width: '100%', marginTop: 18 }}
          onClick={() => { void setLang(lang).then(onDone); }}>
          {t('langpick.continue')}
        </button>
      </div>
    </div>
  );
}
