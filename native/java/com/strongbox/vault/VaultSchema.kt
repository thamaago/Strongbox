package com.strongbox.vault

import net.zetetic.database.sqlcipher.SQLiteDatabase

/**
 * VaultSchema — skema produksi SQLCipher dengan migrasi bernomor (user_version 1..5).
 * Dipindahkan ke native Kotlin agar `NativeVaultSession` dapat membuka dan
 * memverifikasi skema secara atomik tanpa mengekspos kunci ke WebView.
 */
object VaultSchema {

    fun applyLowMemoryPragmas(db: SQLiteDatabase) {
        try {
            db.rawExecSQL("PRAGMA cache_size = -1500;")
            db.rawExecSQL("PRAGMA mmap_size = 0;")
            db.rawExecSQL("PRAGMA temp_store = FILE;")
        } catch (_: Exception) {
            // Abaikan; default SQLite tetap berfungsi.
        }
    }

    fun ensureSchema(db: SQLiteDatabase) {
        db.rawExecSQL("PRAGMA foreign_keys = ON;")
        val cur = db.rawQuery("PRAGMA user_version", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

        val migrations: List<(SQLiteDatabase) -> Unit> = listOf(
            // v1 -> skema awal
            { d ->
                d.execSQL(
                    """CREATE TABLE IF NOT EXISTS groups (
                        id TEXT PRIMARY KEY, title TEXT NOT NULL, icon TEXT,
                        created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)"""
                )
                d.execSQL(
                    """CREATE TABLE IF NOT EXISTS entries (
                        id TEXT PRIMARY KEY, group_id TEXT NOT NULL, title TEXT NOT NULL,
                        domain TEXT, package_name TEXT,
                        created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
                        FOREIGN KEY(group_id) REFERENCES groups(id) ON DELETE CASCADE)"""
                )
                d.execSQL(
                    """CREATE TABLE IF NOT EXISTS fields (
                        id TEXT PRIMARY KEY, entry_id TEXT NOT NULL,
                        label TEXT NOT NULL, value TEXT NOT NULL, secret INTEGER NOT NULL DEFAULT 0,
                        position INTEGER NOT NULL DEFAULT 0,
                        FOREIGN KEY(entry_id) REFERENCES entries(id) ON DELETE CASCADE)"""
                )
                d.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_group ON entries(group_id)")
                d.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_domain ON entries(domain)")
                d.execSQL("CREATE INDEX IF NOT EXISTS idx_fields_entry ON fields(entry_id)")
            },
            // v2 -> catatan terenkripsi + jenis field
            { d ->
                d.execSQL("ALTER TABLE entries ADD COLUMN notes TEXT")
                d.execSQL("ALTER TABLE fields ADD COLUMN kind TEXT NOT NULL DEFAULT 'text'")
            },
            // v3 -> favorit
            { d ->
                d.execSQL("ALTER TABLE entries ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0")
            },
            // v4 -> tombstone untuk sinkron per-entri
            { d ->
                d.execSQL(
                    """CREATE TABLE IF NOT EXISTS deleted_entries (
                        id TEXT PRIMARY KEY, deleted_at INTEGER NOT NULL)"""
                )
                d.execSQL(
                    """CREATE TABLE IF NOT EXISTS deleted_groups (
                        id TEXT PRIMARY KEY, deleted_at INTEGER NOT NULL)"""
                )
            },
            // v5 -> passkey (WebAuthn discoverable credentials)
            { d ->
                d.execSQL(
                    """CREATE TABLE IF NOT EXISTS passkeys (
                        id TEXT PRIMARY KEY,
                        credential_id TEXT NOT NULL UNIQUE,
                        rp_id TEXT NOT NULL,
                        rp_name TEXT,
                        user_handle TEXT NOT NULL,
                        user_name TEXT NOT NULL,
                        user_display_name TEXT,
                        private_key_pkcs8 TEXT NOT NULL,
                        public_key_cose TEXT NOT NULL,
                        sign_count INTEGER NOT NULL DEFAULT 0,
                        entry_id TEXT,
                        created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
                        FOREIGN KEY(entry_id) REFERENCES entries(id) ON DELETE SET NULL,
                        UNIQUE(rp_id, user_handle))"""
                )
                d.execSQL("CREATE INDEX IF NOT EXISTS idx_passkeys_rp ON passkeys(rp_id)")
                d.execSQL(
                    """CREATE TABLE IF NOT EXISTS deleted_passkeys (
                        id TEXT PRIMARY KEY, deleted_at INTEGER NOT NULL)"""
                )
            }
        )

        for (v in cur until migrations.size) {
            db.rawExecSQL("BEGIN IMMEDIATE")
            try {
                migrations[v](db)
                db.rawExecSQL("PRAGMA user_version = ${v + 1}")
                db.rawExecSQL("COMMIT")
            } catch (e: Exception) {
                try {
                    db.rawExecSQL("ROLLBACK")
                } catch (_: Exception) {
                }
                throw e
            }
        }
    }
}
