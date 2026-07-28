import { describe, it, expect, beforeEach } from 'vitest';
import initSqlJs, { type Database } from 'sql.js';

/**
 * Uji subquery "username tampilan" (VaultRepository.listEntries/search) terhadap
 * SQLite SUNGGUHAN. SQL di sini SAMA PERSIS dgn yang dipakai repo. Yang diuji:
 * beberapa kredensial pada domain sama harus terbedakan oleh username, dan
 * username dikenali dari SIFAT field (non-secret, bukan totp, position terkecil)
 * — bukan dari label yang bergantung bahasa.
 */
let SQL: Awaited<ReturnType<typeof initSqlJs>>;
let db: Database;

const SCHEMA = `
CREATE TABLE entries (id TEXT PRIMARY KEY, group_id TEXT NOT NULL, title TEXT NOT NULL,
  domain TEXT, package_name TEXT, notes TEXT, favorite INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
CREATE TABLE fields (id TEXT PRIMARY KEY, entry_id TEXT NOT NULL, label TEXT NOT NULL,
  value TEXT NOT NULL, secret INTEGER NOT NULL DEFAULT 0, position INTEGER NOT NULL DEFAULT 0,
  kind TEXT NOT NULL DEFAULT 'text');`;

// Subquery yang identik dengan VaultRepository.listEntries.
const LIST_SQL = `SELECT *, (SELECT f.value FROM fields f
   WHERE f.entry_id = entries.id AND f.secret = 0 AND f.kind <> 'totp'
   ORDER BY f.position LIMIT 1) AS username
   FROM entries ORDER BY favorite DESC, title`;

function addEntry(id: string, title: string, domain: string) {
  db.run(`INSERT INTO entries(id,group_id,title,domain,created_at,updated_at)
          VALUES(?,?,?,?,0,0)`, [id, 'g', title, domain]);
}
function addField(entryId: string, label: string, value: string, secret = 0, pos = 0, kind = 'text') {
  db.run(`INSERT INTO fields(id,entry_id,label,value,secret,position,kind)
          VALUES(?,?,?,?,?,?,?)`, [`${entryId}-${label}-${pos}`, entryId, label, value, secret, pos, kind]);
}
function rows() {
  const r = db.exec(LIST_SQL);
  if (!r.length) return [];
  const cols = r[0].columns;
  return r[0].values.map((v) => Object.fromEntries(v.map((x, i) => [cols[i], x])));
}

beforeEach(async () => {
  SQL = SQL ?? await initSqlJs();
  db = new SQL.Database();
  db.run(SCHEMA);
});

describe('username tampilan di daftar entri', () => {
  it('membedakan beberapa akun pada domain yang sama', () => {
    addEntry('e1', 'Instagram', 'instagram.com');
    addField('e1', 'Username', '@andi', 0, 0);
    addField('e1', 'Password', 'x', 1, 1);
    addEntry('e2', 'Instagram', 'instagram.com');
    addField('e2', 'Nama pengguna', '@budi.kerja', 0, 0); // label bahasa lain — harus tetap kena
    addField('e2', 'Password', 'y', 1, 1);

    const byId = Object.fromEntries(rows().map((r) => [r.id, r.username]));
    expect(byId.e1).toBe('@andi');
    expect(byId.e2).toBe('@budi.kerja'); // dikenali walau label bukan 'Username'
  });

  it('mengambil field non-secret pertama menurut position', () => {
    addEntry('e1', 'Situs', 's.com');
    addField('e1', 'Catatan', 'abaikan', 0, 2);
    addField('e1', 'Email', 'me@s.com', 0, 0); // position terkecil → ini yang dipakai
    expect(rows()[0].username).toBe('me@s.com');
  });

  it('tidak pernah memilih field TOTP atau rahasia sebagai username', () => {
    addEntry('e1', 'Bank', 'bank.com');
    addField('e1', 'Password', 'rahasia', 1, 0);
    addField('e1', 'Kode 2FA', 'JBSWY3DPEHPK3PXP', 0, 1, 'totp');
    addField('e1', 'User', 'nasabah01', 0, 2);
    expect(rows()[0].username).toBe('nasabah01'); // bukan password, bukan totp
  });

  it('username null bila tak ada field non-secret non-totp', () => {
    addEntry('e1', 'Cuma sandi', 'x.com');
    addField('e1', 'Password', 'z', 1, 0);
    expect(rows()[0].username).toBeNull();
  });
});
