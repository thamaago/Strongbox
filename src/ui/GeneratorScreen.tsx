import { useEffect, useMemo, useState } from 'react';
import {
  GenOptions, defaultOptions, generatePassword, entropyBits,
  generatePassphrase, passphraseBits, generatePin, pinBits, strengthKey,
} from '../services/passwordGenerator';
import { ClipboardSvc } from '../services/clipboard';
import { useT } from '../i18n/i18n';
import { Icon, Switch } from './kit';

type Mode = 'random' | 'phrase' | 'pin';

export function GeneratorScreen({ onCopy }: { onCopy: (msg: string) => void }) {
  const { t } = useT();
  const [mode, setMode] = useState<Mode>('random');
  const [opts, setOpts] = useState<GenOptions>({ ...defaultOptions });
  const [words, setWords] = useState(5);
  const [pinLen, setPinLen] = useState(6);
  const [value, setValue] = useState('');

  function make(): string {
    if (mode === 'phrase') return generatePassphrase(words);
    if (mode === 'pin') return generatePin(pinLen);
    return generatePassword(opts);
  }
  // regenerasi saat mode/opsi berubah (dan saat mount)
  useEffect(() => { setValue(make()); /* eslint-disable-next-line */ }, [mode, opts, words, pinLen]);

  const bits = mode === 'phrase' ? passphraseBits(words) : mode === 'pin' ? pinBits(pinLen) : entropyBits(opts);
  const key = strengthKey(bits);
  const barColor = key === 'weak' ? 'var(--alert)' : key === 'fair' ? '#D9A556' : key === 'strong' ? 'var(--brass)' : 'var(--good)';
  const pct = Math.min(100, Math.round((bits / 128) * 100));

  async function copy() {
    if (!value) return;
    await ClipboardSvc.copy(value, { secret: true });
    onCopy(t('gen.copied'));
  }
  function set<K extends keyof GenOptions>(k: K, v: GenOptions[K]) { setOpts((o) => ({ ...o, [k]: v })); }

  // pewarnaan hasil: angka & simbol diberi warna kuningan (mode random)
  const colored = useMemo(() => {
    if (mode !== 'random') return [<span key="0">{value}</span>];
    return [...value].map((c, i) =>
      /[0-9]/.test(c) || /[^A-Za-z0-9]/.test(c)
        ? <span key={i} className="tint-b">{c}</span>
        : <span key={i}>{c}</span>);
  }, [value, mode]);

  const toggles: Array<[keyof GenOptions, string]> = [
    ['uppercase', t('gen.opt.upper')], ['lowercase', t('gen.opt.lower')],
    ['digits', t('gen.opt.digits')], ['symbols', t('gen.opt.symbols')],
    ['avoidAmbiguous', t('gen.opt.ambiguous')],
  ];

  return (
    <>
      <header className="topbar">
        <div className="brand" style={{ padding: '0 4px' }}>
          <span className="eyebrow">{t('tab.toolsEyebrow')}</span>
          <h2 style={{ fontSize: 24 }}>{t('gen.title')}</h2>
        </div>
      </header>

      <div className="stack pad" style={{ paddingTop: 4 }}>
        {/* kartu hasil */}
        <div className="panel stack" style={{ padding: 18, gap: 14, borderColor: 'rgba(203,164,94,.25)' }}>
          <div className="cred" style={{ fontSize: mode === 'pin' ? 26 : 20, minHeight: 30, letterSpacing: mode === 'pin' ? '.14em' : undefined }}>
            {colored}
          </div>
          <div className="stack" style={{ gap: 8 }}>
            <div className="bar" style={{ height: 5 }}><span style={{ width: `${pct}%`, background: barColor }} /></div>
            <span className="entry-sub">{t('gen.entropy', { label: t(`gen.strength.${key}`), bits })}</span>
          </div>
          <div className="row" style={{ gap: 10 }}>
            <button className="btn btn-primary grow" onClick={copy} disabled={!value}>{t('gen.copy')}</button>
            <button className="icon-btn" style={{ width: 52, height: 52, border: '1px solid var(--line-2)' }}
              title={t('gen.tip.regen')} aria-label={t('gen.tip.regen')} onClick={() => setValue(make())}>
              <Icon name="refresh" />
            </button>
          </div>
        </div>

        {/* mode */}
        <div className="seg" role="tablist">
          {([['random', t('gen.mode.random')], ['phrase', t('gen.mode.phrase')], ['pin', t('gen.mode.pin')]] as Array<[Mode, string]>).map(([m, lbl]) => (
            <button key={m} className={`seg-btn ${mode === m ? 'active' : ''}`} role="tab"
              aria-selected={mode === m} onClick={() => setMode(m)}>{lbl}</button>
          ))}
        </div>

        {mode === 'random' && (
          <>
            <div className="panel stack" style={{ padding: 16, gap: 8 }}>
              <div className="row between">
                <span style={{ fontFamily: 'var(--display)', fontWeight: 500 }}>{t('gen.lengthLabel')}</span>
                <span className="value-chip">{opts.length}</span>
              </div>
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
          </>
        )}

        {mode === 'phrase' && (
          <div className="panel stack" style={{ padding: 16, gap: 8 }}>
            <div className="row between">
              <span style={{ fontFamily: 'var(--display)', fontWeight: 500 }}>{t('gen.wordsLabel')}</span>
              <span className="value-chip">{words}</span>
            </div>
            <input type="range" min={3} max={8} value={words}
              onChange={(e) => setWords(Number(e.target.value))} />
            <p className="muted" style={{ margin: 0, fontSize: 13 }}>{t('gen.phraseHint')}</p>
          </div>
        )}

        {mode === 'pin' && (
          <div className="panel stack" style={{ padding: 16, gap: 8 }}>
            <div className="row between">
              <span style={{ fontFamily: 'var(--display)', fontWeight: 500 }}>{t('gen.pinLabel')}</span>
              <span className="value-chip">{pinLen}</span>
            </div>
            <input type="range" min={4} max={12} value={pinLen}
              onChange={(e) => setPinLen(Number(e.target.value))} />
          </div>
        )}
      </div>
    </>
  );
}
