import { Db, SqlRow } from './db';
import { SyncState } from './syncState';

/**
 * VaultRepository — CRUD untuk model vault.
 *
 * Nilai field disimpan di dalam DB SQLCipher (sudah terenkripsi di lapisan file).
 * Field `secret=1` (mis. password) tidak pernah dilog dan hanya diungkap atas
 * permintaan eksplisit di UI.
 */

export interface Group { id: string; title: string; icon?: string }
export interface Entry {
  id: string; groupId: string; title: string;
  domain?: string; packageName?: string;
  /** Username tampilan (field ber-label 'Username'), diambil di listEntries/search
   *  untuk membedakan beberapa kredensial pada situs yang sama. Bisa undefined. */
  username?: string;
  /** Catatan bebas terenkripsi (multiline). */
  notes?: string;
  favorite: boolean;
  createdAt: number; updatedAt: number;
}
export type FieldKind = 'text' | 'totp';
export interface Field {
  id: string; entryId: string; label: string; value: string;
  secret: boolean; position: number;
  /** 'text' biasa atau 'totp' (value = secret base32 / URI otpauth). */
  kind: FieldKind;
}
export interface EntryWithFields extends Entry { fields: Field[] }

function uuid(): string {
  // crypto.randomUUID tersedia di WebView modern; fallback ke getRandomValues.
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID();
  const b = new Uint8Array(16);
  globalThis.crypto.getRandomValues(b);
  b[6] = (b[6] & 0x0f) | 0x40; b[8] = (b[8] & 0x3f) | 0x80;
  const h = [...b].map((x) => x.toString(16).padStart(2, '0')).join('');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}
const now = () => Date.now();

export const VaultRepository = {
  // ── groups ──
  async listGroups(): Promise<Group[]> {
    const rows = await Db.all('SELECT id, title, icon FROM groups ORDER BY title');
    return rows.map((r) => ({ id: String(r.id), title: String(r.title), icon: r.icon ? String(r.icon) : undefined }));
  },
  async createGroup(title: string, icon?: string): Promise<Group> {
    const g: Group = { id: uuid(), title, icon };
    await Db.run('INSERT INTO groups(id,title,icon,created_at,updated_at) VALUES(?,?,?,?,?)',
      [g.id, g.title, g.icon ?? null, now(), now()]);
    void SyncState.touch();
    return g;
  },
  async listGroupsWithCounts(): Promise<Array<Group & { count: number }>> {
    const rows = await Db.all(`
      SELECT g.id, g.title, g.icon, COUNT(e.id) AS count
      FROM groups g LEFT JOIN entries e ON e.group_id = g.id
      GROUP BY g.id ORDER BY g.title`);
    return rows.map((r) => ({
      id: String(r.id), title: String(r.title),
      icon: r.icon ? String(r.icon) : undefined, count: Number(r.count),
    }));
  },
  async renameGroup(id: string, title: string): Promise<void> {
    await Db.run('UPDATE groups SET title=?, updated_at=? WHERE id=?', [title, now(), id]);
    void SyncState.touch();
  },
  /** Catat nisan agar penghapusan menyebar saat sinkron (lihat migrasi v4). */
  async tombstone(table: 'deleted_entries' | 'deleted_groups', ids: string[]): Promise<void> {
    if (ids.length === 0) return;
    const ts = now();
    for (const id of ids) {
      await Db.run(`INSERT OR REPLACE INTO ${table}(id, deleted_at) VALUES(?,?)`, [id, ts]);
    }
  },

  /** Hapus grup setelah memindahkan kredensialnya ke grup tujuan (tanpa kehilangan data). */
  async deleteGroup(id: string, reassignToId: string): Promise<void> {
    if (id === reassignToId) return;
    await Db.run('UPDATE entries SET group_id=?, updated_at=? WHERE group_id=?', [reassignToId, now(), id]);
    await Db.run('DELETE FROM groups WHERE id=?', [id]);
    await this.tombstone('deleted_groups', [id]);
    void SyncState.touch();
  },

  // ── entries ──
  async listEntries(groupId?: string): Promise<Entry[]> {
    // Username = field non-rahasia pertama yang bukan TOTP (kriteria SIFAT, bukan
    // label). Label bergantung bahasa saat entri dibuat ('Username',
    // 'Benutzername', 'Nama pengguna', …), jadi mencocokkan label akan rapuh.
    // Ini konsisten dgn cara EntryEditor mengenali username. Satu query, tanpa N+1.
    const uname = `(SELECT f.value FROM fields f
       WHERE f.entry_id = entries.id AND f.secret = 0 AND f.kind <> 'totp'
       ORDER BY f.position LIMIT 1) AS username`;
    const rows = groupId
      ? await Db.all(`SELECT *, ${uname} FROM entries WHERE group_id=? ORDER BY favorite DESC, title`, [groupId])
      : await Db.all(`SELECT *, ${uname} FROM entries ORDER BY favorite DESC, title`);
    return rows.map(mapEntry);
  },
  async setFavorite(id: string, fav: boolean): Promise<void> {
    await Db.run('UPDATE entries SET favorite=?, updated_at=? WHERE id=?', [fav ? 1 : 0, now(), id]);
    void SyncState.touch();
  },
  /** Pindahkan banyak entri ke satu grup (operasi massal). */
  async bulkMove(ids: string[], groupId: string): Promise<void> {
    if (!ids.length) return;
    const marks = ids.map(() => '?').join(',');
    await Db.run(`UPDATE entries SET group_id=?, updated_at=? WHERE id IN (${marks})`,
      [groupId, now(), ...ids]);
    void SyncState.touch();
  },
  /** Hapus banyak entri (CASCADE membersihkan fields). */
  async bulkDelete(ids: string[]): Promise<void> {
    if (!ids.length) return;
    const marks = ids.map(() => '?').join(',');
    await Db.run(`DELETE FROM entries WHERE id IN (${marks})`, ids);
    await this.tombstone('deleted_entries', ids);
    void SyncState.touch();
  },
  async search(term: string): Promise<Entry[]> {
    const like = `%${term}%`;
    const uname = `(SELECT f.value FROM fields f
       WHERE f.entry_id = entries.id AND f.secret = 0 AND f.kind <> 'totp'
       ORDER BY f.position LIMIT 1)`;
    const rows = await Db.all(
      `SELECT *, ${uname} AS username FROM entries
       WHERE title LIKE ? OR domain LIKE ? OR ${uname} LIKE ? ORDER BY title LIMIT 100`,
      [like, like, like],
    );
    return rows.map(mapEntry);
  },
  async getEntry(id: string): Promise<EntryWithFields | null> {
    const rows = await Db.all('SELECT * FROM entries WHERE id=?', [id]);
    if (!rows.length) return null;
    const entry = mapEntry(rows[0]);
    const fieldRows = await Db.all('SELECT * FROM fields WHERE entry_id=? ORDER BY position', [id]);
    return { ...entry, fields: fieldRows.map(mapField) };
  },

  /** Semua field rahasia (untuk audit keamanan) dalam satu query.
   *  Field TOTP dikecualikan — secret 2FA bukan password login. */
  async listSecretFields(): Promise<Array<{ entryId: string; entryTitle: string; label: string; value: string }>> {
    const rows = await Db.all(
      `SELECT e.id AS entry_id, e.title AS entry_title, f.label AS label, f.value AS value
       FROM fields f JOIN entries e ON e.id = f.entry_id
       WHERE f.secret = 1 AND f.kind <> 'totp' ORDER BY e.title, f.position`,
    );
    return rows.map((r: any) => ({
      entryId: String(r.entry_id), entryTitle: String(r.entry_title),
      label: String(r.label), value: String(r.value),
    }));
  },

  /** Buat/ubah entri + field-nya dalam satu transaksi logis. */
  /** Menyimpan entri mencabut nisannya (mis. entri dipulihkan dari impor). */
  async saveEntry(input: {
    id?: string; groupId: string; title: string; domain?: string; packageName?: string;
    notes?: string;
    fields: Array<{ label: string; value: string; secret: boolean; kind?: FieldKind }>;
  }): Promise<string> {
    const id = input.id ?? uuid();
    const ts = now();
    if (input.id) {
      await Db.run('UPDATE entries SET group_id=?,title=?,domain=?,package_name=?,notes=?,updated_at=? WHERE id=?',
        [input.groupId, input.title, input.domain ?? null, input.packageName ?? null, input.notes ?? null, ts, id]);
      await Db.run('DELETE FROM fields WHERE entry_id=?', [id]);
    } else {
      await Db.run('INSERT INTO entries(id,group_id,title,domain,package_name,notes,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)',
        [id, input.groupId, input.title, input.domain ?? null, input.packageName ?? null, input.notes ?? null, ts, ts]);
    }
    let pos = 0;
    for (const f of input.fields) {
      await Db.run('INSERT INTO fields(id,entry_id,label,value,secret,position,kind) VALUES(?,?,?,?,?,?,?)',
        [uuid(), id, f.label, f.value, f.secret ? 1 : 0, pos++, f.kind ?? 'text']);
    }
    await Db.run('DELETE FROM deleted_entries WHERE id=?', [id]);
    void SyncState.touch();
    return id;
  },
  async deleteEntry(id: string): Promise<void> {
    await Db.run('DELETE FROM entries WHERE id=?', [id]); // CASCADE menghapus fields
    await this.tombstone('deleted_entries', [id]);
    void SyncState.touch();
  },

  /** Untuk autofill: cari kredensial yang TERIKAT domain/paket peminta. */
  async findForSource(opts: { domain?: string; packageName?: string }): Promise<EntryWithFields[]> {
    const rows = opts.domain
      ? await Db.all('SELECT * FROM entries WHERE domain=?', [opts.domain])
      : opts.packageName
        ? await Db.all('SELECT * FROM entries WHERE package_name=?', [opts.packageName])
        : [];
    const result: EntryWithFields[] = [];
    for (const r of rows) {
      const e = mapEntry(r);
      const f = await Db.all('SELECT * FROM fields WHERE entry_id=? ORDER BY position', [e.id]);
      result.push({ ...e, fields: f.map(mapField) });
    }
    return result;
  },
};

function mapEntry(r: SqlRow): Entry {
  return {
    id: String(r.id), groupId: String(r.group_id), title: String(r.title),
    domain: r.domain ? String(r.domain) : undefined,
    packageName: r.package_name ? String(r.package_name) : undefined,
    username: r.username ? String(r.username) : undefined,
    notes: r.notes ? String(r.notes) : undefined,
    favorite: Number(r.favorite) === 1,
    createdAt: Number(r.created_at), updatedAt: Number(r.updated_at),
  };
}
function mapField(r: SqlRow): Field {
  return {
    id: String(r.id), entryId: String(r.entry_id), label: String(r.label),
    value: String(r.value), secret: Number(r.secret) === 1, position: Number(r.position),
    kind: (r.kind === 'totp' ? 'totp' : 'text'),
  };
}
