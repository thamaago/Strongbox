import { useEffect, useRef, useState } from 'react';
import { Preferences } from '@capacitor/preferences';
import { VaultService } from '../services/VaultService';
import { ClipboardSvc } from '../services/clipboard';
import type { BackupState } from '../services/driveBackup';
import { useT } from '../i18n/i18n';
import type { Lang } from '../i18n/strings';
import { Header, IconButton, Icon, Switch, StrengthMeter } from './kit';
import { estimateStrength } from '../services/passwordStrength';
import { parseImportCsv } from '../services/importCsv';
import { VaultRepository } from '../services/VaultRepository';

export const PREF_AUTOLOCK_MS = 'vault.autoLockMs';

export function Settings({ onBack, onCopyMsg, onManageGroups, onOpenAudit }: { onBack: () => void; onCopyMsg: (m: string) => void; onManageGroups: () => void; onOpenAudit: () => void }) {
  const { t, lang, setLang } = useT();
  const [hasBio, setHasBio] = useState(false);
  const [autoLock, setAutoLock] = useState(90_000);
  const [clip, setClip] = useState(ClipboardSvc.getClearMs());
  const [changing, setChanging] = useState(false);
  const [pw, setPw] = useState('');
  const [pw2, setPw2] = useState('');
  const pwStrength = estimateStrength(pw);
  const [busy, setBusy] = useState(false);
  const [drive, setDrive] = useState<{ signedIn: boolean; email: string }>({ signedIn: false, email: '' });
  const [lastBackup, setLastBackup] = useState<number | null>(null);
  const [backupBusy, setBackupBusy] = useState<'' | 'backup' | 'restore' | 'export' | 'import'>('');
  const [auto, setAuto] = useState<{ enabled: boolean; hours: number }>({ enabled: false, hours: 24 });
  const [bstate, setBstate] = useState<BackupState | null>(null);
  const [hasRec, setHasRec] = useState(false);
  const [recShown, setRecShown] = useState<string | null>(null);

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
      setHasRec(await VaultService.hasRecoveryKey());
    })();
  }, []);

  async function createRecovery() {
    setBusy(true);
    try { const key = await VaultService.createRecoveryKey(); setRecShown(key); setHasRec(true); }
    catch { onCopyMsg(t('recovery.fail')); }
    finally { setBusy(false); }
  }
  async function copyRecovery() {
    if (recShown) { await ClipboardSvc.copy(recShown, { secret: true }); onCopyMsg(t('recovery.copied')); }
  }

  const csvInput = useRef<HTMLInputElement>(null);
  async function onCsvPicked(ev: React.ChangeEvent<HTMLInputElement>) {
    const file = ev.target.files?.[0];
    ev.target.value = ''; // izinkan pilih file sama lagi
    if (!file) return;
    setBusy(true);
    try {
      const text = await file.text();
      const { items, format, skipped } = parseImportCsv(text);
      if (items.length === 0) { onCopyMsg(t('import.none')); return; }
      if (!confirm(t('import.confirm', { n: items.length, format }))) return;
      // grup tujuan: pakai "Impor CSV" bila ada, kalau tidak buat baru.
      const groups = await VaultRepository.listGroups();
      const gname = t('import.groupName');
      const group = groups.find((g) => g.title === gname) ?? await VaultRepository.createGroup(gname);
      for (const it of items) {
        const fields: Array<{ label: string; value: string; secret: boolean; kind?: 'text' | 'totp' }> = [];
        if (it.username) fields.push({ label: t('editor.f.username'), value: it.username, secret: false });
        if (it.password) fields.push({ label: t('editor.f.password'), value: it.password, secret: true });
        if (it.totp) fields.push({ label: 'TOTP', value: it.totp, secret: true, kind: 'totp' });
        await VaultRepository.saveEntry({
          groupId: group.id, title: it.title, domain: it.domain, notes: it.notes, fields,
        });
      }
      onCopyMsg(t('import.done', { n: items.length, skipped }));
      alert(t('import.deleteReminder'));
    } catch {
      onCopyMsg(t('import.fail'));
    } finally { setBusy(false); }
  }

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
    <div className="stack" style={{ gap: 0 }}>
      <span className="section-label">{title}</span>
      <div className="panel">{children}</div>
    </div>
  );
  const Choice = ({ label, on, onClick, first }: { label: string; on: boolean; onClick: () => void; first: boolean }) => (
    <div>
      {!first && <hr className="divider" />}
      <div className="entry" onClick={onClick}>
        <div className="grow"><span>{label}</span></div>
        {on && <span style={{ color: 'var(--brass)', display: 'inline-flex' }}><Icon name="check" size={18} /></span>}
      </div>
    </div>
  );

  return (
    <>
      <Header title={t('settings.title')} onBack={onBack} />

      <div className="stack pad" style={{ paddingTop: 4 }}>
        <Section title={t('settings.sec.login')}>
          <div className="row between" style={{ padding: '12px 16px' }}>
            <span>{t('settings.bio')}</span>
            <Switch on={hasBio} disabled={busy} onChange={(v) => toggleBio(v)} />
          </div>
          <hr className="divider" />
          <div className="entry" onClick={() => setChanging((c) => !c)}>
            <div className="grow"><span>{t('settings.changePw')}</span></div>
            <span className="muted" style={{ display: 'inline-flex' }}><Icon name={changing ? 'close' : 'next'} size={18} /></span>
          </div>
          {changing && (
            <div className="stack" style={{ gap: 10, padding: 16, paddingTop: 4 }}>
              <input className="input mono" type="password" placeholder={t('settings.newPw')}
                value={pw} onChange={(e) => setPw(e.target.value)} />
              {pw.length > 0 && (
                <StrengthMeter score={pwStrength.score}
                  label={t(`gen.strength.${pwStrength.key}`)}
                  hint={pwStrength.hintKey ? t(pwStrength.hintKey) : undefined} />
              )}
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

        <Section title={t('settings.sec.recovery')}>
          {recShown ? (
            <div className="stack" style={{ gap: 12, padding: 16 }}>
              <div className="cred" style={{ fontSize: 16, wordBreak: 'break-all' }}>{recShown}</div>
              <p className="muted" style={{ margin: 0, fontSize: 13 }}>{t('recovery.saveWarn')}</p>
              <div className="row" style={{ gap: 8 }}>
                <button className="btn btn-ghost grow" onClick={copyRecovery}>{t('recovery.copy')}</button>
                <button className="btn btn-primary grow" onClick={() => setRecShown(null)}>{t('recovery.done')}</button>
              </div>
            </div>
          ) : (
            <div className="entry" onClick={busy ? undefined : createRecovery}>
              <div className="avatar" style={{ width: 38, height: 38, borderRadius: 11 }}><Icon name="key" size={18} /></div>
              <div className="grow">
                <div className="entry-title">{hasRec ? t('recovery.regen') : t('recovery.create')}</div>
                <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{hasRec ? t('recovery.active') : t('recovery.none')}</div>
              </div>
              <span className="chev">{busy ? '…' : <Icon name="next" size={18} />}</span>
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
              <span className="chev">{backupBusy === 'backup' ? '…' : <Icon name="next" size={18} />}</span>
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
                <IconButton icon="logout" label={t('backup.signOut')} onClick={driveSignOut} />
              </div>
              <hr className="divider" />
              <div className="entry" onClick={backupBusy ? undefined : backupNow}>
                <div className="grow"><span>{backupBusy === 'backup' ? t('backup.backingUp') : t('backup.now')}</span></div>
                <span className="chev"><Icon name="next" size={18} /></span>
              </div>
              <hr className="divider" />
              <div className="entry" onClick={backupBusy ? undefined : restore}>
                <div className="grow"><span>{backupBusy === 'restore' ? t('backup.restoring') : t('backup.restore')}</span></div>
                <span className="chev"><Icon name="next" size={18} /></span>
              </div>
              <hr className="divider" />
              <div className="row between" style={{ padding: '12px 16px' }}>
                <span>{t('backup.auto')}</span>
                <Switch on={auto.enabled} onChange={(v) => toggleAuto(v)} />
              </div>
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
            <span className="chev"><Icon name="next" size={18} /></span>
          </div>
          <hr className="divider" />
          <div className="entry" onClick={backupBusy ? undefined : importLocal}>
            <div className="grow"><span>{backupBusy === 'import' ? '…' : t('backup.import')}</span></div>
            <span className="chev"><Icon name="next" size={18} /></span>
          </div>
          <hr className="divider" />
          <div className="entry" onClick={busy ? undefined : () => csvInput.current?.click()}>
            <div className="grow">
              <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{t('import.csv')}</div>
              <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('import.csvSub')}</div>
            </div>
            <span className="chev">{busy ? '…' : <Icon name="next" size={18} />}</span>
          </div>
          <input ref={csvInput} type="file" accept=".csv,text/csv,text/plain"
            style={{ display: 'none' }} onChange={onCsvPicked} />
        </Section>

        <Section title={t('settings.sec.security')}>
          <div className="entry" onClick={onOpenAudit}>
            <div className="avatar" style={{ width: 38, height: 38, borderRadius: 11 }}><Icon name="shield" size={18} /></div>
            <div className="grow">
              <div className="entry-title">{t('audit.title')}</div>
              <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('settings.auditSub')}</div>
            </div>
            <span className="chev"><Icon name="next" size={18} /></span>
          </div>
        </Section>

        <Section title={t('settings.sec.organize')}>
          <div className="entry" onClick={onManageGroups}>
            <div className="grow"><span>{t('groups.manage')}</span></div>
            <span className="chev"><Icon name="next" size={18} /></span>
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
