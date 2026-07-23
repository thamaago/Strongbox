import { useEffect, useState } from 'react';
import { PasskeyRepository, PasskeyRecord } from '../services/passkeyRepository';
import { useT } from '../i18n/i18n';
import { Header, Icon, Empty } from './kit';

/**
 * PasskeysScreen — daftar passkey yang tersimpan di vault, dikelompokkan per
 * situs/aplikasi (rpId). Pengguna bisa meninjau dan MENGHAPUS passkey.
 *
 * Pembuatan & penggunaan passkey terjadi lewat dialog sistem Android
 * (Credential Manager → PasskeyActivity), bukan dari layar ini. Layar ini
 * murni manajemen: melihat apa yang ada dan mencabut yang tak lagi diinginkan.
 *
 * Menghapus di sini hanya membuang salinan LOKAL (dan menandai nisan agar
 * perangkat lain ikut terhapus saat sinkron). Relying party tetap menyimpan
 * kunci publiknya sampai pengguna mencabut passkey itu di situs bersangkutan.
 */
export function PasskeysScreen({ onBack, onMsg }: { onBack: () => void; onMsg: (m: string) => void }) {
  const { t } = useT();
  const [list, setList] = useState<PasskeyRecord[] | null>(null);

  const reload = async () => setList(await PasskeyRepository.listAll());
  useEffect(() => { void reload(); }, []);

  async function remove(p: PasskeyRecord) {
    const label = p.rpName || p.rpId;
    if (!confirm(t('passkeys.deleteConfirm', { name: label }))) return;
    await PasskeyRepository.delete(p.id);
    await reload();
    onMsg(t('passkeys.deleted'));
  }

  // Kelompokkan per rpId, pertahankan urutan listAll (sudah ORDER BY rp_id, user_name).
  const groups: Array<{ rpId: string; rpName?: string; items: PasskeyRecord[] }> = [];
  for (const p of list ?? []) {
    const g = groups.find((x) => x.rpId === p.rpId);
    if (g) g.items.push(p);
    else groups.push({ rpId: p.rpId, rpName: p.rpName, items: [p] });
  }

  return (
    <>
      <Header title={t('passkeys.title')} onBack={onBack} />

      <div className="stack pad" style={{ paddingTop: 4 }}>
        {list !== null && list.length === 0 && (
          <Empty icon="key" title={t('passkeys.emptyTitle')} hint={t('passkeys.emptyHint')} />
        )}

        {groups.map((g) => (
          <div className="stack" key={g.rpId} style={{ gap: 0 }}>
            <span className="section-label">{g.rpName || g.rpId}</span>
            <div className="panel">
              {g.items.map((p, i) => (
                <div key={p.id}>
                  {i > 0 && <hr className="divider" />}
                  <div className="entry" style={{ cursor: 'default' }}>
                    <div className="avatar" style={{ width: 38, height: 38, borderRadius: 11 }}>
                      <Icon name="key" size={18} />
                    </div>
                    <div className="grow">
                      <div className="entry-title" style={{ fontSize: 15, fontWeight: 500 }}>
                        {p.userDisplayName || p.userName || g.rpId}
                      </div>
                      <div className="entry-sub" style={{ fontFamily: 'var(--body)' }}>
                        {p.userName && p.userDisplayName && p.userName !== p.userDisplayName
                          ? `${p.userName} · ` : ''}
                        {t('passkeys.created', { when: new Date(p.createdAt).toLocaleDateString() })}
                      </div>
                    </div>
                    <button className="btn btn-ghost" style={{ minHeight: 40, padding: '0 12px' }}
                      onClick={() => remove(p)} aria-label={t('passkeys.delete')}>
                      <Icon name="trash" size={18} />
                    </button>
                  </div>
                </div>
              ))}
            </div>
          </div>
        ))}

        <p className="muted" style={{ margin: '4px', fontSize: 12 }}>{t('passkeys.note')}</p>
      </div>
    </>
  );
}
