import { useState } from 'react';
import { VaultService } from '../services/VaultService';
import { estimateStrength } from '../services/passwordStrength';
import { useT } from '../i18n/i18n';
import { Header, StrengthMeter } from './kit';

/**
 * Layar khusus ganti master password (Brass Refined #11).
 * Password lama diverifikasi via unlock native (DEK sama — tanpa efek samping),
 * lalu KEK baru diturunkan dan DEK dibungkus ulang. Vault TIDAK di-reenkripsi
 * penuh (kunci data = DEK yang tak berubah), biometrik tetap valid.
 */
export function ChangePasswordScreen({ onBack, onDone }: {
  onBack: () => void; onDone: (msg: string) => void;
}) {
  const { t } = useT();
  const [cur, setCur] = useState('');
  const [pw, setPw] = useState('');
  const [pw2, setPw2] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const strength = estimateStrength(pw);

  async function submit() {
    setBusy(true); setError(null);
    try {
      // Verifikasi password lama lewat VaultService — DIA yang tahu mengambil
      // salt/wrapPw/kdf dari Preferences. Memanggil VaultCrypto mentah dengan
      // {masterPassword} salah dua kali: nama properti keliru DAN tiga argumen
      // wajib hilang (T-024; tertangkap begitu `tsc --noEmit` dijalankan nyata).
      // Aman diulang saat sudah unlocked: unlock ulang menghasilkan DEK sama.
      await VaultService.unlockWithPassword(cur);
    } catch {
      setError(t('cpw.wrongCurrent')); setBusy(false); return;
    }
    try {
      await VaultService.changePassword(pw);
      onDone(t('settings.pwUpdated'));
    } catch {
      setError(t('settings.pwFail'));
    } finally { setBusy(false); }
  }

  return (
    <>
      <Header title={t('settings.changePw')} onBack={onBack} />
      <div className="stack pad" style={{ paddingTop: 4 }}>
        <div className="panel" style={{ padding: 14, background: 'var(--brass-dim)', borderColor: 'rgba(203,164,94,.25)' }}>
          <p style={{ margin: 0, fontSize: 13, color: 'var(--brass-hi)' }}>{t('cpw.banner')}</p>
        </div>

        <div className="field">
          <label>{t('cpw.current')}</label>
          <input className="input mono" type="password" value={cur} autoFocus
            onChange={(e) => setCur(e.target.value)} />
        </div>
        <div className="field">
          <label>{t('cpw.new')}</label>
          <input className="input mono" type="password" value={pw}
            onChange={(e) => setPw(e.target.value)} />
          {pw.length > 0 && (
            <StrengthMeter score={strength.score}
              label={t(`gen.strength.${strength.key}`)}
              hint={strength.hintKey ? t(strength.hintKey) : undefined} />
          )}
        </div>
        <div className="field">
          <label>{t('cpw.repeat')}</label>
          <input className="input mono" type="password" value={pw2}
            onChange={(e) => setPw2(e.target.value)} />
        </div>

        {error && <p style={{ color: 'var(--alert)', margin: 0, fontSize: 14 }}>{error}</p>}

        <button className="btn btn-primary btn-block"
          disabled={busy || !cur || pw.length < 8 || pw !== pw2}
          onClick={submit}>
          {busy ? t('settings.updating') : t('cpw.button')}
        </button>
        <p className="muted" style={{ margin: 0, fontSize: 13 }}>{t('settings.pwHint')}</p>
      </div>
    </>
  );
}
