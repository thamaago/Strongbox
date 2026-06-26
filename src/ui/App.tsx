import { useEffect, useState, useCallback } from 'react';
import { Preferences } from '@capacitor/preferences';
import { VaultService } from '../services/VaultService';
import { ClipboardSvc } from '../services/clipboard';
import { initLang } from '../i18n/i18n';
import { PREF_AUTOLOCK_MS } from './Settings';
import { UnlockScreen } from './UnlockScreen';
import { Dashboard } from './Dashboard';
import './theme.css';

type View = 'loading' | 'locked' | 'unlocked';

export default function App() {
  const [view, setView] = useState<View>('loading');

  // Lock gate: dengarkan perubahan status dari VaultService.
  useEffect(() => {
    let mounted = true;
    (async () => {
      await initLang();
      await ClipboardSvc.init();
      const ms = (await Preferences.get({ key: PREF_AUTOLOCK_MS })).value;
      if (ms) VaultService.setAutoLockMs(Number(ms));
      const unlocked = await VaultService.isUnlocked();
      if (mounted) setView(unlocked ? 'unlocked' : 'locked');
    })();
    const off = VaultService.onUnlockChange((u) => setView(u ? 'unlocked' : 'locked'));
    return () => { mounted = false; off(); };
  }, []);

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
    </div>
  );
}
