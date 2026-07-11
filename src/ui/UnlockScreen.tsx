import { useEffect, useMemo, useState } from 'react';
import { VaultService } from '../services/VaultService';
import { estimateStrength } from '../services/passwordStrength';
import { useT } from '../i18n/i18n';
import { StrengthMeter, Icon } from './kit';
import { useBack } from './useBack';
import { SyncService, SyncDecision } from '../services/sync';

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
  // pemulihan
  const [recovering, setRecovering] = useState(false);
  const [hasRec, setHasRec] = useState(false);
  const [recKey, setRecKey] = useState('');
  const [resetWord, setResetWord] = useState('');

  // Back perangkat: tutup panel pemulihan dulu; di layar kunci akar → minimize.
  useBack(() => {
    if (recovering) { setRecovering(false); setError(null); return true; }
    return false;
  });

  const [sync, setSync] = useState<'idle' | 'checking' | 'pulled' | 'conflict'>('idle');
  const [syncBusy, setSyncBusy] = useState(false);
  // Gerbang: unlock DILARANG saat sinkron menyentuh app.db (checking/pull/konflik)
  const syncBlocking = sync === 'checking' || sync === 'conflict' || syncBusy;

  // Sinkron antar perangkat: dievaluasi SAAT TERKUNCI (titik teraman — tak ada
  // koneksi DB terbuka, tak ada editan berjalan). Pull otomatis hanya bila
  // tidak ada perubahan lokal yang belum terunggah; selain itu tanya pengguna.
  useEffect(() => {
    (async () => {
      try {
        if (!(await VaultService.isSetup())) return;
        setSync('checking');
        const d: SyncDecision = await SyncService.decide();
        if (d.kind === 'pull') { await SyncService.pull(); setSync('pulled'); }
        else if (d.kind === 'conflict') setSync('conflict');
        else if (d.kind === 'push') { await SyncService.push(); setSync('idle'); }
        else setSync('idle');
      } catch { setSync('idle'); }
    })();
  }, []);

  async function resolveConflict(useCloud: boolean) {
    setSyncBusy(true);
    try {
      if (useCloud) { await SyncService.pull(); setSync('pulled'); }
      else { await SyncService.push(); setSync('idle'); }
    } catch { setSync('idle'); }
    finally { setSyncBusy(false); }
  }

  useEffect(() => {
    (async () => {
      const setup = await VaultService.isSetup();
      if (!setup) {
        setMode((await VaultService.needsV2Migration()) ? 'migrate' : 'setup');
      } else {
        setHasBio(await VaultService.hasBiometric());
        setHasRec(await VaultService.hasRecoveryKey());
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
      // Batal biometrik = keputusan pengguna, bukan kegagalan:
      // 13 = tombol negatif ("Gunakan master password"), 10 = dibatalkan pengguna,
      // 5 = dibatalkan sistem. Kembali senyap ke layar tanpa pesan error.
      if (/biometric_error_(13|10|5):/.test(msg)) { setBusy(false); return; }
      setError(
        msg.includes('invalid_password') ? t('unlock.err.invalid')
        : msg.includes('invalid_recovery_key') ? t('recovery.invalid')
        : msg.includes('biometric_key_invalidated') ? t('unlock.err.bioChanged')
        : friendlyKey ? t(friendlyKey) : t('unlock.err.generic'),
      );
    } finally { setBusy(false); }
  }

  async function doReset() {
    setBusy(true); setError(null);
    try {
      await VaultService.resetVault();
      setRecovering(false); setResetWord(''); setPw(''); setPw2('');
      setMode('setup');
    } catch { setError(t('unlock.err.generic')); }
    finally { setBusy(false); }
  }

  // ───────── panel pemulihan ─────────
  if (recovering) {
    return (
      <div className="stack pad unlock-bg" style={{ justifyContent: 'center', flex: 1, padding: 'calc(28px + var(--safe-t)) 28px calc(28px + var(--safe-b))' }}>
        <LockSeal unlocked={ok} />
        <div className="stack" style={{ gap: 6, textAlign: 'center' }}>
          <span className="eyebrow">{t('common.vault')}</span>
          <h1>{t('unlock.forgot')}</h1>
        </div>

        {hasRec && (
          <div className="stack" style={{ gap: 12 }}>
            <p className="muted" style={{ margin: 0 }}>{t('recovery.haveKey')}</p>
            <input className="input mono" value={recKey} autoCapitalize="characters"
              onChange={(e) => setRecKey(e.target.value)} placeholder={t('recovery.keyPh')} />
            <button className="btn btn-primary btn-block" disabled={busy || recKey.trim().length < 8}
              onClick={() => run(async () => {
                await VaultService.unlockWithRecovery(recKey);
                alert(t('recovery.setNewPw'));
              })}>
              {busy ? t('recovery.unlocking') : t('recovery.unlock')}
            </button>
          </div>
        )}

        {error && <p style={{ color: 'var(--alert)', margin: 0, fontSize: 14 }}>{error}</p>}

        <div className="danger-card stack" style={{ gap: 12 }}>
          <span className="eyebrow" style={{ color: 'var(--alert)' }}>{t('reset.title')}</span>
          <p className="muted" style={{ margin: 0, fontSize: 13 }}>{t('reset.warn')}</p>
          <label className="entry-sub">{t('reset.confirm')}</label>
          <input className="input mono" value={resetWord}
            onChange={(e) => setResetWord(e.target.value)} placeholder={t('reset.word')} autoCapitalize="characters" />
          <button className="btn btn-danger btn-block"
            disabled={busy || resetWord.trim().toUpperCase() !== t('reset.word')}
            onClick={doReset}>{t('reset.button')}</button>
        </div>

        <button className="btn btn-ghost btn-block" disabled={busy}
          onClick={() => { setRecovering(false); setError(null); }}>{t('recovery.back')}</button>
      </div>
    );
  }

  const strength = useMemo(() => estimateStrength(pw), [pw]);

  const title = mode === 'setup' ? t('unlock.title.setup')
    : mode === 'migrate' ? t('unlock.title.migrate') : t('unlock.title.unlock');
  const sub = mode === 'setup' ? t('unlock.sub.setup')
    : mode === 'migrate' ? t('unlock.sub.migrate') : t('unlock.sub.unlock');

  return (
    <div className="stack pad unlock-bg" style={{ justifyContent: 'center', flex: 1, padding: 'calc(28px + var(--safe-t)) 28px calc(28px + var(--safe-b))' }}>
      <LockSeal unlocked={ok} />
      <div className="stack" style={{ gap: 6, textAlign: 'center' }}>
        <span className="eyebrow">{mode === 'migrate' ? t('unlock.eyebrow.migrate') : t('common.vault')}</span>
        <h1>{title}</h1>
        <p className="muted" style={{ margin: 0 }}>{sub}</p>
      </div>

      {mode === 'unlock' && sync !== 'idle' && (
        <div className="panel stack" style={{ gap: 10, padding: 14, borderColor: 'rgba(203,164,94,.3)' }}>
          {sync === 'checking' && <span className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('sync.checking')}</span>}
          {sync === 'pulled' && <span className="entry-sub" style={{ fontFamily: 'var(--body)', color: 'var(--good)' }}>{t('sync.pulled')}</span>}
          {sync === 'conflict' && (
            <>
              <span style={{ fontSize: 14 }}>{t('sync.conflict')}</span>
              <div className="row" style={{ gap: 8 }}>
                <button className="btn btn-ghost grow" disabled={syncBusy}
                  onClick={() => void resolveConflict(false)}>{t('sync.keepLocal')}</button>
                <button className="btn btn-primary grow" disabled={syncBusy}
                  onClick={() => void resolveConflict(true)}>{t('sync.takeCloud')}</button>
              </div>
            </>
          )}
        </div>
      )}

      {mode === 'unlock' && hasBio && (
        <div className="stack" style={{ gap: 10, alignItems: 'center' }}>
          <button className="bio-big" disabled={busy || syncBlocking} aria-label={t('unlock.btn.bio')}
            onClick={() => run(() => VaultService.unlockWithBiometric())}>
            <Icon name="fingerprint" size={40} />
          </button>
          <span className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('unlock.bioHint')}</span>
        </div>
      )}

      <div className="stack" style={{ gap: 12 }}>
        <div className="field">
          <label>{t('unlock.label.master')}</label>
          <input
            className="input mono" type="password" value={pw} autoFocus
            onChange={(e) => setPw(e.target.value)}
            placeholder={mode === 'setup' ? t('unlock.ph.create') : t('unlock.ph.enter')}
          />
          {mode === 'setup' && pw.length > 0 && (
            <StrengthMeter score={strength.score}
              label={t(`gen.strength.${strength.key}`)}
              hint={strength.hintKey ? t(strength.hintKey) : undefined} />
          )}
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
            <button className={hasBio ? 'btn btn-ghost btn-block' : 'btn btn-primary btn-block'} disabled={busy || !pw || syncBlocking}
              onClick={() => run(() => VaultService.unlockWithPassword(pw))}>
              {busy ? t('unlock.btn.unlocking') : t('unlock.btn.unlock')}
            </button>
            <button className="link-btn" onClick={() => { setRecovering(true); setError(null); }}>
              {t('unlock.forgot')}
            </button>
          </>
        )}

        {mode === 'setup' && pw.length > 0 && pw.length < 8 && (
          <p className="muted" style={{ margin: 0, fontSize: 13 }}>{t('unlock.min8')}</p>
        )}
      </div>

      {mode === 'setup' && (
        <p className="entry-sub" style={{ textAlign: 'center', margin: 0 }}>AES-256 · Argon2id · {t('unlock.offline')}</p>
      )}
    </div>
  );
}
