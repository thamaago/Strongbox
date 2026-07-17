import { registerPlugin } from '@capacitor/core';

export interface SqlRow { [col: string]: string | number | null }

export interface SqlCipherPlugin {
  open(opts: { name: string; keyHex: string }): Promise<{ ok: true }>;
  close(): Promise<{ ok: true }>;
  isOpen(): Promise<{ open: boolean }>;
  flush(): Promise<{ ok: true }>;
  rekey(opts: { name?: string; oldPassword: string; newKeyHex: string }): Promise<{ ok: true }>;
  execute(opts: { sql: string; params?: unknown[] }): Promise<{ ok: true }>;
  query(opts: { sql: string; params?: unknown[] }): Promise<{ rows: SqlRow[] }>;
}

export const SqlCipher = registerPlugin<SqlCipherPlugin>('SqlCipher');

const DB_NAME = 'app.db';

/** Thin DB layer. Kunci (DEK hex) hanya transit; tidak ditahan di modul ini. */
export const Db = {
  async open(keyHex: string) {
    await SqlCipher.open({ name: DB_NAME, keyHex });
    await this.ensureSchema();
  },
  async close() { await SqlCipher.close(); },
  async flush() { try { await SqlCipher.flush(); } catch { /* non-WAL: noop */ } },
  async rekey(oldPassword: string, newKeyHex: string) {
    await SqlCipher.rekey({ name: DB_NAME, oldPassword, newKeyHex });
  },
  async run(sql: string, params: unknown[] = []) {
    await SqlCipher.execute({ sql, params });
  },
  async all<T = SqlRow>(sql: string, params: unknown[] = []): Promise<T[]> {
    return (await SqlCipher.query({ sql, params })).rows as unknown as T[];
  },

  /**
   * Skema produksi dengan migrasi bernomor (anti-temuan #5: TIDAK pernah
   * dropAllTables). user_version dinaikkan dan ditangani per-langkah.
   */
  async ensureSchema() {
    // FK harus diaktifkan per-koneksi (default OFF di SQLite). Tanpa ini,
    // ON DELETE CASCADE tidak jalan → baris `fields` (berisi rahasia) jadi yatim
    // saat entri dihapus. Dipasang sebelum migrasi/transaksi.
    await this.run('PRAGMA foreign_keys = ON');
    const cur = Number(
      (await this.all<{ user_version: number }>('PRAGMA user_version'))[0]?.['user_version'] ?? 0,
    );
    const migrations: Array<() => Promise<void>> = [
      // v1 → skema awal
      async () => {
        await this.run(`CREATE TABLE IF NOT EXISTS groups (
          id TEXT PRIMARY KEY, title TEXT NOT NULL, icon TEXT,
          created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)`);
        await this.run(`CREATE TABLE IF NOT EXISTS entries (
          id TEXT PRIMARY KEY, group_id TEXT NOT NULL, title TEXT NOT NULL,
          domain TEXT, package_name TEXT,
          created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
          FOREIGN KEY(group_id) REFERENCES groups(id) ON DELETE CASCADE)`);
        await this.run(`CREATE TABLE IF NOT EXISTS fields (
          id TEXT PRIMARY KEY, entry_id TEXT NOT NULL,
          label TEXT NOT NULL, value TEXT NOT NULL, secret INTEGER NOT NULL DEFAULT 0,
          position INTEGER NOT NULL DEFAULT 0,
          FOREIGN KEY(entry_id) REFERENCES entries(id) ON DELETE CASCADE)`);
        await this.run('CREATE INDEX IF NOT EXISTS idx_entries_group ON entries(group_id)');
        await this.run('CREATE INDEX IF NOT EXISTS idx_entries_domain ON entries(domain)');
        await this.run('CREATE INDEX IF NOT EXISTS idx_fields_entry ON fields(entry_id)');
      },
      // v2 → catatan terenkripsi per-entri + jenis field (text|totp).
      // ALTER ADD COLUMN aman: tidak menyentuh data lama.
      async () => {
        await this.run('ALTER TABLE entries ADD COLUMN notes TEXT');
        await this.run("ALTER TABLE fields ADD COLUMN kind TEXT NOT NULL DEFAULT 'text'");
      },
      // v3 → favorit (pin ke atas daftar).
      async () => {
        await this.run('ALTER TABLE entries ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0');
      },
    ];
    for (let v = cur; v < migrations.length; v++) {
      // Transaksi per-migrasi: bila app terbunuh di tengah migrasi multi-statement,
      // SEMUA statement + kenaikan user_version batal bersama. Tanpa ini, migrasi
      // separuh-jalan (mis. satu dari dua ALTER) membuat jalankan-ulang gagal
      // permanen dengan "duplicate column name" → vault tak bisa dibuka.
      await this.run('BEGIN IMMEDIATE');
      try {
        await migrations[v]();
        await this.run(`PRAGMA user_version = ${v + 1}`);
        await this.run('COMMIT');
      } catch (e) {
        try { await this.run('ROLLBACK'); } catch { /* koneksi mungkin mati */ }
        throw e;
      }
    }
  },
};
