package com.strongbox.vault

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/**
 * NativeMergeEngine — merge sinkron per-entri langsung di native Kotlin (CP-041.2).
 *
 * Seluruh operasi ATTACH, transaksi LWW, tombstone, merge passkey, dan DETACH
 * dijalankan di bawah `NativeVaultSession`. WebView TIDAK dapat memilih path
 * berkas sembarang: engine selalu memakai lokasi staging privat internal
 * `filesDir/merge/remote.db`.
 */
object NativeMergeEngine {

    private const val REMOTE_ALIAS = "remote"
    private const val MERGE_DIR = "merge"
    private const val STAGED_FILE = "remote.db"

    data class MergeReport(
        val entriesFromRemote: Int = 0,
        val entriesKeptLocal: Int = 0,
        val entriesDeleted: Int = 0,
        val groupsFromRemote: Int = 0,
        val conflicts: Int = 0,
        val passkeysFromRemote: Int = 0,
        val passkeysDeleted: Int = 0,
    )

    internal fun validateStagedFile(mergeDir: File, candidate: File): File {
        val expected = File(mergeDir, STAGED_FILE).canonicalPath
        val actual = try {
            candidate.canonicalPath
        } catch (_: Exception) {
            throw SecurityException("path_not_allowed")
        }
        if (actual != expected) throw SecurityException("path_not_allowed")
        val f = File(actual)
        if (!f.exists() || !f.isFile) throw IllegalArgumentException("no_staged_db")
        return f
    }

    fun mergeRemoteIntoLocal(context: Context): MergeReport {
        val mergeDir = File(context.filesDir, MERGE_DIR)
        val staged = validateStagedFile(mergeDir, File(mergeDir, STAGED_FILE))
        NativeVaultSession.attachRemote(context, staged.absolutePath, REMOTE_ALIAS)
        return try {
            NativeVaultSession.withDatabase { db ->
                executeMergeTransaction(db)
            }
        } finally {
            try {
                NativeVaultSession.detachRemote(REMOTE_ALIAS)
            } catch (_: Exception) {
                // Jangan tinggalkan koneksi dengan lampiran remote menggantung.
                NativeVaultSession.lock()
            }
        }
    }

    private fun executeMergeTransaction(db: SQLiteDatabase): MergeReport {
        val remoteHasTombstones = tableExists(db, REMOTE_ALIAS, "deleted_entries")
        var entriesFromRemote = 0
        var entriesKeptLocal = 0
        var entriesDeleted = 0
        var groupsFromRemote = 0
        var conflicts = 0
        var passkeysFromRemote = 0
        var passkeysDeleted = 0

        db.rawExecSQL("BEGIN IMMEDIATE")
        try {
            // 1. Groups
            val newGroups = queryStringList(
                db,
                """SELECT r.id FROM $REMOTE_ALIAS.groups r
                   LEFT JOIN main.groups l ON l.id = r.id
                   WHERE (l.id IS NULL OR r.updated_at > l.updated_at)
                     AND NOT EXISTS (
                       SELECT 1 FROM main.deleted_groups d
                       WHERE d.id = r.id AND d.deleted_at >= r.updated_at)"""
            )
            for (gid in newGroups) {
                db.execSQL(
                    """INSERT OR REPLACE INTO main.groups(id,title,icon,created_at,updated_at)
                       SELECT id,title,icon,created_at,updated_at FROM $REMOTE_ALIAS.groups WHERE id=?""",
                    arrayOf(gid)
                )
            }
            groupsFromRemote = newGroups.size

            val fallbackGroupId = db.rawQuery(
                "SELECT id FROM main.groups ORDER BY created_at LIMIT 1", null
            ).use { c -> if (c.moveToFirst()) c.getString(0) else null }

            // 2. Entries & fields
            val incoming = mutableListOf<Pair<String, Boolean>>()
            db.rawQuery(
                """SELECT r.id AS id, CASE WHEN l.id IS NULL THEN 0 ELSE 1 END AS both
                   FROM $REMOTE_ALIAS.entries r
                   LEFT JOIN main.entries l ON l.id = r.id
                   WHERE (l.id IS NULL OR r.updated_at > l.updated_at)
                     AND NOT EXISTS (
                       SELECT 1 FROM main.deleted_entries d
                       WHERE d.id = r.id AND d.deleted_at >= r.updated_at)""",
                null
            ).use { c ->
                while (c.moveToNext()) incoming.add(c.getString(0) to (c.getInt(1) == 1))
            }

            for ((eid, both) in incoming) {
                db.execSQL("DELETE FROM main.fields WHERE entry_id=?", arrayOf(eid))
                db.execSQL("DELETE FROM main.entries WHERE id=?", arrayOf(eid))
                db.execSQL(
                    """INSERT INTO main.entries(id,group_id,title,domain,package_name,notes,favorite,created_at,updated_at)
                       SELECT id,
                              CASE WHEN EXISTS (SELECT 1 FROM main.groups g WHERE g.id = $REMOTE_ALIAS.entries.group_id)
                                   THEN group_id ELSE ? END,
                              title,domain,package_name,notes,favorite,created_at,updated_at
                       FROM $REMOTE_ALIAS.entries WHERE id=?""",
                    arrayOf(fallbackGroupId, eid)
                )
                db.execSQL(
                    """INSERT INTO main.fields(id,entry_id,label,value,secret,position,kind)
                       SELECT id,entry_id,label,value,secret,position,kind FROM $REMOTE_ALIAS.fields WHERE entry_id=?""",
                    arrayOf(eid)
                )
                if (both) conflicts++
            }
            entriesFromRemote = incoming.size

            entriesKeptLocal = db.rawQuery(
                """SELECT COUNT(*) AS n FROM main.entries l
                   JOIN $REMOTE_ALIAS.entries r ON r.id = l.id
                   WHERE l.updated_at > r.updated_at""",
                null
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

            // 3. Remote tombstones
            if (remoteHasTombstones) {
                val delIds = queryStringList(
                    db,
                    """SELECT d.id FROM $REMOTE_ALIAS.deleted_entries d
                       JOIN main.entries l ON l.id = d.id
                       WHERE d.deleted_at > l.updated_at"""
                )
                for (did in delIds) {
                    db.execSQL("DELETE FROM main.entries WHERE id=?", arrayOf(did))
                    db.execSQL(
                        "INSERT OR REPLACE INTO main.deleted_entries(id,deleted_at) SELECT id,deleted_at FROM $REMOTE_ALIAS.deleted_entries WHERE id=?",
                        arrayOf(did)
                    )
                }
                entriesDeleted = delIds.size

                db.execSQL(
                    "INSERT OR IGNORE INTO main.deleted_entries(id,deleted_at) SELECT id,deleted_at FROM $REMOTE_ALIAS.deleted_entries"
                )
                if (tableExists(db, REMOTE_ALIAS, "deleted_groups")) {
                    db.execSQL(
                        "INSERT OR IGNORE INTO main.deleted_groups(id,deleted_at) SELECT id,deleted_at FROM $REMOTE_ALIAS.deleted_groups"
                    )
                }
            }

            // 4. Passkeys
            if (tableExists(db, REMOTE_ALIAS, "passkeys")) {
                val remoteHasPkTombstones = tableExists(db, REMOTE_ALIAS, "deleted_passkeys")
                val incomingPk = queryStringList(
                    db,
                    """SELECT r.credential_id FROM $REMOTE_ALIAS.passkeys r
                       LEFT JOIN main.passkeys l ON l.credential_id = r.credential_id
                       WHERE (l.credential_id IS NULL OR r.updated_at > l.updated_at)
                         AND NOT EXISTS (
                           SELECT 1 FROM main.deleted_passkeys d
                           WHERE d.id = r.id AND d.deleted_at >= r.updated_at)"""
                )
                for (cid in incomingPk) {
                    db.execSQL(
                        """DELETE FROM main.passkeys WHERE credential_id=?
                           OR (rp_id, user_handle) IN (SELECT rp_id, user_handle FROM $REMOTE_ALIAS.passkeys WHERE credential_id=?)""",
                        arrayOf(cid, cid)
                    )
                    db.execSQL(
                        """INSERT INTO main.passkeys(
                             id, credential_id, rp_id, rp_name, user_handle, user_name, user_display_name,
                             private_key_pkcs8, public_key_cose, sign_count, entry_id, created_at, updated_at)
                           SELECT id, credential_id, rp_id, rp_name, user_handle, user_name, user_display_name,
                             private_key_pkcs8, public_key_cose, sign_count, entry_id, created_at, updated_at
                           FROM $REMOTE_ALIAS.passkeys WHERE credential_id=?""",
                        arrayOf(cid)
                    )
                }
                passkeysFromRemote = incomingPk.size

                db.execSQL(
                    """UPDATE main.passkeys SET sign_count = MAX(sign_count, COALESCE(
                         (SELECT r.sign_count FROM $REMOTE_ALIAS.passkeys r WHERE r.credential_id = main.passkeys.credential_id), 0))"""
                )

                if (remoteHasPkTombstones) {
                    val delPk = queryStringList(
                        db,
                        """SELECT d.id FROM $REMOTE_ALIAS.deleted_passkeys d
                           JOIN main.passkeys l ON l.id = d.id
                           WHERE d.deleted_at > l.updated_at"""
                    )
                    for (pid in delPk) db.execSQL("DELETE FROM main.passkeys WHERE id=?", arrayOf(pid))
                    passkeysDeleted = delPk.size
                    db.execSQL(
                        "INSERT OR IGNORE INTO main.deleted_passkeys(id,deleted_at) SELECT id,deleted_at FROM $REMOTE_ALIAS.deleted_passkeys"
                    )
                }
            }

            db.rawExecSQL("COMMIT")
            if (entriesFromRemote > 0 || entriesDeleted > 0) {
                VaultDao.bumpAuditDataRevision()
            }
            return MergeReport(
                entriesFromRemote = entriesFromRemote,
                entriesKeptLocal = entriesKeptLocal,
                entriesDeleted = entriesDeleted,
                groupsFromRemote = groupsFromRemote,
                conflicts = conflicts,
                passkeysFromRemote = passkeysFromRemote,
                passkeysDeleted = passkeysDeleted,
            )
        } catch (e: Exception) {
            try {
                db.rawExecSQL("ROLLBACK")
            } catch (_: Exception) {
            }
            throw e
        }
    }

    private fun queryStringList(db: SQLiteDatabase, sql: String): List<String> {
        val out = mutableListOf<String>()
        db.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    private fun tableExists(db: SQLiteDatabase, schema: String, table: String): Boolean =
        try {
            db.rawQuery(
                "SELECT COUNT(*) AS n FROM $schema.sqlite_master WHERE type='table' AND name=?",
                arrayOf(table)
            ).use { c -> c.moveToFirst() && c.getInt(0) > 0 }
        } catch (_: Exception) {
            false
        }
}
