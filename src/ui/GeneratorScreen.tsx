import { useEffect, useMemo, useState } from 'react';
import { ClipboardSvc } from '../services/clipboard';
import {
  GenOptions, defaultOptions, generatePassword, entropyBits, strengthKey,
} from '../services/passwordGenerator';
import { useT } from '../i18n/i18n';
import { Header, IconButton, Switch } from './kit';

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
      <Header title={t('gen.title')} onBack={onBack} />

      <div className="stack pad" style={{ paddingTop: 4 }}>
        <div className="panel stack" style={{ padding: 18, gap: 14 }}>
          <div className="cred" style={{ fontSize: 18, minHeight: 28 }}>{value}</div>
          <div className="stack" style={{ gap: 10 }}>
            <div className="bar"><span style={{ width: `${pct}%`, background: barColor }} /></div>
            <div className="row between">
              <span className="entry-sub" style={{ fontFamily: 'var(--body)' }}>{t('gen.entropy', { label, bits })}</span>
              <div className="row" style={{ gap: 2 }}>
                <IconButton icon="refresh" label={t('gen.tip.regen')} onClick={regen} />
                <IconButton icon="copy" label={t('editor.copy')} onClick={copy} />
              </div>
            </div>
          </div>
        </div>

        <div className="field">
          <label>{t('gen.length', { n: opts.length })}</label>
          <input type="range" min={8} max={64} value={opts.length}
            onChange={(e) => set('length', Number(e.target.value))} />
        </div>

        <div className="panel">
          {toggles.map(([k, lbl], i) => (
            <div key={k}>
              {i > 0 && <hr className="divider" />}
              <div className="row between" style={{ padding: '14px 16px' }}>
                <span>{lbl}</span>
                <Switch on={opts[k] as boolean} onChange={(v) => set(k, v)} />
              </div>
            </div>
          ))}
        </div>

        <button className="btn btn-primary btn-block" onClick={copy} disabled={!value}>{t('gen.copy')}</button>
      </div>
    </>
  );
}
