import { useEffect, useState } from 'react';
import { Preferences } from '@capacitor/preferences';
import { VaultService } from '../services/VaultService';
import { ClipboardSvc } from '../services/clipboard';
import type { BackupState } from '../services/driveBackup';
import { useT } from '../i18n/i18n';
import type { Lang } from '../i18n/strings';

export const PREF_AUTOLOCK_MS = 'vault.autoLockMs';

export function Settings({ onBack, onCopyMsg, onManageGroups }: { onBack: () => void; onCopyMsg: (m: string) => void; onManageGroups: () => void }) {
  const { t, lang, setLang } = useT();
  const [hasBio, setHasBio] = useState(false);
  const [autoLock, setAutoLock] = useState(90_000);
  const [clip, setClip] = useState(ClipboardSvc.getClearMs());
  const [changing, setChanging] = useState(false);
  const [pw, setPw] = useState('');
  const [pw2, setPw2] = useState('');
  const [busy, setBusy] = useState(false);
  const [drive, setDrive] = useState<{ signedIn: boolean; email: string }>({ signedIn: false, email: '' });
  const [lastBackup, setLastBackup] = useState<number | null>(null);
  const [backupBusy, setBackupBusy] = useState<'' | 'backup' | 'restore' | 'export' | 'import'>('');
  const [auto, setAuto] = useState<{ enabled: boolean; hours: number }>({ enabled: false, hours: 24 });
  const [bstate, setBstate] = useState<BackupState | null>(null);

  const AUTOLOCK_OPTIONS = [
    { key: 'opt.sec30', ms: 30_000 },
    { key: 'opt.min1', ms: 60_000 },
    { key: 'opt.min2', ms: 120_000 },
    { key: 'opt.min5', ms: 300_000 },
  ];
  const CLIPBOARD_OPTIONS = [
    { key: 'opt.off', ms: 0 },
    { key: 'opt.sec15', ms: 15_000 },
    { key: 'opt.sec30', ms: 30_000 },
    { key: 'opt.sec60', ms: 60_000 },
  ];
  const LANGS: Lang[] = ['id', 'en'];

  useEffect(() => {
    (async () => {
      setHasBio(await VaultService.hasBiometric());
      const v = (await Preferences.get({ key: PREF_AUTOLOCK_MS })).value;
      if (v) setAutoLock(Number(v));
      setDrive(await VaultService.driveStatus());
      setLastBackup(await VaultService.lastBackup());
      setAuto(await VaultService.getAutoBackup());
      setBstate(await VaultService.getBackupState());
    })();
  }, []);

  async function refreshBackupState() {
    try { setBstate(await VaultService.getBackupState()); setLastBackup(await VaultService.lastBackup()); } catch { /* noop */ }
  }

  async function toggleAuto(on: boolean) {
    setAuto((a) => ({ ...a, enabled: on }));
    try { await VaultService.setAutoBackup(on, auto.hours); await refreshBackupState(); }
    catch { onCopyMsg(t('backup.fail')); setAuto((a) => ({ ...a, enabled: !on })); }
  }
  async function pickInterval(hours: number) {
    setAuto((a) => ({ ...a, hours }));
    if (auto.enabled) await VaultService.setAutoBackup(true, hours);
  }
  async function exportLocal() {
    setBackupBusy('export');
    try { await VaultService.exportLocal(); onCopyMsg(t('backup.exported')); }
    catch { onCopyMsg(t('backup.fail')); }
    finally { setBackupBusy(''); }
  }
  async function importLocal() {
    if (!confirm(t('backup.importConfirm'))) return;
    setBackupBusy('import');
    try { await VaultService.importLocal(); onCopyMsg(t('backup.imported')); }
    catch { onCopyMsg(t('backup.fail')); setBackupBusy(''); }
    // sukses → lock memicu pindah ke layar unlock
  }

  async function driveSignIn() {
    setBackupBusy('backup');
    try { setDrive(await VaultService.driveSignIn()); } catch { onCopyMsg(t('backup.fail')); }
    finally { setBackupBusy(''); }
  }
  async function driveSignOut() {
    await VaultService.driveSignOut(); setDrive({ signedIn: false, email: '' });
  }
  async function backupNow() {
    setBackupBusy('backup');
    try { const r = await VaultService.backupNow(); setLastBackup(r.time); onCopyMsg(t('backup.done')); }
    catch { onCopyMsg(t('backup.fail')); }
    finally { setBackupBusy(''); await refreshBackupState(); }
  }
  async function restore() {
    if (!confirm(t('backup.restoreConfirm'))) return;
    setBackupBusy('restore');
    try { await VaultService.restoreFromDrive(); onCopyMsg(t('backup.restored')); }
    catch { onCopyMsg(t('backup.fail')); setBackupBusy(''); }
    // sukses → VaultService.lock() memicu pindah ke layar unlock
  }

  async function toggleBio(on: boolean) {
    setBusy(true);
    try {
      if (on) { await VaultService.enableBiometric(); setHasBio(true); onCopyMsg(t('settings.bio.on')); }
      else { await VaultService.disableBiometric(); setHasBio(false); onCopyMsg(t('settings.bio.off')); }
    } catch { onCopyMsg(t('settings.bio.fail')); }
    finally { setBusy(false); }
  }

  async function pickAutoLock(ms: number) {
    setAutoLock(ms);
    VaultService.setAutoLockMs(ms);
    await Preferences.set({ key: PREF_AUTOLOCK_MS, value: String(ms) });
  }
  async function pickClip(ms: number) { setClip(ms); await ClipboardSvc.setClearMs(ms); }

  async function changePassword() {
    setBusy(true);
    try {
      await VaultService.changePassword(pw);
      setChanging(false); setPw(''); setPw2('');
      onCopyMsg(t('settings.pwUpdated'));
    } catch { onCopyMsg(t('settings.pwFail')); }
    finally { setBusy(false); }
  }

  const Section = ({ title, children }: { title: string; children: React.ReactNode }) => (
    <>
      <span className="eyebrow">{title}</span>
      <div className="panel">{children}</div>
    </>
  );
  const Choice = ({ label, on, onClick, first }: { label: string; on: boolean; onClick: () => void; first: boolean }) => (
    <div>
      {!first && <hr className="divider" />}
      <div className="entry" onClick={onClick}>
        <div className="grow"><span>{label}</span></div>
        {on && <span style={{ color: 'var(--brass)' }}>✓</span>}
      </div>
    </div>
  );

  return (
    <>
      <div className="topbar between">
        <button className="icon-btn" onClick={onBack}>‹</button>
        <h2>{t('settings.title')}</h2>
        <span style={{ width: 40 }} />
      </div>

      <div className="stack pad" style={{ paddingTop: 4 }}>
        <Section title={t('settings.sec.login')}>
          <label className="row between" style={{ padding: '14px 16px', cursor: 'pointer' }}>
            <span>{t('settings.bio')}</span>
            <input type="checkbox" checked={hasBio} disabled={busy}
              onChange={(e) => toggleBio(e.target.checked)}
              style={{ accentColor: 'var(--brass)', width: 20, height: 20 }} />
          </label>
          <hr className="divider" />
          <div className="entry" onClick={() => setChanging((c) => !c)}>
            <div className="grow"><span>{t('settings.changePw')}</span></div>
            <span className="muted">{changing ? '×' : '›'}</span>
          </div>
          {changing && (
            <div className="stack" style={{ gap: 10, padding: 16, paddingTop: 4 }}>
              <input className="input mono" type="password" placeholder={t('settings.newPw')}
                value={pw} onChange={(e) => setPw(e.target.value)} />
              <input className="input mono" type="password" placeholder={t('settings.repeatPw')}
                value={pw2} onChange={(e) => setPw2(e.target.value)} />
              <button className="btn btn-primary btn-block"
                disabled={busy || pw.length < 8 || pw !== pw2} onClick={changePassword}>
                {busy ? t('settings.updating') : t('settings.update')}
              </button>
              <p className="muted" style={{ margin: 0, fontSize: 13 }}>{t('settings.pwHint')}</p>
            </div>
          )}
        </Section>

        <Section title={t('settings.sec.autolock')}>
          {AUTOLOCK_OPTIONS.map((o, i) => (
            <Choice key={o.ms} label={t(o.key)} on={autoLock === o.ms} first={i === 0} onClick={() => pickAutoLock(o.ms)} />
          ))}
        </Section>

        <Section title={t('settings.sec.clipboard')}>
          {CLIPBOARD_OPTIONS.map((o, i) => (
            <Choice key={o.ms} label={t(o.key)} on={clip === o.ms} first={i === 0} onClick={() => pickClip(o.ms)} />
          ))}
        </Section>

        <Section title={t('settings.sec.backup')}>
          {!drive.signedIn ? (
            <div className="entry" onClick={driveSignIn}>
              <div className="grow"><span>{t('backup.signIn')}</span></div>
              <span className="muted">{backupBusy === 'backup' ? '…' : '›'}</span>
            </div>
          ) : (
            <>
              <div className="row between" style={{ padding: '12px 16px' }}>
                <div className="grow">
                  <div className="entry-sub">{t('backup.signedInAs', { email: drive.email })}</div>
                  <div className="entry-sub">
                    {lastBackup ? t('backup.last', { when: new Date(lastBackup).toLocaleString() }) : t('backup.never')}
                  </div>
                  {bstate && (
                    <div className="entry-sub" style={{ color: bstate.lastStatus === 'fail' ? 'var(--alert)' : undefined }}>
                      {bstate.running ? t('backup.state.running')
                        : `${t('backup.auto')}: ${bstate.scheduled ? t('backup.state.scheduled') : t('backup.state.off')}`}
                      {bstate.lastStatus && bstate.lastTime > 0
                        ? ' · ' + t('backup.lastRun', {
                            when: new Date(bstate.lastTime).toLocaleString(),
                            status: bstate.lastStatus === 'ok' ? t('backup.status.ok') : t('backup.status.fail'),
                          })
                        : ''}
                    </div>
                  )}
                </div>
                <button className="icon-btn" title={t('backup.signOut')} onClick={driveSignOut}>⏏</button>
              </div>
              <hr className="divider" />
              <div className="entry" onClick={backupBusy ? undefined : backupNow}>
                <div className="grow"><span>{backupBusy === 'backup' ? t('backup.backingUp') : t('backup.now')}</span></div>
                <span className="muted">↑</span>
              </div>
              <hr className="divider" />
              <div className="entry" onClick={backupBusy ? undefined : restore}>
                <div className="grow"><span>{backupBusy === 'restore' ? t('backup.restoring') : t('backup.restore')}</span></div>
                <span className="muted">↓</span>
              </div>
              <hr className="divider" />
              <label className="row between" style={{ padding: '14px 16px', cursor: 'pointer' }}>
                <span>{t('backup.auto')}</span>
                <input type="checkbox" checked={auto.enabled}
                  onChange={(e) => toggleAuto(e.target.checked)}
                  style={{ accentColor: 'var(--brass)', width: 20, height: 20 }} />
              </label>
              {auto.enabled && (
                <div className="row" style={{ gap: 8, padding: '0 16px 14px' }}>
                  {[['backup.interval.daily', 24], ['backup.interval.weekly', 168]].map(([k, h]) => (
                    <button key={h} type="button"
                      className={`chip ${auto.hours === h ? 'active' : ''}`}
                      onClick={() => pickInterval(h as number)}>{t(k as string)}</button>
                  ))}
                </div>
              )}
            </>
          )}
        </Section>
        <p className="muted" style={{ margin: '-4px 4px 0', fontSize: 12 }}>{t('backup.note')}</p>

        <Section title={t('backup.local')}>
          <div className="entry" onClick={backupBusy ? undefined : exportLocal}>
            <div className="grow"><span>{backupBusy === 'export' ? '…' : t('backup.export')}</span></div>
            <span className="muted">⤓</span>
          </div>
          <hr className="divider" />
          <div className="entry" onClick={backupBusy ? undefined : importLocal}>
            <div className="grow"><span>{backupBusy === 'import' ? '…' : t('backup.import')}</span></div>
            <span className="muted">⤒</span>
          </div>
        </Section>

        <Section title={t('settings.sec.organize')}>
          <div className="entry" onClick={onManageGroups}>
            <div className="grow"><span>{t('groups.manage')}</span></div>
            <span className="muted">›</span>
          </div>
        </Section>

        <Section title={t('settings.sec.language')}>
          {LANGS.map((l, i) => (
            <Choice key={l} label={t(`lang.${l}`)} on={lang === l} first={i === 0} onClick={() => setLang(l)} />
          ))}
        </Section>
      </div>
    </>
  );
}
