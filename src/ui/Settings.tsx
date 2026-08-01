import { useEffect, useRef, useState } from 'react';
import { Preferences } from '@capacitor/preferences';
import { VaultService } from '../services/VaultService';
import { ClipboardSvc } from '../services/clipboard';
import type { BackupState } from '../services/localBackup';
import { useT } from '../i18n/i18n';
import { LANGS } from '../i18n/strings';
import { Setup } from '../services/setup';
import { Icon, Switch, IconName } from './kit';
import { useBack } from './useBack';
import { parseImportCsv } from '../services/importCsv';
import { parseImportXml, looksLikePocketXml } from '../services/importXml';
import { looksLikeEncryptedSpass } from '../services/importCsv';
import { buildExportCsv } from '../services/exportCsv';
import { importSpass, SpassError } from '../services/importSpass';
import { LocalBackup } from '../services/localBackup';
import { SyncService } from '../services/sync';
import { VaultRepository } from '../services/VaultRepository';
import { PasskeyRepository } from '../services/passkeyRepository';

export const PREF_AUTOLOCK_MS = 'vault.autoLockMs';

type SheetKind = null | 'autolock' | 'clipboard' | 'language';

export function Settings({ onMsg, onManageGroups, onManagePasskeys, onChangePw, onDiagnostics }: {
  onMsg: (m: string) => void; onManageGroups: () => void; onManagePasskeys: () => void; onChangePw: () => void; onDiagnostics: () => void;
}) {
  const { t, lang, setLang } = useT();
  const [hasBio, setHasBio] = useState(false);
  const [autoLock, setAutoLock] = useState(90_000);
  const [clip, setClip] = useState(ClipboardSvc.getClearMs());
  const [busy, setBusy] = useState(false);
  const [lastBackup, setLastBackup] = useState<number | null>(null);
  const [autofill, setAutofill] = useState<{ supported: boolean; enabled: boolean }>({ supported: false, enabled: false });
  const [backupBusy, setBackupBusy] = useState<'' | 'backup' | 'restore' | 'export' | 'import' | 'exportcsv'>('');
  const [auto, setAuto] = useState<{ enabled: boolean; hours: number }>({ enabled: false, hours: 24 });
  const [bstate, setBstate] = useState<BackupState | null>(null);
  const [hasRec, setHasRec] = useState(false);
  const [recShown, setRecShown] = useState<string | null>(null);
  const [groupCount, setGroupCount] = useState(0);
  const [passkeyCount, setPasskeyCount] = useState(0);
  const [sheet, setSheet] = useState<SheetKind>(null);
  const [syncAuto, setSyncAuto] = useState(false);
  const [localAuto, setLocalAuto] = useState<{ configured: boolean; lastAuto: number }>({ configured: false, lastAuto: 0 });

  const AUTOLOCK_OPTIONS = [
    { key: 'opt.sec30', ms: 30_000 }, { key: 'opt.min1', ms: 60_000 },
    { key: 'opt.min2', ms: 120_000 }, { key: 'opt.min5', ms: 300_000 },
  ];
  const CLIPBOARD_OPTIONS = [
    { key: 'opt.off', ms: 0 }, { key: 'opt.sec15', ms: 15_000 },
    { key: 'opt.sec30', ms: 30_000 }, { key: 'opt.sec60', ms: 60_000 },
  ];

  useEffect(() => {
    (async () => {
      setHasBio(await VaultService.hasBiometric());
      const v = (await Preferences.get({ key: PREF_AUTOLOCK_MS })).value;
      if (v) setAutoLock(Number(v));
      setLastBackup(await VaultService.lastBackup());
      setAutofill(await Setup.autofillStatus().catch(() => ({ supported: false, enabled: false })));
      setAuto(await VaultService.getAutoBackup());
      setBstate(await VaultService.getBackupState());
      setHasRec(await VaultService.hasRecoveryKey());
      setGroupCount((await VaultRepository.listGroups()).length);
      try { setPasskeyCount(await PasskeyRepository.count()); } catch { /* web dev / tabel belum ada */ }
      setSyncAuto(await SyncService.isAuto());
      try { setLocalAuto(await LocalBackup.autoStatus()); } catch { /* web dev */ }
    })();
  }, []);

  // Back perangkat: tutup lapisan dalam Settings dulu (sheet → panel kunci pemulihan).
  useBack(() => {
    if (sheet) { setSheet(null); return true; }
    if (recShown) { setRecShown(null); return true; }
    return false; // Dashboard: tab settings → tab vault
  });

  async function createRecovery() {
    setBusy(true);
    try { const key = await VaultService.createRecoveryKey(); setRecShown(key); setHasRec(true); }
    catch { onMsg(t('recovery.fail')); }
    finally { setBusy(false); }
  }
  async function copyRecovery() {
    if (recShown) { await ClipboardSvc.copy(recShown, { secret: true }); onMsg(t('recovery.copied')); }
  }

  const csvInput = useRef<HTMLInputElement>(null);
  async function onCsvPicked(ev: React.ChangeEvent<HTMLInputElement>) {
    const file = ev.target.files?.[0];
    ev.target.value = '';
    if (!file) return;
    setBusy(true);
    try {
      const text = await file.text();
      // .spass Samsung Pass TERENKRIPSI (kunci ada di Samsung Account+Knox,
      // bukan di berkas) — mustahil dibaca app mana pun di luar Samsung.
      // Beri arahan yang benar alih-alih gagal senyap sebagai "CSV rusak".
      if (looksLikeEncryptedSpass(text, file.name)) { await importSpassText(text); return; }
      if (looksLikePocketXml(text)) { await importXmlText(text); return; }
      const { items, format, skipped } = parseImportCsv(text);
      if (items.length === 0) { onMsg(t('import.none')); return; }
      if (!confirm(t('import.confirm', { n: items.length, format }))) return;
      const groups = await VaultRepository.listGroups();
      const gname = t('import.groupName');
      const group = groups.find((g) => g.title === gname) ?? await VaultRepository.createGroup(gname);
      for (const it of items) {
        const fields: Array<{ label: string; value: string; secret: boolean; kind?: 'text' | 'totp' }> = [];
        if (it.username) fields.push({ label: t('editor.f.username'), value: it.username, secret: false });
        if (it.password) fields.push({ label: t('editor.f.password'), value: it.password, secret: true });
        if (it.totp) fields.push({ label: 'TOTP', value: it.totp, secret: true, kind: 'totp' });
        await VaultRepository.saveEntry({ groupId: group.id, title: it.title, domain: it.domain, notes: it.notes, fields });
      }
      onMsg(t('import.done', { n: items.length, skipped }));
      alert(t('import.deleteReminder'));
    } catch { onMsg(t('import.fail')); }
    finally { setBusy(false); }
  }

  /**
   * Impor Samsung Pass (.spass). Password ekspor diminta di sini dan HANYA
   * dipakai untuk PBKDF2 lokal — tidak disimpan, tidak dikirim ke mana pun.
   */
  async function importSpassText(text: string) {
    const pw = prompt(t('spass.askPassword'));
    if (!pw) return;
    onMsg(t('spass.working'));
    try {
      const { items, skipped } = await importSpass(text, pw);
      if (!confirm(t('import.confirm', { n: items.length, format: 'Samsung Pass' }))) return;
      const groups = await VaultRepository.listGroups();
      const gname = t('spass.groupName');
      const group = groups.find((g) => g.title === gname) ?? await VaultRepository.createGroup(gname);
      for (const it of items) {
        const fields: Array<{ label: string; value: string; secret: boolean; kind?: 'text' | 'totp' }> = [];
        if (it.username) fields.push({ label: t('editor.f.username'), value: it.username, secret: false });
        if (it.password) fields.push({ label: t('editor.f.password'), value: it.password, secret: true });
        if (it.totp) fields.push({ label: 'TOTP', value: it.totp, secret: true, kind: 'totp' });
        await VaultRepository.saveEntry({
          groupId: group.id, title: it.title, domain: it.domain,
          packageName: it.packageName, // entri aplikasi Samsung → autofill in-app
          notes: it.notes, fields,
        });
      }
      onMsg(t('import.done', { n: items.length, skipped }));
      alert(t('import.deleteReminder'));
    } catch (e) {
      const code = e instanceof SpassError ? e.code : '';
      onMsg(code === 'bad_password' ? t('spass.badPassword')
        : code === 'empty' ? t('spass.unknownLayout')
        : t('import.fail'));
    }
  }

  /** Impor XML gaya Pocket/eWallet/Handy Safe — grup & field kustom asli dipertahankan. */
  async function importXmlText(text: string) {
    const { groups: parsed, totalEntries, skipped } = parseImportXml(text);
    if (totalEntries === 0) { onMsg(t('import.none')); return; }
    if (!confirm(t('import.confirm', { n: totalEntries, format: 'xml' }))) return;
    const existing = await VaultRepository.listGroups();
    const byTitle = new Map(existing.map((g) => [g.title, g] as const));
    for (const g of parsed) {
      let group = byTitle.get(g.title);
      if (!group) { group = await VaultRepository.createGroup(g.title); byTitle.set(g.title, group); }
      for (const e of g.entries) {
        await VaultRepository.saveEntry({
          groupId: group.id, title: e.title, domain: e.domain, notes: e.notes,
          fields: e.fields.map((f) => ({ label: f.label, value: f.value, secret: f.secret })),
        });
      }
    }
    onMsg(t('import.done', { n: totalEntries, skipped }));
    alert(t('import.deleteReminder'));
  }

  async function toggleSync(on: boolean) {
    // Sinkron menulis ke folder SAF yang sama dengan backup otomatis. Tanpa folder,
    // tidak ada tempat menaruh berkas sinkron — cegah di sini, bukan gagal senyap.
    if (on && !localAuto.configured) { onMsg(t('sync.needFolder')); return; }
    setSyncAuto(on);
    await SyncService.setAuto(on);
    if (on && !auto.enabled) await toggleAuto(true); // sinkron butuh jadwal push latar
  }
  async function pickLocalFolder() {
    VaultService.expectSystemPicker(); // pemilih folder SAF = background sesaat
    try { setLocalAuto(await LocalBackup.pickAutoFolder()); onMsg(t('lbk.enabled')); }
    catch (e) { if (!String((e as Error)?.message).includes('cancelled')) onMsg(t('backup.fail')); }
  }
  async function disableLocalFolder() {
    await LocalBackup.disableAutoFolder();
    setLocalAuto({ configured: false, lastAuto: 0 });
    // Sinkron & jadwal menulis KE folder itu. Tanpa folder, keduanya tak punya
    // tujuan — dan yang berbahaya: pref-nya tetap '1' sementara toggle-nya hilang
    // dari UI (render digerbangi localAuto.configured), sehingga pengguna TIDAK
    // BISA mematikannya. Bila nanti memilih folder lain, vault akan tertulis ke
    // sana tanpa diminta. Matikan eksplisit di sini.
    await SyncService.setAuto(false); setSyncAuto(false);
    await VaultService.setAutoBackup(false, auto.hours);
    setAuto((a) => ({ ...a, enabled: false }));
    await refreshBackupState();
  }

  async function refreshBackupState() {
    try { setBstate(await VaultService.getBackupState()); setLastBackup(await VaultService.lastBackup()); } catch { /* noop */ }
  }
  async function toggleAuto(on: boolean) {
    setAuto((a) => ({ ...a, enabled: on }));
    try { await VaultService.setAutoBackup(on, auto.hours); await refreshBackupState(); }
    catch { onMsg(t('backup.fail')); setAuto((a) => ({ ...a, enabled: !on })); }
  }
  async function pickInterval(hours: number) {
    setAuto((a) => ({ ...a, hours }));
    if (auto.enabled) await VaultService.setAutoBackup(true, hours);
  }
  /** Ekspor CSV polos — untuk pindah ke pengelola lain. Diberi peringatan tegas. */
  async function exportCsvPlain() {
    if (!confirm(t('export.csvWarn'))) return;
    setBackupBusy('exportcsv');
    try {
      const { csv, count } = await buildExportCsv();
      const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `strongbox-export-${new Date().toISOString().slice(0, 10)}.csv`;
      VaultService.expectSystemPicker(); // dialog simpan/berbagi = background sesaat
      a.click();
      setTimeout(() => URL.revokeObjectURL(url), 10_000);
      onMsg(t('export.csvDone', { n: count }));
      alert(t('export.csvReminder'));
    } catch { onMsg(t('backup.fail')); }
    finally { setBackupBusy(''); }
  }

  async function exportLocal() {
    setBackupBusy('export');
    VaultService.expectSystemPicker(); // dialog simpan-berkas = background sesaat
    try { await VaultService.exportLocal(); onMsg(t('backup.exported')); }
    catch { onMsg(t('backup.fail')); }
    finally { setBackupBusy(''); }
  }
  async function importLocal() {
    if (!confirm(t('backup.importConfirm'))) return;
    setBackupBusy('import');
    VaultService.expectSystemPicker(); // dialog pilih-berkas = background sesaat
    try { await VaultService.importLocal(); onMsg(t('backup.imported')); }
    catch { onMsg(t('backup.fail')); setBackupBusy(''); }
  }
  async function backupNow() {
    setBackupBusy('backup');
    try { const r = await VaultService.backupNow(); setLastBackup(r.time); onMsg(t('backup.done')); }
    catch { onMsg(t('backup.fail')); }
    finally { setBackupBusy(''); await refreshBackupState(); }
  }
  async function restore() {
    if (!confirm(t('backup.restoreConfirm'))) return;
    setBackupBusy('restore');
    try { await VaultService.restoreFromSync(); onMsg(t('backup.restored')); }
    catch { onMsg(t('backup.fail')); setBackupBusy(''); }
  }
  async function toggleBio(on: boolean) {
    setBusy(true);
    try {
      if (on) { await VaultService.enableBiometric(); setHasBio(true); onMsg(t('settings.bio.on')); }
      else { await VaultService.disableBiometric(); setHasBio(false); onMsg(t('settings.bio.off')); }
    } catch { onMsg(t('settings.bio.fail')); }
    finally { setBusy(false); }
  }
  async function pickAutoLock(ms: number) {
    setAutoLock(ms); VaultService.setAutoLockMs(ms);
    await Preferences.set({ key: PREF_AUTOLOCK_MS, value: String(ms) });
  }
  async function pickClip(ms: number) { setClip(ms); await ClipboardSvc.setClearMs(ms); }

  const Section = ({ title, children }: { title: string; children: React.ReactNode }) => (
    <div className="stack" style={{ gap: 0 }}>
      <span className="section-label">{title}</span>
      <div className="panel">{children}</div>
    </div>
  );
  const Tile = ({ icon }: { icon: IconName }) => (
    <div className="avatar" style={{ width: 38, height: 38, borderRadius: 11 }}><Icon name={icon} size={18} /></div>
  );
  const ValueRow = ({ label, value, onClick, first }: { label: string; value: string; onClick: () => void; first?: boolean }) => (
    <div>
      {!first && <hr className="divider" />}
      <div className="entry" onClick={onClick}>
        <div className="grow"><span>{label}</span></div>
        <span className="value-chip">{value}</span>
        <span className="chev"><Icon name="next" size={18} /></span>
      </div>
    </div>
  );

  const autoLockLabel = t(AUTOLOCK_OPTIONS.find((o) => o.ms === autoLock)?.key ?? 'opt.min1');
  const clipLabel = t(CLIPBOARD_OPTIONS.find((o) => o.ms === clip)?.key ?? 'opt.sec30');

  return (
    <>
      <header className="topbar">
        <div className="brand" style={{ padding: '0 4px' }}>
          <span className="eyebrow">{t('tab.toolsEyebrow')}</span>
          <h2 style={{ fontSize: 24 }}>{t('settings.title')}</h2>
        </div>
      </header>

      <div className="stack pad" style={{ paddingTop: 4 }}>
        {/* ── KEAMANAN ── */}
        <Section title={t('settings.sec.security')}>
          <div className="entry" style={{ cursor: 'default' }}>
            <Tile icon="fingerprint" />
            <div className="grow"><span>{t('settings.bio')}</span></div>
            <Switch on={hasBio} disabled={busy} onChange={(v) => toggleBio(v)} />
          </div>
          {autofill.supported && (
            <>
              <hr className="divider" />
              {/* Aktivasi isi-otomatis SATU KETUKAN via dialog sistem — pengganti
                  instruksi "buka Setelan → Kata sandi & akun → …" yang jalurnya
                  berbeda-beda antar merek perangkat dan menyulitkan orang awam. */}
              <div className="entry" onClick={autofill.enabled ? undefined : () => {
                VaultService.expectSystemPicker(); // dialog sistem autofill
                void Setup.requestAutofill()
                  .then((r) => { setAutofill((a) => ({ ...a, enabled: r.enabled })); if (r.enabled) onMsg(t('setup.autofill.on')); })
                  .catch(() => {});
              }}>
                <div className="grow">
                  <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{t('setup.autofill.row')}</div>
                  <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                    {autofill.enabled ? t('setup.autofill.onSub') : t('setup.autofill.offSub')}
                  </div>
                </div>
                {autofill.enabled
                  ? <span style={{ color: 'var(--brass)', display: 'inline-flex' }}><Icon name="check" size={18} /></span>
                  : <span className="chev"><Icon name="next" size={18} /></span>}
              </div>
            </>
          )}
          <hr className="divider" />
          <div className="entry" onClick={onChangePw}>
            <Tile icon="lock" />
            <div className="grow">
              <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{t('settings.changePw')}</div>
              <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('settings.changePwSub')}</div>
            </div>
            <span className="chev"><Icon name="next" size={18} /></span>
          </div>
          <hr className="divider" />
          <div className="entry" onClick={onManagePasskeys}>
            <Tile icon="key" />
            <div className="grow">
              <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{t('passkeys.manage')}</div>
              <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('passkeys.manageSub', { n: passkeyCount })}</div>
            </div>
            <span className="chev"><Icon name="next" size={18} /></span>
          </div>
          <hr className="divider" />
          <div className="entry" onClick={onDiagnostics}>
            <Tile icon="search" />
            <div className="grow">
              <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{t('diag.title')}</div>
              <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('diag.settingsSub')}</div>
            </div>
            <span className="chev"><Icon name="next" size={18} /></span>
          </div>
          <hr className="divider" />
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
              <Tile icon="key" />
              <div className="grow">
                <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{hasRec ? t('recovery.regen') : t('recovery.create')}</div>
                <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{hasRec ? t('recovery.active') : t('recovery.none')}</div>
              </div>
              <span className="chev">{busy ? '…' : <Icon name="next" size={18} />}</span>
            </div>
          )}
        </Section>

        {/* ── BACKUP & DATA ── */}
        <Section title={t('settings.sec.backupData')}>
          {/* Folder cadangan = fondasi backup otomatis DAN sinkron antar-perangkat.
              Taruh folder ini di dalam app cloud pilihan Anda (Drive/Dropbox/OneDrive)
              bila ingin perangkat lain ikut memperbarui — app ini tak butuh akun. */}
          {localAuto.configured ? (
            <div className="row between" style={{ padding: '12px 16px', gap: 10 }}>
              <Tile icon="refresh" />
              <div className="grow">
                <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{t('lbk.title')}</div>
                <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                  {localAuto.lastAuto ? t('lbk.last', { when: new Date(localAuto.lastAuto).toLocaleString() }) : t('lbk.on')}
                </div>
                {bstate && (
                  <div className="entry-sub" style={{ color: bstate.lastStatus === 'fail' ? 'var(--alert)' : undefined }}>
                    {bstate.running ? t('backup.state.running')
                      : `${t('backup.auto')}: ${bstate.scheduled ? t('backup.state.scheduled') : t('backup.state.off')}`}
                  </div>
                )}
              </div>
              <button className="btn btn-ghost" style={{ minHeight: 40, padding: '0 14px' }}
                onClick={disableLocalFolder}>{t('lbk.off')}</button>
            </div>
          ) : (
            <div className="entry" onClick={pickLocalFolder}>
              <Tile icon="refresh" />
              <div className="grow">
                <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{t('lbk.title')}</div>
                <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('lbk.sub')}</div>
              </div>
              <span className="chev"><Icon name="next" size={18} /></span>
            </div>
          )}
          {localAuto.configured && (
            <>
              <hr className="divider" />
              <div className="row between" style={{ padding: '12px 16px', gap: 10 }}>
                <div className="grow">
                  <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{t('sync.title')}</div>
                  <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('sync.sub')}</div>
                  <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                    {lastBackup ? t('backup.last', { when: new Date(lastBackup).toLocaleString() }) : t('backup.never')}
                  </div>
                </div>
                <Switch on={syncAuto} onChange={(v) => toggleSync(v)} />
              </div>
              {syncAuto && (
                <>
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
                </>
              )}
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
          <hr className="divider" />
          <div className="entry" onClick={backupBusy ? undefined : exportLocal}>
            <div className="grow">
              <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{backupBusy === 'export' ? '…' : t('backup.export')}</div>
              <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('backup.exportSub')}</div>
            </div>
            <span className="chev"><Icon name="next" size={18} /></span>
          </div>
          <hr className="divider" />
          <div className="entry" onClick={backupBusy ? undefined : importLocal}>
            <div className="grow">
              <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{backupBusy === 'import' ? '…' : t('backup.import')}</div>
              <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('backup.importSub')}</div>
            </div>
            <span className="chev"><Icon name="next" size={18} /></span>
          </div>
          <hr className="divider" />
          <div className="entry" onClick={backupBusy ? undefined : exportCsvPlain}>
            <div className="grow">
              <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>
                {backupBusy === 'exportcsv' ? '…' : t('export.csv')}
              </div>
              <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('export.csvSub')}</div>
            </div>
            <span className="chev"><Icon name="next" size={18} /></span>
          </div>
          <hr className="divider" />
          <div className="entry" onClick={busy ? undefined : () => { VaultService.expectSystemPicker(); csvInput.current?.click(); }}>
            <div className="grow">
              <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>{t('import.csv')}</div>
              <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('import.csvSub')}</div>
            </div>
            <span className="chev">{busy ? '…' : <Icon name="next" size={18} />}</span>
          </div>
          <input ref={csvInput} type="file"
            /* `.spass` WAJIB ada di sini — tanpa itu berkas Samsung Pass ter-grey-out
               di pemilih berkas dan fitur impornya mustahil dijangkau (T-030).
               `application/octet-stream` disertakan karena Android sering tak
               mengenali MIME `.spass` dan hanya mencocokkan lewat MIME. */
            accept=".csv,text/csv,.xml,application/xml,text/xml,.xhtml,application/xhtml+xml,.spass,application/octet-stream,text/plain"
            style={{ display: 'none' }} onChange={onCsvPicked} />
        </Section>
        <p className="muted" style={{ margin: '-8px 4px 0', fontSize: 12 }}>{t('backup.note')}</p>

        {/* ── PREFERENSI ── */}
        <Section title={t('settings.sec.preferences')}>
          <ValueRow first label={t('settings.autolockRow')} value={autoLockLabel} onClick={() => setSheet('autolock')} />
          <ValueRow label={t('settings.clipboardRow')} value={clipLabel} onClick={() => setSheet('clipboard')} />
          <ValueRow label={t('settings.languageRow')} value={t(`lang.${lang}`)} onClick={() => setSheet('language')} />
          <ValueRow label={t('groups.manage')} value={t('settings.groupsCount', { n: groupCount })} onClick={onManageGroups} />
        </Section>
      </div>

      {/* ── sheet pemilih preferensi ── */}
      {sheet && (
        <>
          <div className="sheet-backdrop" onClick={() => setSheet(null)} />
          <div className="sheet">
            <div className="pad" style={{ paddingBottom: 8 }}>
              <span className="section-label" style={{ padding: 0 }}>
                {sheet === 'autolock' ? t('settings.autolockRow') : sheet === 'clipboard' ? t('settings.clipboardRow') : t('settings.languageRow')}
              </span>
            </div>
            {sheet === 'language'
              ? LANGS.map((l, i) => (
                  <div key={l}>
                    {i > 0 && <hr className="divider" />}
                    <div className="entry" onClick={() => { void setLang(l); setSheet(null); }}>
                      <div className="grow"><span>{t(`lang.${l}`)}</span></div>
                      {lang === l && <span style={{ color: 'var(--brass)', display: 'inline-flex' }}><Icon name="check" size={18} /></span>}
                    </div>
                  </div>
                ))
              : (sheet === 'autolock' ? AUTOLOCK_OPTIONS : CLIPBOARD_OPTIONS).map((o, i) => {
                  const on = sheet === 'autolock' ? autoLock === o.ms : clip === o.ms;
                  return (
                    <div key={o.ms}>
                      {i > 0 && <hr className="divider" />}
                      <div className="entry" onClick={() => {
                        if (sheet === 'autolock') void pickAutoLock(o.ms); else void pickClip(o.ms);
                        setSheet(null);
                      }}>
                        <div className="grow"><span>{t(o.key)}</span></div>
                        {on && <span style={{ color: 'var(--brass)', display: 'inline-flex' }}><Icon name="check" size={18} /></span>}
                      </div>
                    </div>
                  );
                })}
          </div>
        </>
      )}
    </>
  );
}
