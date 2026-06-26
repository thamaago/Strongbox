import { useEffect, useState } from 'react';
import { VaultService } from '../services/VaultService';
import { useT } from '../i18n/i18n';

/** Seal kunci — elemen signature. Berputar terbuka saat unlock berhasil. */
function LockSeal({ unlocked }: { unlocked: boolean }) {
  return (
    <div className={`seal ${unlocked ? 'unlocked' : ''}`} aria-hidden>
      <div className="seal-ring" />
      <div className="seal-core">
        <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
          {unlocked
            ? <path d="M7 11V8a5 5 0 0 1 9.9-1M5 11h14v9a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1z" />
            : <path d="M7 11V8a5 5 0 0 1 10 0v3M5 11h14v9a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1z" />}
        </svg>
      </div>
    </div>
  );
}

type Mode = 'unlock' | 'setup' | 'migrate';

export function UnlockScreen({ onUnlocked }: { onUnlocked: () => void }) {
  const { t } = useT();
  const [mode, setMode] = useState<Mode>('unlock');
  const [pw, setPw] = useState('');
  const [pw2, setPw2] = useState('');
  const [hasBio, setHasBio] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [ok, setOk] = useState(false);

  useEffect(() => {
    (async () => {
      const setup = await VaultService.isSetup();
      if (!setup) {
        setMode((await VaultService.needsV2Migration()) ? 'migrate' : 'setup');
      } else {
        setHasBio(await VaultService.hasBiometric());
      }
    })();
  }, []);

  async function run(fn: () => Promise<void>, friendlyKey?: string) {
    setBusy(true); setError(null);
    try {
      await fn();
      setOk(true);
      setTimeout(onUnlocked, 450);
    } catch (e: any) {
      const msg = String(e?.message ?? e);
      setError(
        msg.includes('invalid_password') ? t('unlock.err.invalid')
        : msg.includes('biometric_key_invalidated') ? t('unlock.err.bioChanged')
        : friendlyKey ? t(friendlyKey) : t('unlock.err.generic'),
      );
    } finally { setBusy(false); }
  }

  const title = mode === 'setup' ? t('unlock.title.setup')
    : mode === 'migrate' ? t('unlock.title.migrate') : t('unlock.title.unlock');
  const sub = mode === 'setup' ? t('unlock.sub.setup')
    : mode === 'migrate' ? t('unlock.sub.migrate') : t('unlock.sub.unlock');

  return (
    <div className="stack pad" style={{ justifyContent: 'center', flex: 1 }}>
      <LockSeal unlocked={ok} />
      <div className="stack" style={{ gap: 6, textAlign: 'center' }}>
        <span className="eyebrow">{mode === 'migrate' ? t('unlock.eyebrow.migrate') : t('common.vault')}</span>
        <h1>{title}</h1>
        <p className="muted" style={{ margin: 0 }}>{sub}</p>
      </div>

      <div className="stack" style={{ gap: 12 }}>
        <div className="field">
          <label>{t('unlock.label.master')}</label>
          <input
            className="input mono" type="password" value={pw} autoFocus
            onChange={(e) => setPw(e.target.value)}
            placeholder={mode === 'setup' ? t('unlock.ph.create') : t('unlock.ph.enter')}
          />
        </div>

        {mode === 'setup' && (
          <div className="field">
            <label>{t('unlock.label.repeat')}</label>
            <input className="input mono" type="password" value={pw2}
              onChange={(e) => setPw2(e.target.value)} placeholder={t('unlock.ph.repeat')} />
          </div>
        )}

        {error && <p style={{ color: 'var(--alert)', margin: 0, fontSize: 14 }}>{error}</p>}

        {mode === 'setup' && (
          <button className="btn btn-primary btn-block" disabled={busy || pw.length < 8 || pw !== pw2}
            onClick={() => run(() => VaultService.setup(pw))}>
            {busy ? t('unlock.btn.creating') : t('unlock.btn.create')}
          </button>
        )}
        {mode === 'migrate' && (
          <button className="btn btn-primary btn-block" disabled={busy || !pw}
            onClick={() => run(() => VaultService.migrateFromV2(pw), 'unlock.err.migrate')}>
            {busy ? t('unlock.btn.migrating') : t('unlock.btn.migrate')}
          </button>
        )}
        {mode === 'unlock' && (
          <>
            <button className="btn btn-primary btn-block" disabled={busy || !pw}
              onClick={() => run(() => VaultService.unlockWithPassword(pw))}>
              {busy ? t('unlock.btn.unlocking') : t('unlock.btn.unlock')}
            </button>
            {hasBio && (
              <button className="btn btn-ghost btn-block" disabled={busy}
                onClick={() => run(() => VaultService.unlockWithBiometric())}>
                {t('unlock.btn.bio')}
              </button>
            )}
          </>
        )}

        {mode === 'setup' && pw.length > 0 && pw.length < 8 && (
          <p className="muted" style={{ margin: 0, fontSize: 13 }}>{t('unlock.min8')}</p>
        )}
      </div>
    </div>
  );
}
