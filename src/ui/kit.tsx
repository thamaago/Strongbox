import type { ReactNode } from 'react';

// Set ikon garis kohesif (viewBox 24, stroke 1.8, ujung bulat) — menggantikan
// emoji/unicode agar konsisten lintas versi Android & sesuai estetika grafit-kuningan.
const P: Record<string, ReactNode> = {
  back: <polyline points="15 18 9 12 15 6" />,
  next: <polyline points="9 18 15 12 9 6" />,
  edit: <><path d="M4 20h4L19 9a2 2 0 0 0-3-3L5 17v3z" /><path d="M14.5 7.5l3 3" /></>,
  close: <><line x1="18" y1="6" x2="6" y2="18" /><line x1="6" y1="6" x2="18" y2="18" /></>,
  refresh: <><path d="M20 11a8 8 0 1 0-.9 4.5" /><polyline points="20 4 20 11 13 11" /></>,
  generate: <><path d="M12 3l1.8 4.7L18.5 9.5 13.8 11.3 12 16l-1.8-4.7L5.5 9.5l4.7-1.8z" /><path d="M18 16.5l.7 1.8 1.8.7-1.8.7-.7 1.8-.7-1.8-1.8-.7 1.8-.7z" /></>,
  eye: <><path d="M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7-10-7-10-7z" /><circle cx="12" cy="12" r="3" /></>,
  eyeOff: <><path d="M10 5.1A11 11 0 0 1 12 5c6.4 0 10 7 10 7a18 18 0 0 1-3.1 3.9M6.5 6.6A17.6 17.6 0 0 0 2 12s3.6 7 10 7a10.8 10.8 0 0 0 4-.8" /><line x1="3" y1="3" x2="21" y2="21" /><path d="M9.9 9.9a3 3 0 0 0 4.2 4.2" /></>,
  copy: <><rect x="9" y="9" width="12" height="12" rx="2.5" /><path d="M6 15H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v1" /></>,
  settings: <><line x1="4" y1="6" x2="20" y2="6" /><circle cx="9" cy="6" r="2.2" /><line x1="4" y1="12" x2="20" y2="12" /><circle cx="15" cy="12" r="2.2" /><line x1="4" y1="18" x2="20" y2="18" /><circle cx="9" cy="18" r="2.2" /></>,
  lock: <><rect x="4.5" y="10.5" width="15" height="10" rx="2.5" /><path d="M8 10.5V7a4 4 0 0 1 8 0v3.5" /></>,
  plus: <><line x1="12" y1="5" x2="12" y2="19" /><line x1="5" y1="12" x2="19" y2="12" /></>,
  trash: <><path d="M3 6h18" /><path d="M8 6V4.5A1.5 1.5 0 0 1 9.5 3h5A1.5 1.5 0 0 1 16 4.5V6" /><path d="M6 6l1 13.5A1.5 1.5 0 0 0 8.5 21h7a1.5 1.5 0 0 0 1.5-1.5L18 6" /></>,
  check: <polyline points="20 6 9 17 4 12" />,
  search: <><circle cx="11" cy="11" r="7" /><line x1="21" y1="21" x2="16.5" y2="16.5" /></>,
  logout: <><path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" /><polyline points="16 17 21 12 16 7" /><line x1="21" y1="12" x2="9" y2="12" /></>,
  key: <><circle cx="7.5" cy="15.5" r="4" /><path d="M10.4 12.6 20 3" /><path d="M15 8l3 3" /><path d="M18 5l2 2" /></>,
  shield: <><path d="M12 3l7 3v5c0 4.6-3 8.4-7 10-4-1.6-7-5.4-7-10V6z" /></>,
  folder: <><path d="M3 7a2 2 0 0 1 2-2h4l2 2.5h8a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" /></>,
  star: <path d="M12 3.6l2.5 5.1 5.6.8-4 4 .9 5.6-5-2.7-5 2.7.9-5.6-4-4 5.6-.8z" />,
  fingerprint: <><path d="M12 11a2.5 2.5 0 0 1 2.5 2.5c0 2.2-.4 4.3-1.1 6.2" /><path d="M8.6 19.7c.9-1.9 1.4-4 1.4-6.2a2 2 0 0 1 .3-1.1" /><path d="M6 16.8c.6-1 1-2.6 1-3.3a5 5 0 0 1 8.3-3.7" /><path d="M17 13.5c0 1.5-.1 3-.4 4.4" /><path d="M4.6 12.4A7.4 7.4 0 0 1 12 6.1c1.6 0 3 .5 4.3 1.3" /><path d="M19.4 10.2c.4 1 .6 2.1.6 3.3" /><path d="M12 3.2c-1.5 0-3 .4-4.3 1" /><path d="M15.6 3.9a9 9 0 0 1 3 2.2" /></>,
  alert: <><path d="M12 3L2 20h20z" /><line x1="12" y1="9.5" x2="12" y2="14" /><line x1="12" y1="16.8" x2="12" y2="17" /></>,
};

export type IconName = keyof typeof P;

export function Icon({ name, size = 22 }: { name: IconName; size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none"
      stroke="currentColor" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round"
      aria-hidden="true" focusable="false">
      {P[name]}
    </svg>
  );
}

export function IconButton({ icon, label, onClick, danger, disabled, size }: {
  icon: IconName; label: string; onClick?: () => void; danger?: boolean; disabled?: boolean; size?: number;
}) {
  return (
    <button type="button" className={`icon-btn${danger ? ' danger' : ''}`}
      title={label} aria-label={label} onClick={onClick} disabled={disabled}>
      <Icon name={icon} size={size} />
    </button>
  );
}

/** Header layar yang konsisten: tombol kembali · judul · slot aksi kanan. */
export function Header({ title, onBack, right }: { title: string; onBack?: () => void; right?: ReactNode }) {
  return (
    <header className="topbar">
      {onBack ? <IconButton icon="back" label="Kembali" onClick={onBack} /> : <span className="hslot" />}
      <h2 className="topbar-title">{title}</h2>
      <div className="hslot right">{right}</div>
    </header>
  );
}

/** Sakelar toggle (menggantikan checkbox bawaan). */
export function Switch({ on, onChange, disabled }: { on: boolean; onChange: (v: boolean) => void; disabled?: boolean }) {
  return (
    <button type="button" role="switch" aria-checked={on} disabled={disabled}
      className={`switch${on ? ' on' : ''}`} onClick={() => onChange(!on)}>
      <span className="knob" />
    </button>
  );
}

/** Empty state: ajakan bertindak, bukan sekadar teks abu. */
export function Empty({ icon, title, hint }: { icon: IconName; title: string; hint?: string }) {
  return (
    <div className="empty">
      <div className="empty-mark"><Icon name={icon} size={26} /></div>
      <p className="empty-title">{title}</p>
      {hint && <p className="muted empty-hint">{hint}</p>}
    </div>
  );
}

/** Meter kekuatan password: bar berwarna + label + saran (opsional). */
export function StrengthMeter({ score, label, hint }: { score: 0 | 1 | 2 | 3; label: string; hint?: string }) {
  const colors = ['var(--alert)', '#D9A556', 'var(--brass)', 'var(--good)'];
  const widths = [25, 50, 75, 100];
  return (
    <div className="stack" style={{ gap: 6 }}>
      <div className="bar"><span style={{ width: `${widths[score]}%`, background: colors[score] }} /></div>
      <div className="row between">
        <span className="entry-sub" style={{ fontFamily: 'var(--body)', color: colors[score] }}>{label}</span>
        {hint && <span className="entry-sub" style={{ fontFamily: 'var(--body)', textAlign: 'right' }}>{hint}</span>}
      </div>
    </div>
  );
}
