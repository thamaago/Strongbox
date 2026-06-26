import { useEffect, useMemo, useState } from 'react';
import { ClipboardSvc } from '../services/clipboard';
import {
  GenOptions, defaultOptions, generatePassword, entropyBits, strengthKey,
} from '../services/passwordGenerator';
import { useT } from '../i18n/i18n';

export function GeneratorScreen({ onBack, onCopy }: { onBack: () => void; onCopy: (m: string) => void }) {
  const { t } = useT();
  const [opts, setOpts] = useState<GenOptions>(defaultOptions);
  const [value, setValue] = useState('');

  const regen = () => setValue(generatePassword(opts));
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { regen(); }, [opts]);

  const bits = useMemo(() => entropyBits(opts), [opts]);
  const label = t(`gen.strength.${strengthKey(bits)}`);
  const pct = Math.min(100, Math.round((bits / 128) * 100));
  const barColor = bits < 50 ? 'var(--alert)' : bits < 75 ? 'var(--brass)' : 'var(--good)';

  const set = (k: keyof GenOptions, v: boolean | number) => setOpts((o) => ({ ...o, [k]: v }));
  const toggles: Array<[keyof GenOptions, string]> = [
    ['lowercase', t('gen.opt.lower')],
    ['uppercase', t('gen.opt.upper')],
    ['digits', t('gen.opt.digits')],
    ['symbols', t('gen.opt.symbols')],
    ['avoidAmbiguous', t('gen.opt.ambiguous')],
  ];

  async function copy() {
    await ClipboardSvc.copy(value, { secret: true });
    onCopy(t('gen.copied'));
  }

  return (
    <>
      <div className="topbar between">
        <button className="icon-btn" onClick={onBack}>‹</button>
        <h2>{t('gen.title')}</h2>
        <span style={{ width: 40 }} />
      </div>

      <div className="stack pad" style={{ paddingTop: 4 }}>
        <div className="panel stack" style={{ padding: 18, gap: 14 }}>
          <div className="cred" style={{ fontSize: 18, minHeight: 28 }}>{value}</div>
          <div className="stack" style={{ gap: 8 }}>
            <div className="bar"><span style={{ width: `${pct}%`, background: barColor }} /></div>
            <div className="row between">
              <span className="entry-sub">{t('gen.entropy', { label, bits })}</span>
              <div className="row" style={{ gap: 8 }}>
                <button className="icon-btn" title={t('gen.tip.regen')} onClick={regen}>↻</button>
                <button className="icon-btn" title={t('editor.copy')} onClick={copy}>⧉</button>
              </div>
            </div>
          </div>
        </div>

        <div className="field">
          <label>{t('gen.length', { n: opts.length })}</label>
          <input type="range" min={8} max={64} value={opts.length}
            onChange={(e) => set('length', Number(e.target.value))} style={{ accentColor: 'var(--brass)' }} />
        </div>

        <div className="panel">
          {toggles.map(([k, lbl], i) => (
            <div key={k}>
              {i > 0 && <hr className="divider" />}
              <label className="row between" style={{ padding: '14px 16px', cursor: 'pointer' }}>
                <span>{lbl}</span>
                <input type="checkbox" checked={opts[k] as boolean}
                  onChange={(e) => set(k, e.target.checked)} style={{ accentColor: 'var(--brass)', width: 20, height: 20 }} />
              </label>
            </div>
          ))}
        </div>

        <button className="btn btn-primary btn-block" onClick={copy} disabled={!value}>{t('gen.copy')}</button>
      </div>
    </>
  );
}
