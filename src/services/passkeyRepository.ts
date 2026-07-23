// Penyimpanan PASSKEY di dalam vault terenkripsi.
//
// Kunci privat passkey adalah rahasia paling sensitif di app ini — mencurinya
// berarti bisa masuk ke akun tanpa sandi sama sekali. Ia disimpan di tabel
// `passkeys` (migrasi v5) yang berada di dalam berkas SQLCipher yang sama,
// jadi terlindungi DEK yang sama dengan seluruh vault. Kunci privat TIDAK
// pernah dikembalikan ke UI; hanya `signWith()` yang menyentuhnya, dan hanya
// selama proses penandatanganan.

import { Db } from './db';
import { SyncState } from './syncState';
import { createPasskey, signAssertion, type Assertion } from './webauthn';

export interface PasskeyRecord {
  id: string;
  credentialId: string;
  rpId: string;
  rpName?: string;
  userHandle: string;
  userName: string;
  userDisplayName?: string;
  signCount: number;
  entryId?: string;
  createdAt: number;
  updatedAt: number;
}

const uuid = () => globalThis.crypto.randomUUID();
const now = () => Date.now();

interface Row {
  id: string; credential_id: string; rp_id: string; rp_name: string | null;
  user_handle: string; user_name: string; user_display_name: string | null;
  sign_count: number; entry_id: string | null;
  created_at: number; updated_at: number;
}

const toRecord = (r: Row): PasskeyRecord => ({
  id: r.id, credentialId: r.credential_id, rpId: r.rp_id,
  rpName: r.rp_name ?? undefined, userHandle: r.user_handle, userName: r.user_name,
  userDisplayName: r.user_display_name ?? undefined, signCount: r.sign_count,
  entryId: r.entry_id ?? undefined, createdAt: r.created_at, updatedAt: r.updated_at,
});

const COLS = `id, credential_id, rp_id, rp_name, user_handle, user_name,
  user_display_name, sign_count, entry_id, created_at, updated_at`;

export const PasskeyRepository = {
  /**
   * Daftarkan passkey baru untuk sebuah situs/aplikasi.
   *
   * Bila sudah ada passkey untuk (rpId, userHandle) yang sama, catatan lama
   * DIGANTI — ini perilaku yang benar menurut WebAuthn: mendaftar ulang di
   * akun yang sama berarti menggantikan kredensial, bukan menumpuk yang
   * membingungkan saat login.
   */
  async register(opts: {
    rpId: string; rpName?: string; origin: string; challenge: string;
    userHandle: string; userName: string; userDisplayName?: string;
    entryId?: string; userVerified?: boolean;
  }): Promise<{ record: PasskeyRecord; attestationObject: string; clientDataJSON: string }> {
    const created = await createPasskey({
      rpId: opts.rpId, origin: opts.origin, challenge: opts.challenge,
      userHandle: new TextEncoder().encode(opts.userHandle),
      userVerified: opts.userVerified,
    });

    const prev = await Db.all<{ id: string }>(
      'SELECT id FROM passkeys WHERE rp_id=? AND user_handle=?', [opts.rpId, opts.userHandle]);
    for (const p of prev) await this.delete(p.id);

    const id = uuid();
    const ts = now();
    await Db.run(`INSERT INTO passkeys(
      id, credential_id, rp_id, rp_name, user_handle, user_name, user_display_name,
      private_key_pkcs8, public_key_cose, sign_count, entry_id, created_at, updated_at)
      VALUES(?,?,?,?,?,?,?,?,?,0,?,?,?)`,
      [id, created.credentialId, opts.rpId, opts.rpName ?? null, opts.userHandle,
        opts.userName, opts.userDisplayName ?? null, created.privateKeyPkcs8,
        created.publicKeyCose, opts.entryId ?? null, ts, ts]);
    await Db.run('DELETE FROM deleted_passkeys WHERE id=?', [id]);
    void SyncState.touch();

    const rows = await Db.all<Row>(`SELECT ${COLS} FROM passkeys WHERE id=?`, [id]);
    return {
      record: toRecord(rows[0]),
      attestationObject: created.attestationObject,
      clientDataJSON: created.clientDataJSON,
    };
  },

  /** Passkey yang cocok untuk sebuah situs — dipakai saat login. */
  async listForRp(rpId: string): Promise<PasskeyRecord[]> {
    const rows = await Db.all<Row>(
      `SELECT ${COLS} FROM passkeys WHERE rp_id=? ORDER BY updated_at DESC`, [rpId]);
    return rows.map(toRecord);
  },

  async listAll(): Promise<PasskeyRecord[]> {
    const rows = await Db.all<Row>(`SELECT ${COLS} FROM passkeys ORDER BY rp_id, user_name`);
    return rows.map(toRecord);
  },

  async findByCredentialId(credentialId: string): Promise<PasskeyRecord | null> {
    const rows = await Db.all<Row>(`SELECT ${COLS} FROM passkeys WHERE credential_id=?`, [credentialId]);
    return rows[0] ? toRecord(rows[0]) : null;
  },

  /**
   * Tanda tangani permintaan login. Kunci privat dibaca SEKADARNYA di sini,
   * dipakai, lalu dilepas — tidak pernah dikembalikan ke pemanggil.
   * `sign_count` dinaikkan dan disimpan agar relying party bisa mendeteksi
   * authenticator kloningan.
   */
  async signWith(opts: {
    credentialId: string; origin: string; challenge: string; userVerified?: boolean;
  }): Promise<Assertion> {
    const rows = await Db.all<{ private_key_pkcs8: string; rp_id: string; user_handle: string; sign_count: number; id: string }>(
      'SELECT id, private_key_pkcs8, rp_id, user_handle, sign_count FROM passkeys WHERE credential_id=?',
      [opts.credentialId]);
    const row = rows[0];
    if (!row) throw new Error('passkey_not_found');

    const assertion = await signAssertion({
      rpId: row.rp_id, origin: opts.origin, challenge: opts.challenge,
      privateKeyPkcs8: row.private_key_pkcs8, userHandle: row.user_handle,
      signCount: row.sign_count, userVerified: opts.userVerified,
    });

    await Db.run('UPDATE passkeys SET sign_count=?, updated_at=? WHERE id=?',
      [assertion.signCount, now(), row.id]);
    void SyncState.touch();
    return assertion;
  },

  async delete(id: string): Promise<void> {
    await Db.run('DELETE FROM passkeys WHERE id=?', [id]);
    await Db.run('INSERT OR REPLACE INTO deleted_passkeys(id, deleted_at) VALUES(?,?)', [id, now()]);
    void SyncState.touch();
  },

  async count(): Promise<number> {
    const r = await Db.all<{ n: number }>('SELECT COUNT(*) AS n FROM passkeys');
    return Number(r[0]?.n ?? 0);
  },
};
