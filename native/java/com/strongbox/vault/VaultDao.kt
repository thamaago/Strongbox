package com.strongbox.vault

import android.database.Cursor
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * VaultDao — lapisan akses data terstruktur dan terparameter (CP-041.2).
 *
 * KONTRAK KEAMANAN:
 *  - Tidak menerima SQL mentah dari pemanggil JS.
 *  - Seluruh query memakai parameter `?` (tidak ada konkatenasi input pengguna).
 *  - `listEntries()` dan `searchEntries()` tidak pernah mengembalikan field rahasia.
 *  - `getEntryMasked()` mem-mask seluruh field `secret = true` (`value = null`, `hasValue = true`).
 *  - `revealField()` mewajibkan pasangan `(entryId, fieldId)` eksplisit.
 *  - Operasi multi-statement dan bulk dijalankan dalam transaksi atomik.
 */
object VaultDao {

    class InvalidArgumentException(code: String = "invalid_argument") : IllegalArgumentException(code)
    class NotFoundException(code: String = "not_found") : IllegalStateException(code)

    /** Revisi data audit untuk membatalkan snapshot HIBP yang sudah basi akibat edit/hapus. */
    private val auditDataRevision = AtomicLong(0L)

    fun currentAuditDataRevision(): Long = auditDataRevision.get()

    internal fun bumpAuditDataRevision(): Long = auditDataRevision.incrementAndGet()

    /** Abstraksi tipis agar VaultDao dapat diuji secara unit di JVM tanpa native `.so`. */
    interface DbExecutor {
        fun exec(sql: String, args: Array<Any?> = emptyArray())
        fun query(sql: String, args: Array<String?> = emptyArray()): List<Map<String, Any?>>
        fun beginTransaction()
        fun setTransactionSuccessful()
        fun endTransaction()
    }

    private class SqlCipherExecutor(private val db: SQLiteDatabase) : DbExecutor {
        override fun exec(sql: String, args: Array<Any?>) {
            if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args)
        }

        override fun query(sql: String, args: Array<String?>): List<Map<String, Any?>> {
            val out = mutableListOf<Map<String, Any?>>()
            db.rawQuery(sql, args).use { c ->
                val cols = c.columnNames
                while (c.moveToNext()) {
                    val row = LinkedHashMap<String, Any?>(cols.size)
                    for (i in cols.indices) {
                        row[cols[i]] = when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> null
                            Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                            else -> c.getString(i)
                        }
                    }
                    out.add(row)
                }
            }
            return out
        }

        override fun beginTransaction() = db.beginTransaction()
        override fun setTransactionSuccessful() = db.setTransactionSuccessful()
        override fun endTransaction() = db.endTransaction()
    }

    fun executorFor(db: SQLiteDatabase): DbExecutor = SqlCipherExecutor(db)

    // ───────────────────────── Models ─────────────────────────

    data class GroupRow(val id: String, val title: String, val icon: String?)
    data class GroupCountRow(val id: String, val title: String, val icon: String?, val count: Int)
    data class EntryRow(
        val id: String,
        val groupId: String,
        val title: String,
        val domain: String?,
        val packageName: String?,
        val username: String?,
        val notes: String?,
        val favorite: Boolean,
        val createdAt: Long,
        val updatedAt: Long,
    )
    data class MaskedFieldRow(
        val id: String,
        val entryId: String,
        val label: String,
        val value: String?,
        val hasValue: Boolean,
        val secret: Boolean,
        val position: Int,
        val kind: String,
    )
    data class EntryWithMaskedFields(val entry: EntryRow, val fields: List<MaskedFieldRow>)
    data class FieldInput(
        val id: String? = null,
        val label: String,
        val value: String?,
        val secret: Boolean,
        val kind: String = "text",
        val preserveExisting: Boolean = false,
    )
    data class SaveEntryInput(
        val id: String?,
        val groupId: String,
        val title: String,
        val domain: String?,
        val packageName: String?,
        val notes: String?,
        val fields: List<FieldInput>,
    )
    data class PasskeyMetaRow(
        val id: String,
        val credentialId: String,
        val rpId: String,
        val rpName: String?,
        val userHandle: String,
        val userName: String,
        val userDisplayName: String?,
        val signCount: Long,
        val entryId: String?,
        val createdAt: Long,
        val updatedAt: Long,
    )

    // ───────────────────────── Validation ─────────────────────────

    private fun requireId(value: String?, field: String = "id"): String {
        val v = value?.trim()
        if (v.isNullOrEmpty() || v.length > 128) throw InvalidArgumentException("invalid_$field")
        return v
    }

    private fun requireNonBlank(value: String?, field: String): String {
        val v = value?.trim()
        if (v.isNullOrEmpty()) throw InvalidArgumentException("invalid_$field")
        return v
    }

    private fun requireIds(values: List<String>): List<String> {
        if (values.isEmpty()) return emptyList()
        return values.map { requireId(it, "id") }.distinct()
    }

    private fun normalizeKind(kind: String?): String = if (kind == "totp") "totp" else "text"

    private fun <T> inTransaction(ex: DbExecutor, block: () -> T): T {
        ex.beginTransaction()
        return try {
            val result = block()
            ex.setTransactionSuccessful()
            result
        } finally {
            try {
                ex.endTransaction()
            } catch (_: Exception) {
            }
        }
    }

    private fun now(): Long = System.currentTimeMillis()
    private fun uuid(): String = UUID.randomUUID().toString()

    // ───────────────────────── Mappers ─────────────────────────

    private fun Map<String, Any?>.str(key: String): String = this[key]?.toString() ?: ""
    private fun Map<String, Any?>.optStr(key: String): String? = this[key]?.toString()?.ifEmpty { null }
    private fun Map<String, Any?>.lng(key: String): Long = when (val v = this[key]) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull() ?: 0L
        else -> 0L
    }

    private fun mapEntry(r: Map<String, Any?>): EntryRow = EntryRow(
        id = r.str("id"),
        groupId = r.str("group_id"),
        title = r.str("title"),
        domain = r.optStr("domain"),
        packageName = r.optStr("package_name"),
        username = r.optStr("username"),
        notes = r.optStr("notes"),
        favorite = r.lng("favorite") == 1L,
        createdAt = r.lng("created_at"),
        updatedAt = r.lng("updated_at"),
    )

    private fun mapPasskey(r: Map<String, Any?>): PasskeyMetaRow = PasskeyMetaRow(
        id = r.str("id"),
        credentialId = r.str("credential_id"),
        rpId = r.str("rp_id"),
        rpName = r.optStr("rp_name"),
        userHandle = r.str("user_handle"),
        userName = r.str("user_name"),
        userDisplayName = r.optStr("user_display_name"),
        signCount = r.lng("sign_count"),
        entryId = r.optStr("entry_id"),
        createdAt = r.lng("created_at"),
        updatedAt = r.lng("updated_at"),
    )

    // ───────────────────────── Groups ─────────────────────────

    fun listGroups(ex: DbExecutor): List<GroupRow> =
        ex.query("SELECT id, title, icon FROM groups ORDER BY title").map { r ->
            GroupRow(r.str("id"), r.str("title"), r.optStr("icon"))
        }

    fun listGroupsWithCounts(ex: DbExecutor): List<GroupCountRow> =
        ex.query(
            """SELECT g.id, g.title, g.icon, COUNT(e.id) AS count
               FROM groups g LEFT JOIN entries e ON e.group_id = g.id
               GROUP BY g.id ORDER BY g.title"""
        ).map { r ->
            GroupCountRow(r.str("id"), r.str("title"), r.optStr("icon"), r.lng("count").toInt())
        }

    fun createGroup(ex: DbExecutor, title: String, icon: String?): GroupRow {
        val cleanTitle = requireNonBlank(title, "title")
        val cleanIcon = icon?.trim()?.ifEmpty { null }
        val id = uuid()
        val ts = now()
        ex.exec(
            "INSERT INTO groups(id, title, icon, created_at, updated_at) VALUES(?, ?, ?, ?, ?)",
            arrayOf(id, cleanTitle, cleanIcon, ts, ts)
        )
        return GroupRow(id, cleanTitle, cleanIcon)
    }

    fun renameGroup(ex: DbExecutor, id: String, title: String) {
        val cleanId = requireId(id)
        val cleanTitle = requireNonBlank(title, "title")
        ex.exec(
            "UPDATE groups SET title=?, updated_at=? WHERE id=?",
            arrayOf(cleanTitle, now(), cleanId)
        )
    }

    fun deleteGroup(ex: DbExecutor, id: String, reassignToId: String) {
        val cleanId = requireId(id)
        val cleanTarget = requireId(reassignToId, "reassignToId")
        if (cleanId == cleanTarget) return
        val ts = now()
        inTransaction(ex) {
            val targetExists = ex.query("SELECT id FROM groups WHERE id=?", arrayOf(cleanTarget))
            if (targetExists.isEmpty()) throw NotFoundException("group_not_found")
            ex.exec(
                "UPDATE entries SET group_id=?, updated_at=? WHERE group_id=?",
                arrayOf(cleanTarget, ts, cleanId)
            )
            ex.exec("DELETE FROM groups WHERE id=?", arrayOf(cleanId))
            ex.exec(
                "INSERT OR REPLACE INTO deleted_groups(id, deleted_at) VALUES(?, ?)",
                arrayOf(cleanId, ts)
            )
        }
    }

    // ───────────────────────── Entries & Fields ─────────────────────────

    private const val USERNAME_SUBQUERY =
        "(SELECT f.value FROM fields f WHERE f.entry_id = entries.id AND f.secret = 0 AND f.kind <> 'totp' ORDER BY f.position LIMIT 1)"

    fun listEntries(ex: DbExecutor, groupId: String?): List<EntryRow> {
        val rows = if (!groupId.isNullOrBlank()) {
            val cleanGroupId = requireId(groupId, "groupId")
            ex.query(
                "SELECT id, group_id, title, domain, package_name, notes, favorite, created_at, updated_at, $USERNAME_SUBQUERY AS username FROM entries WHERE group_id=? ORDER BY favorite DESC, title",
                arrayOf(cleanGroupId)
            )
        } else {
            ex.query(
                "SELECT id, group_id, title, domain, package_name, notes, favorite, created_at, updated_at, $USERNAME_SUBQUERY AS username FROM entries ORDER BY favorite DESC, title"
            )
        }
        return rows.map(::mapEntry)
    }

    fun listFavorites(ex: DbExecutor): List<EntryRow> =
        ex.query(
            "SELECT id, group_id, title, domain, package_name, notes, favorite, created_at, updated_at, $USERNAME_SUBQUERY AS username FROM entries WHERE favorite=1 ORDER BY title"
        ).map(::mapEntry)

    fun searchEntries(ex: DbExecutor, term: String): List<EntryRow> {
        val clean = term.trim()
        if (clean.isEmpty()) return listEntries(ex, null)
        val like = "%$clean%"
        return ex.query(
            """SELECT id, group_id, title, domain, package_name, notes, favorite, created_at, updated_at,
                      $USERNAME_SUBQUERY AS username
               FROM entries
               WHERE title LIKE ? OR domain LIKE ? OR $USERNAME_SUBQUERY LIKE ?
               ORDER BY favorite DESC, title LIMIT 100""",
            arrayOf(like, like, like)
        ).map(::mapEntry)
    }

    /** Mengembalikan entri dengan seluruh field `secret = true` di-mask (`value = null`). */
    fun getEntryMasked(ex: DbExecutor, id: String): EntryWithMaskedFields? {
        val cleanId = requireId(id)
        val rows = ex.query(
            "SELECT id, group_id, title, domain, package_name, notes, favorite, created_at, updated_at FROM entries WHERE id=?",
            arrayOf(cleanId)
        )
        if (rows.isEmpty()) return null
        val entry = mapEntry(rows[0])
        val fieldRows = ex.query(
            "SELECT id, entry_id, label, value, secret, position, kind FROM fields WHERE entry_id=? ORDER BY position",
            arrayOf(cleanId)
        ).map { r ->
            val rawVal = r["value"]?.toString() ?: ""
            val isSecret = r.lng("secret") == 1L
            MaskedFieldRow(
                id = r.str("id"),
                entryId = r.str("entry_id"),
                label = r.str("label"),
                value = if (isSecret) null else rawVal,
                hasValue = rawVal.isNotEmpty(),
                secret = isSecret,
                position = r.lng("position").toInt(),
                kind = normalizeKind(r.optStr("kind")),
            )
        }
        return EntryWithMaskedFields(entry, fieldRows)
    }

    /** Pengungkapan eksplisit satu field rahasia berdasarkan `(entryId, fieldId)`. */
    fun revealField(ex: DbExecutor, entryId: String, fieldId: String): String {
        val cleanEntryId = requireId(entryId, "entryId")
        val cleanFieldId = requireId(fieldId, "fieldId")
        val rows = ex.query(
            "SELECT value FROM fields WHERE entry_id=? AND id=? LIMIT 1",
            arrayOf(cleanEntryId, cleanFieldId)
        )
        if (rows.isEmpty()) throw NotFoundException("field_not_found")
        return rows[0]["value"]?.toString() ?: ""
    }

    fun setFavorite(ex: DbExecutor, id: String, favorite: Boolean) {
        val cleanId = requireId(id)
        ex.exec(
            "UPDATE entries SET favorite=?, updated_at=? WHERE id=?",
            arrayOf(if (favorite) 1 else 0, now(), cleanId)
        )
    }

    fun saveEntry(ex: DbExecutor, input: SaveEntryInput): String {
        val cleanGroupId = requireId(input.groupId, "groupId")
        val cleanTitle = requireNonBlank(input.title, "title")
        val cleanDomain = input.domain?.trim()?.ifEmpty { null }
        val cleanPkg = input.packageName?.trim()?.ifEmpty { null }
        val cleanNotes = input.notes?.trim()?.ifEmpty { null }
        val id = if (!input.id.isNullOrBlank()) requireId(input.id) else uuid()
        val ts = now()

        inTransaction(ex) {
            val existingValues: Map<String, String> = if (!input.id.isNullOrBlank()) {
                ex.query("SELECT id, value FROM fields WHERE entry_id=?", arrayOf(id))
                    .associate { it.str("id") to (it["value"]?.toString() ?: "") }
            } else {
                emptyMap()
            }

            if (!input.id.isNullOrBlank()) {
                ex.exec(
                    "UPDATE entries SET group_id=?, title=?, domain=?, package_name=?, notes=?, updated_at=? WHERE id=?",
                    arrayOf(cleanGroupId, cleanTitle, cleanDomain, cleanPkg, cleanNotes, ts, id)
                )
                ex.exec("DELETE FROM fields WHERE entry_id=?", arrayOf(id))
            } else {
                ex.exec(
                    "INSERT INTO entries(id, group_id, title, domain, package_name, notes, created_at, updated_at) VALUES(?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf(id, cleanGroupId, cleanTitle, cleanDomain, cleanPkg, cleanNotes, ts, ts)
                )
            }

            var pos = 0
            for (f in input.fields) {
                val label = f.label.trim()
                if (label.isEmpty()) continue
                val resolvedValue = when {
                    f.preserveExisting && f.id != null && existingValues.containsKey(f.id) ->
                        existingValues[f.id] ?: ""
                    f.value != null -> f.value
                    else -> continue
                }
                if (resolvedValue.isEmpty() && !f.preserveExisting) continue
                val fieldId = if (!f.id.isNullOrBlank()) requireId(f.id, "fieldId") else uuid()
                ex.exec(
                    "INSERT INTO fields(id, entry_id, label, value, secret, position, kind) VALUES(?, ?, ?, ?, ?, ?, ?)",
                    arrayOf(fieldId, id, label, resolvedValue, if (f.secret) 1 else 0, pos++, normalizeKind(f.kind))
                )
            }
            ex.exec("DELETE FROM deleted_entries WHERE id=?", arrayOf(id))
        }
        bumpAuditDataRevision()
        return id
    }

    fun deleteEntry(ex: DbExecutor, id: String) {
        val cleanId = requireId(id)
        val ts = now()
        inTransaction(ex) {
            ex.exec("DELETE FROM entries WHERE id=?", arrayOf(cleanId))
            ex.exec(
                "INSERT OR REPLACE INTO deleted_entries(id, deleted_at) VALUES(?, ?)",
                arrayOf(cleanId, ts)
            )
        }
        bumpAuditDataRevision()
    }

    fun bulkMoveEntries(ex: DbExecutor, ids: List<String>, groupId: String) {
        val cleanIds = requireIds(ids)
        if (cleanIds.isEmpty()) return
        val cleanGroupId = requireId(groupId, "groupId")
        val ts = now()
        inTransaction(ex) {
            val groupExists = ex.query("SELECT id FROM groups WHERE id=?", arrayOf(cleanGroupId))
            if (groupExists.isEmpty()) throw NotFoundException("group_not_found")
            val placeholders = cleanIds.joinToString(",") { "?" }
            val args = Array<Any?>(cleanIds.size + 2) { null }
            args[0] = cleanGroupId
            args[1] = ts
            for (i in cleanIds.indices) args[i + 2] = cleanIds[i]
            ex.exec("UPDATE entries SET group_id=?, updated_at=? WHERE id IN ($placeholders)", args)
        }
    }

    fun bulkDeleteEntries(ex: DbExecutor, ids: List<String>) {
        val cleanIds = requireIds(ids)
        if (cleanIds.isEmpty()) return
        val ts = now()
        inTransaction(ex) {
            val placeholders = cleanIds.joinToString(",") { "?" }
            ex.exec(
                "DELETE FROM entries WHERE id IN ($placeholders)",
                Array<Any?>(cleanIds.size) { cleanIds[it] }
            )
            for (id in cleanIds) {
                ex.exec(
                    "INSERT OR REPLACE INTO deleted_entries(id, deleted_at) VALUES(?, ?)",
                    arrayOf(id, ts)
                )
            }
        }
        bumpAuditDataRevision()
    }

    /** Internal native-only: dibaca langsung oleh NativeSecurityAudit, tidak diekspos ke JS. */
    internal fun listAuditCandidatesForNative(ex: DbExecutor): List<NativeSecurityAudit.AuditCandidate> =
        ex.query(
            """SELECT e.id AS entry_id, e.title AS entry_title, f.label AS label, f.value AS value
               FROM fields f JOIN entries e ON e.id = f.entry_id
               WHERE f.secret = 1 AND f.kind <> 'totp'
               ORDER BY e.title, f.position"""
        ).map { r ->
            NativeSecurityAudit.AuditCandidate(
                entryId = r.str("entry_id"),
                entryTitle = r.str("entry_title"),
                label = r.str("label"),
                value = r.str("value"),
            )
        }

    /** Internal native-only: dibaca langsung oleh NativeTotp, tidak diekspos ke JS. */
    internal fun getTotpSecretForNative(ex: DbExecutor, entryId: String, fieldId: String): String {
        val cleanEntryId = requireId(entryId, "entryId")
        val cleanFieldId = requireId(fieldId, "fieldId")
        val rows = ex.query(
            "SELECT value, kind FROM fields WHERE entry_id=? AND id=? LIMIT 1",
            arrayOf(cleanEntryId, cleanFieldId)
        )
        if (rows.isEmpty()) throw NotFoundException("field_not_found")
        if (rows[0].optStr("kind") != "totp") throw InvalidArgumentException("not_totp_field")
        return rows[0]["value"]?.toString() ?: throw InvalidArgumentException("invalid_totp")
    }

    // ───────────────────────── Passkeys (metadata only) ─────────────────────────

    private const val PASSKEY_META_COLS =
        "id, credential_id, rp_id, rp_name, user_handle, user_name, user_display_name, sign_count, entry_id, created_at, updated_at"

    fun listPasskeys(ex: DbExecutor, rpId: String?): List<PasskeyMetaRow> {
        val rows = if (!rpId.isNullOrBlank()) {
            ex.query(
                "SELECT $PASSKEY_META_COLS FROM passkeys WHERE rp_id=? ORDER BY updated_at DESC",
                arrayOf(rpId.trim())
            )
        } else {
            ex.query("SELECT $PASSKEY_META_COLS FROM passkeys ORDER BY rp_id, user_name")
        }
        return rows.map(::mapPasskey)
    }

    fun findPasskeyByCredentialId(ex: DbExecutor, credentialId: String): PasskeyMetaRow? {
        val cleanCred = requireId(credentialId, "credentialId")
        val rows = ex.query(
            "SELECT $PASSKEY_META_COLS FROM passkeys WHERE credential_id=?",
            arrayOf(cleanCred)
        )
        return rows.firstOrNull()?.let(::mapPasskey)
    }

    fun countPasskeys(ex: DbExecutor): Int =
        ex.query("SELECT COUNT(*) AS n FROM passkeys").firstOrNull()?.lng("n")?.toInt() ?: 0

    fun deletePasskey(ex: DbExecutor, id: String) {
        val cleanId = requireId(id)
        val ts = now()
        inTransaction(ex) {
            ex.exec("DELETE FROM passkeys WHERE id=?", arrayOf(cleanId))
            ex.exec(
                "INSERT OR REPLACE INTO deleted_passkeys(id, deleted_at) VALUES(?, ?)",
                arrayOf(cleanId, ts)
            )
        }
    }
}
