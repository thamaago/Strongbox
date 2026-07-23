import { describe, it, expect, beforeEach } from 'vitest';
import initSqlJs, { type Database } from 'sql.js';

/**
 * Uji LOGIKA MERGE terhadap SQLite SUNGGUHAN (sql.js = SQLite dikompilasi ke
 * WASM). SQL yang diuji di sini adalah SQL yang sama persis dengan
 * `mergeSync.ts`; yang tidak diuji hanyalah lapisan ATTACH/plugin native,
 * yang butuh perangkat.
 *
 * Kenapa sepenting ini: merge adalah satu-satunya kode yang boleh MENGHAPUS
 * data pengguna secara otomatis. Salah sedikit → kredensial hilang senyap.
 */
let SQL: Awaited<ReturnType<typeof initSqlJs>>;
let db: Database;

const SCHEMA = `
CREATE TABLE groups (id TEXT PRIMARY KEY, title TEXT NOT NULL, icon TEXT,
  created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
CREATE TABLE entries (id TEXT PRIMARY KEY, group_id TEXT NOT NULL, title TEXT NOT NULL,
  domain TEXT, package_name TEXT, notes TEXT, favorite INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
CREATE TABLE fields (id TEXT PRIMARY KEY, entry_id TEXT NOT NULL, label TEXT NOT NULL,
  value TEXT NOT NULL, secret INTEGER NOT NULL DEFAULT 0, position INTEGER NOT NULL DEFAULT 0,
  kind TEXT NOT NULL DEFAULT 'text');
CREATE TABLE deleted_entries (id TEXT PRIMARY KEY, deleted_at INTEGER NOT NULL);
CREATE TABLE deleted_groups (id TEXT PRIMARY KEY, deleted_at INTEGER NOT NULL);
CREATE TABLE passkeys (id TEXT PRIMARY KEY, credential_id TEXT NOT NULL UNIQUE,
  rp_id TEXT NOT NULL, rp_name TEXT, user_handle TEXT NOT NULL, user_name TEXT NOT NULL,
  user_display_name TEXT, private_key_pkcs8 TEXT NOT NULL, public_key_cose TEXT NOT NULL,
  sign_count INTEGER NOT NULL DEFAULT 0, entry_id TEXT,
  created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, UNIQUE(rp_id, user_handle));
CREATE TABLE deleted_passkeys (id TEXT PRIMARY KEY, deleted_at INTEGER NOT NULL);`;

/** Bangun dua skema (main + remote) dalam satu koneksi, meniru ATTACH. */
function fresh(): Database {
  const d = new SQL.Database();
  d.run(SCHEMA.replace(/CREATE TABLE /g, 'CREATE TABLE main_'));
  d.run(SCHEMA.replace(/CREATE TABLE /g, 'CREATE TABLE remote_'));
  return d;
}

const addGroup = (d: Database, side: string, id: string, ts: number) =>
  d.run(`INSERT INTO ${side}_groups(id,title,icon,created_at,updated_at) VALUES(?,?,?,?,?)`,
    [id, 'Grup ' + id, null, ts, ts]);

const addEntry = (d: Database, side: string, id: string, title: string, ts: number, pw = 'pw-' + id) => {
  d.run(`INSERT INTO ${side}_entries(id,group_id,title,domain,package_name,notes,favorite,created_at,updated_at)
    VALUES(?,?,?,?,?,?,?,?,?)`, [id, 'g1', title, null, null, null, 0, ts, ts]);
  d.run(`INSERT INTO ${side}_fields(id,entry_id,label,value,secret,position,kind)
    VALUES(?,?,?,?,?,?,?)`, [id + '-f', id, 'Password', pw, 1, 0, 'text']);
};

const addPasskey = (d: Database, side: string, id: string, rp: string, user: string, ts: number, count = 0) =>
  d.run(`INSERT INTO ${side}_passkeys(id,credential_id,rp_id,rp_name,user_handle,user_name,
    user_display_name,private_key_pkcs8,public_key_cose,sign_count,entry_id,created_at,updated_at)
    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)`,
    [id, 'cred-' + id, rp, rp, user, user, null, 'pk-' + id, 'pub-' + id, count, null, ts, ts]);

const tomb = (d: Database, side: string, id: string, ts: number) =>
  d.run(`INSERT OR REPLACE INTO ${side}_deleted_entries(id,deleted_at) VALUES(?,?)`, [id, ts]);

/** Replika SQL merge dari mergeSync.ts (prefiks tabel disesuaikan uji). */
function merge(d: Database) {
  d.run('BEGIN');
  // grup
  d.run(`INSERT OR REPLACE INTO main_groups(id,title,icon,created_at,updated_at)
    SELECT r.id,r.title,r.icon,r.created_at,r.updated_at FROM remote_groups r
    LEFT JOIN main_groups l ON l.id=r.id
    WHERE (l.id IS NULL OR r.updated_at > l.updated_at)
      AND NOT EXISTS (SELECT 1 FROM main_deleted_groups dg
        WHERE dg.id=r.id AND dg.deleted_at >= r.updated_at)`);
  const fb = d.exec('SELECT id FROM main_groups ORDER BY created_at LIMIT 1');
  const fallbackGroupId: string | null = fb.length ? String(fb[0].values[0][0]) : null;
  // entri masuk
  const incoming = d.exec(`SELECT r.id FROM remote_entries r
    LEFT JOIN main_entries l ON l.id=r.id
    WHERE (l.id IS NULL OR r.updated_at > l.updated_at)
      AND NOT EXISTS (SELECT 1 FROM main_deleted_entries dd
        WHERE dd.id=r.id AND dd.deleted_at >= r.updated_at)`);
  const ids: string[] = incoming.length ? incoming[0].values.map((v) => String(v[0])) : [];
  for (const id of ids) {
    d.run('DELETE FROM main_fields WHERE entry_id=?', [id]);
    d.run('DELETE FROM main_entries WHERE id=?', [id]);
    d.run(`INSERT INTO main_entries(id,group_id,title,domain,package_name,notes,favorite,created_at,updated_at)
      SELECT id, CASE WHEN EXISTS (SELECT 1 FROM main_groups g WHERE g.id=remote_entries.group_id)
        THEN group_id ELSE ? END, title,domain,package_name,notes,favorite,created_at,updated_at
      FROM remote_entries WHERE id=?`, [fallbackGroupId, id]);
    d.run(`INSERT INTO main_fields SELECT * FROM remote_fields WHERE entry_id=?`, [id]);
  }
  // nisan remote
  const del = d.exec(`SELECT dd.id FROM remote_deleted_entries dd
    JOIN main_entries l ON l.id=dd.id WHERE dd.deleted_at > l.updated_at`);
  const delIds: string[] = del.length ? del[0].values.map((v) => String(v[0])) : [];
  for (const id of delIds) {
    d.run('DELETE FROM main_fields WHERE entry_id=?', [id]);
    d.run('DELETE FROM main_entries WHERE id=?', [id]);
  }
  d.run(`INSERT OR IGNORE INTO main_deleted_entries(id,deleted_at)
    SELECT id,deleted_at FROM remote_deleted_entries`);
  // passkey (replika blok ke-4 mergeSync.ts)
  const inPk = d.exec(`SELECT r.credential_id FROM remote_passkeys r
    LEFT JOIN main_passkeys l ON l.credential_id=r.credential_id
    WHERE (l.credential_id IS NULL OR r.updated_at > l.updated_at)
      AND NOT EXISTS (SELECT 1 FROM main_deleted_passkeys dp
        WHERE dp.id=r.id AND dp.deleted_at >= r.updated_at)`);
  const pkIds: string[] = inPk.length ? inPk[0].values.map((v) => String(v[0])) : [];
  for (const cid of pkIds) {
    d.run(`DELETE FROM main_passkeys WHERE credential_id=?
      OR (rp_id, user_handle) IN (SELECT rp_id, user_handle FROM remote_passkeys WHERE credential_id=?)`,
      [cid, cid]);
    d.run('INSERT INTO main_passkeys SELECT * FROM remote_passkeys WHERE credential_id=?', [cid]);
  }
  d.run(`UPDATE main_passkeys SET sign_count = MAX(sign_count, COALESCE(
    (SELECT r.sign_count FROM remote_passkeys r WHERE r.credential_id = main_passkeys.credential_id), 0))`);
  const delPk = d.exec(`SELECT dp.id FROM remote_deleted_passkeys dp
    JOIN main_passkeys l ON l.id=dp.id WHERE dp.deleted_at > l.updated_at`);
  const delPkIds: string[] = delPk.length ? delPk[0].values.map((v) => String(v[0])) : [];
  for (const id of delPkIds) d.run('DELETE FROM main_passkeys WHERE id=?', [id]);
  d.run(`INSERT OR IGNORE INTO main_deleted_passkeys(id,deleted_at)
    SELECT id,deleted_at FROM remote_deleted_passkeys`);

  d.run('COMMIT');
  return { incoming: ids.length, deleted: delIds.length, passkeys: pkIds.length };
}

const titles = (d: Database): string[] => {
  const r = d.exec('SELECT title FROM main_entries ORDER BY id');
  return r.length ? r[0].values.map((v) => String(v[0])) : [];
};
const pwOf = (d: Database, id: string): string | undefined => {
  const r = d.exec('SELECT value FROM main_fields WHERE entry_id=?', [id]);
  return r.length ? String(r[0].values[0][0]) : undefined;
};

beforeEach(async () => {
  SQL ??= await initSqlJs();
  db = fresh();
  addGroup(db, 'main', 'g1', 100);
  addGroup(db, 'remote', 'g1', 100);
});

describe('Merge per-entri — inti janji "tidak ada yang hilang"', () => {
  it('perubahan di KEDUA perangkat sama-sama selamat', () => {
    addEntry(db, 'main', 'a', 'Dibuat di HP', 200);       // hanya lokal
    addEntry(db, 'remote', 'b', 'Dibuat di Tablet', 210); // hanya remote
    merge(db);
    expect(titles(db)).toEqual(['Dibuat di HP', 'Dibuat di Tablet']);
  });

  it('entri sama diedit dua sisi → versi TERBARU menang (LWW per-entri)', () => {
    addEntry(db, 'main', 'a', 'Versi lama', 200, 'pw-lama');
    addEntry(db, 'remote', 'a', 'Versi baru', 300, 'pw-baru');
    merge(db);
    expect(titles(db)).toEqual(['Versi baru']);
    expect(pwOf(db, 'a')).toBe('pw-baru');
  });

  it('edit lokal yang lebih baru TIDAK ditimpa versi remote lama', () => {
    addEntry(db, 'main', 'a', 'Lokal terbaru', 400, 'pw-lokal');
    addEntry(db, 'remote', 'a', 'Remote usang', 100, 'pw-remote');
    merge(db);
    expect(titles(db)).toEqual(['Lokal terbaru']);
    expect(pwOf(db, 'a')).toBe('pw-lokal');
  });

  it('field lama tidak tertinggal saat entri diganti versi remote', () => {
    addEntry(db, 'main', 'a', 'Lama', 100);
    db.run(`INSERT INTO main_fields(id,entry_id,label,value,secret,position,kind)
      VALUES('extra','a','Field usang','nilai',0,1,'text')`);
    addEntry(db, 'remote', 'a', 'Baru', 500);
    merge(db);
    const r = db.exec("SELECT label FROM main_fields WHERE entry_id='a'");
    expect(r[0].values.flat()).not.toContain('Field usang');
  });
});

describe('Merge per-entri — penghapusan (nisan)', () => {
  it('penghapusan di perangkat lain diterapkan di sini', () => {
    addEntry(db, 'main', 'a', 'Akan dihapus', 100);
    tomb(db, 'remote', 'a', 200);
    const r = merge(db);
    expect(r.deleted).toBe(1);
    expect(titles(db)).toEqual([]);
  });

  it('entri yang DIHAPUS di sini tidak dibangkitkan lagi oleh remote (anti-zombie)', () => {
    tomb(db, 'main', 'a', 300);              // dihapus lokal jam 300
    addEntry(db, 'remote', 'a', 'Zombie', 200); // remote masih punya versi jam 200
    merge(db);
    expect(titles(db)).toEqual([]);
  });

  it('TAPI entri yang diedit lagi SETELAH dihapus di perangkat lain tetap hidup', () => {
    addEntry(db, 'main', 'a', 'Diedit ulang', 500); // edit lokal jam 500
    tomb(db, 'remote', 'a', 300);                    // hapus remote jam 300 (lebih tua)
    merge(db);
    expect(titles(db)).toEqual(['Diedit ulang']);
  });

  it('nisan remote ikut tersalin agar penghapusan tidak berputar balik', () => {
    tomb(db, 'remote', 'x', 200);
    merge(db);
    const r = db.exec("SELECT id FROM main_deleted_entries WHERE id='x'");
    expect(r.length).toBe(1);
  });
});

describe('Merge per-entri — sifat operasi', () => {
  it('idempoten: menjalankan dua kali tidak mengubah hasil', () => {
    addEntry(db, 'main', 'a', 'A lokal', 200);
    addEntry(db, 'remote', 'b', 'B remote', 210);
    merge(db);
    const after1 = titles(db);
    const r2 = merge(db);
    expect(titles(db)).toEqual(after1);
    expect(r2.incoming).toBe(0);
  });

  it('grup baru dari remote ikut terbawa (entri tak jadi yatim)', () => {
    addGroup(db, 'remote', 'g2', 300);
    db.run(`INSERT INTO remote_entries(id,group_id,title,domain,package_name,notes,favorite,created_at,updated_at)
      VALUES('z','g2','Entri grup baru',NULL,NULL,NULL,0,300,300)`);
    merge(db);
    const g = db.exec("SELECT id FROM main_groups WHERE id='g2'");
    expect(g.length).toBe(1);
    expect(titles(db)).toContain('Entri grup baru');
  });

  it('remote kosong tidak menghapus apa pun di lokal', () => {
    addEntry(db, 'main', 'a', 'Aman', 100);
    addEntry(db, 'main', 'b', 'Aman juga', 100);
    merge(db);
    expect(titles(db)).toHaveLength(2);
  });
});

describe('Merge per-entri — PASSKEY (T-035: jangan sampai hilang)', () => {
  const pks = (d: Database): string[] => {
    const r = d.exec('SELECT credential_id FROM main_passkeys ORDER BY credential_id');
    return r.length ? r[0].values.map((v) => String(v[0])) : [];
  };

  it('passkey dari perangkat lain TIDAK hilang saat merge', () => {
    addPasskey(db, 'main', 'p1', 'bank.com', 'budi', 100);
    addPasskey(db, 'remote', 'p2', 'toko.com', 'budi', 200);
    const r = merge(db);
    expect(r.passkeys).toBe(1);
    expect(pks(db)).toEqual(['cred-p1', 'cred-p2']);
  });

  it('versi passkey terbaru menang, dicocokkan lewat credential_id', () => {
    addPasskey(db, 'main', 'p1', 'bank.com', 'budi', 100, 3);
    db.run("UPDATE main_passkeys SET user_name='lama' WHERE id='p1'");
    addPasskey(db, 'remote', 'p1', 'bank.com', 'budi', 500, 9);
    merge(db);
    const r = db.exec("SELECT user_name FROM main_passkeys WHERE credential_id='cred-p1'");
    expect(String(r[0].values[0][0])).toBe('budi');
  });

  it('sign_count TIDAK PERNAH mundur (RP menganggap mundur = kloning)', () => {
    addPasskey(db, 'main', 'p1', 'bank.com', 'budi', 500, 42);   // lokal lebih baru
    addPasskey(db, 'remote', 'p1', 'bank.com', 'budi', 100, 77); // tapi counter remote lebih tinggi
    merge(db);
    const r = db.exec("SELECT sign_count FROM main_passkeys WHERE credential_id='cred-p1'");
    expect(Number(r[0].values[0][0])).toBe(77);
  });

  it('penghapusan passkey menyebar, dan yang dihapus di sini tak dibangkitkan', () => {
    addPasskey(db, 'main', 'p1', 'bank.com', 'budi', 100);
    db.run("INSERT INTO remote_deleted_passkeys(id,deleted_at) VALUES('p1',300)");
    merge(db);
    expect(pks(db)).toEqual([]);

    // arah sebaliknya: dihapus lokal, remote masih punya versi lama
    db.run("INSERT INTO main_deleted_passkeys(id,deleted_at) VALUES('p9',400)");
    addPasskey(db, 'remote', 'p9', 'x.com', 'u', 200);
    merge(db);
    expect(pks(db)).not.toContain('cred-p9');
  });

  it('UNIQUE(rp_id,user_handle) tidak menggagalkan merge saat akun sama beda credential', () => {
    addPasskey(db, 'main', 'old', 'bank.com', 'budi', 100);
    addPasskey(db, 'remote', 'new', 'bank.com', 'budi', 500); // daftar ulang di perangkat lain
    expect(() => merge(db)).not.toThrow();
    expect(pks(db)).toEqual(['cred-new']);
  });
});

describe('Merge — grup: anti-zombie & entri yatim (T-038)', () => {
  it('grup yang dihapus di sini tidak dibangkitkan lagi oleh remote', () => {
    db.run("INSERT INTO main_deleted_groups(id,deleted_at) VALUES('g2',400)");
    addGroup(db, 'remote', 'g2', 200);
    merge(db);
    const r = db.exec("SELECT id FROM main_groups WHERE id='g2'");
    expect(r.length).toBe(0);
  });

  it('entri remote yang grupnya sudah dihapus TETAP masuk (dialihkan), merge tak batal', () => {
    db.run("INSERT INTO main_deleted_groups(id,deleted_at) VALUES('gX',400)");
    addGroup(db, 'remote', 'gX', 200);
    db.run(`INSERT INTO remote_entries(id,group_id,title,domain,package_name,notes,favorite,created_at,updated_at)
      VALUES('yatim','gX','Kredensial penting',NULL,NULL,NULL,0,300,300)`);
    expect(() => merge(db)).not.toThrow();
    expect(titles(db)).toContain('Kredensial penting');
    const g = db.exec("SELECT group_id FROM main_entries WHERE id='yatim'");
    expect(String(g[0].values[0][0])).toBe('g1'); // dialihkan ke grup cadangan
  });
});
