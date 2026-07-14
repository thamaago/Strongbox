import { useEffect, useState, useCallback } from 'react';
import { Preferences } from '@capacitor/preferences';
import { VaultService } from '../services/VaultService';
import { ClipboardSvc } from '../services/clipboard';
import { initLang } from '../i18n/i18n';
import { PREF_AUTOLOCK_MS } from './Settings';
import { initBackButton } from '../services/backButton';
import { SyncService } from '../services/sync';
import { useT } from '../i18n/i18n';
import { Icon } from './kit';
import { UnlockScreen } from './UnlockScreen';
import { Dashboard } from './Dashboard';
import './theme.css';

type View = 'loading' | 'locked' | 'unlocked';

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
      if (mounted) setView(unlocked ? 'unlocked' : 'locked');
    })();
    const off = VaultService.onUnlockChange((u) => {
      setView(u ? 'unlocked' : 'locked');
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
