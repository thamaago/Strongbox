import { useEffect, useState } from 'react';
import { Diagnostics } from '../services/diagnostics';
import { Setup } from '../services/setup';
import { ClipboardSvc } from '../services/clipboard';
import { useT } from '../i18n/i18n';
import { Header, Icon, Empty } from './kit';

/**
 * DiagnosticsScreen — melacak masalah autofill ("dropdown tak muncul") dari
 * dalam aplikasi, tanpa adb. Pengguna bisa: aktifkan pencatatan, reproduksi
 * masalah, lalu SALIN / BAGIKAN log untuk dianalisa.
 *
 * Aman: log hanya metadata (tak ada username/password/isi field), jadi walau
 * mudah disalin/dibagikan, tak ada rahasia yang bisa bocor.
 */
export function DiagnosticsScreen({ onBack, onMsg }: { onBack: () => void; onMsg: (m: string) => void }) {
  const { t } = useT();
  const [enabled, setEnabled] = useState(false);
  const [text, setText] = useState('');
  const [afEnabled, setAfEnabled] = useState<boolean | null>(null);

  async function refresh() {
    const st = await Diagnostics.getState();
    setEnabled(st.enabled);
    setText(st.hasLog ? (await Diagnostics.read()).text : '');
    try { setAfEnabled((await Setup.autofillStatus()).enabled); } catch { setAfEnabled(null); }
  }
  useEffect(() => { void refresh(); }, []);

  async function toggle() {
    if (enabled) { await Diagnostics.disable(); onMsg(t('diag.stopped')); }
    else { await Diagnostics.enable(); onMsg(t('diag.started')); }
    await refresh();
  }
  async function copy() {
    if (!text) return;
    await ClipboardSvc.copy(text); // metadata (non-rahasia) → tanpa auto-hapus
    onMsg(t('diag.copied'));
  }
  async function clear() { await Diagnostics.clear(); await refresh(); onMsg(t('diag.cleared')); }

  return (
    <>
      <Header title={t('diag.title')} onBack={onBack} />
      <div className="stack pad" style={{ paddingTop: 4 }}>
        <p className="muted" style={{ fontSize: 13, lineHeight: 1.5 }}>{t('diag.intro')}</p>

        {afEnabled === false && (
          <button className="btn" onClick={() => { void Setup.requestAutofill().then(refresh); }}>
            <Icon name="shield" size={16} /> {t('diag.enableAutofill')}
          </button>
        )}

        <div className="row" style={{ gap: 8 }}>
          <button className={enabled ? 'btn btn-danger' : 'btn btn-primary'} onClick={() => void toggle()}>
            {enabled ? t('diag.stop') : t('diag.start')}
          </button>
          <button className="btn" disabled={!text} onClick={() => void copy()}>
            <Icon name="copy" size={16} /> {t('diag.copy')}
          </button>
          <button className="btn" disabled={!text} onClick={() => void clear()}>{t('diag.clear')}</button>
        </div>

        {enabled && (
          <p className="muted" style={{ fontSize: 12 }}>{t('diag.reproduce')}</p>
        )}

        {text ? (
          <pre style={{
            whiteSpace: 'pre-wrap', wordBreak: 'break-word', fontSize: 11.5,
            fontFamily: 'var(--mono, monospace)', background: 'var(--surface-2, #0002)',
            padding: 10, borderRadius: 8, maxHeight: '46vh', overflow: 'auto', margin: 0,
          }}>{text}</pre>
        ) : (
          <Empty icon="search" title={enabled ? t('diag.emptyOn') : t('diag.emptyOff')} />
        )}
      </div>
    </>
  );
}
