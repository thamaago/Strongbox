package com.strongbox.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VaultDaoTest {

    private class FakeDbExecutor : VaultDao.DbExecutor {
        val groups = linkedMapOf<String, MutableMap<String, Any?>>()
        val entries = linkedMapOf<String, MutableMap<String, Any?>>()
        val fields = linkedMapOf<String, MutableMap<String, Any?>>()
        val deletedEntries = linkedMapOf<String, Long>()
        val deletedGroups = linkedMapOf<String, Long>()
        val passkeys = linkedMapOf<String, MutableMap<String, Any?>>()
        val deletedPasskeys = linkedMapOf<String, Long>()

        var failOnNextExecContaining: String? = null
        var inTx = false
        var txCommitted = false
        var rollbacks = 0
        private var snapshot: Snapshot? = null

        private data class Snapshot(
            val groups: LinkedHashMap<String, MutableMap<String, Any?>>,
            val entries: LinkedHashMap<String, MutableMap<String, Any?>>,
            val fields: LinkedHashMap<String, MutableMap<String, Any?>>,
            val deletedEntries: LinkedHashMap<String, Long>,
            val deletedGroups: LinkedHashMap<String, Long>,
            val passkeys: LinkedHashMap<String, MutableMap<String, Any?>>,
            val deletedPasskeys: LinkedHashMap<String, Long>,
        )

        private fun copyMap(src: Map<String, MutableMap<String, Any?>>) =
            LinkedHashMap(src.mapValues { it.value.toMutableMap() })

        override fun beginTransaction() {
            inTx = true
            txCommitted = false
            snapshot = Snapshot(
                copyMap(groups), copyMap(entries), copyMap(fields),
                LinkedHashMap(deletedEntries), LinkedHashMap(deletedGroups),
                copyMap(passkeys), LinkedHashMap(deletedPasskeys)
            )
        }

        override fun setTransactionSuccessful() {
            txCommitted = true
        }

        override fun endTransaction() {
            if (!txCommitted) {
                rollbacks++
                snapshot?.let {
                    groups.clear(); groups.putAll(it.groups)
                    entries.clear(); entries.putAll(it.entries)
                    fields.clear(); fields.putAll(it.fields)
                    deletedEntries.clear(); deletedEntries.putAll(it.deletedEntries)
                    deletedGroups.clear(); deletedGroups.putAll(it.deletedGroups)
                    passkeys.clear(); passkeys.putAll(it.passkeys)
                    deletedPasskeys.clear(); deletedPasskeys.putAll(it.deletedPasskeys)
                }
            }
            snapshot = null
            inTx = false
        }

        override fun exec(sql: String, args: Array<Any?>) {
            val s = sql.trim()
            failOnNextExecContaining?.let { needle ->
                if (s.contains(needle)) {
                    failOnNextExecContaining = null
                    throw RuntimeException("simulated_constraint_error")
                }
            }
            when {
                s.startsWith("INSERT INTO groups(") -> {
                    val id = args[0] as String
                    groups[id] = mutableMapOf(
                        "id" to id, "title" to args[1], "icon" to args[2],
                        "created_at" to args[3], "updated_at" to args[4]
                    )
                }
                s.startsWith("UPDATE groups SET title=?") -> {
                    groups[args[2] as String]?.let {
                        it["title"] = args[0]; it["updated_at"] = args[1]
                    }
                }
                s.startsWith("DELETE FROM groups WHERE id=?") -> {
                    groups.remove(args[0] as String)
                }
                s.startsWith("INSERT OR REPLACE INTO deleted_groups(") -> {
                    deletedGroups[args[0] as String] = (args[1] as Number).toLong()
                }
                s.startsWith("INSERT INTO entries(") -> {
                    val id = args[0] as String
                    entries[id] = mutableMapOf(
                        "id" to id, "group_id" to args[1], "title" to args[2],
                        "domain" to args[3], "package_name" to args[4], "notes" to args[5],
                        "favorite" to 0L, "created_at" to args[6], "updated_at" to args[7]
                    )
                }
                s.startsWith("UPDATE entries SET group_id=?, title=?") -> {
                    entries[args[6] as String]?.let {
                        it["group_id"] = args[0]; it["title"] = args[1]
                        it["domain"] = args[2]; it["package_name"] = args[3]
                        it["notes"] = args[4]; it["updated_at"] = args[5]
                    }
                }
                s.startsWith("UPDATE entries SET group_id=?, updated_at=? WHERE id IN") -> {
                    val gid = args[0] as String
                    val ts = args[1]
                    for (i in 2 until args.size) {
                        entries[args[i] as String]?.let { it["group_id"] = gid; it["updated_at"] = ts }
                    }
                }
                s.startsWith("UPDATE entries SET group_id=?, updated_at=? WHERE group_id=?") -> {
                    val newGid = args[0]; val ts = args[1]; val oldGid = args[2]
                    entries.values.filter { it["group_id"] == oldGid }.forEach {
                        it["group_id"] = newGid; it["updated_at"] = ts
                    }
                }
                s.startsWith("UPDATE entries SET favorite=?") -> {
                    entries[args[2] as String]?.let {
                        it["favorite"] = (args[0] as Number).toLong(); it["updated_at"] = args[1]
                    }
                }
                s.startsWith("DELETE FROM entries WHERE id IN") -> {
                    for (arg in args) {
                        val eid = arg as String
                        entries.remove(eid)
                        fields.entries.removeIf { it.value["entry_id"] == eid }
                    }
                }
                s.startsWith("DELETE FROM entries WHERE id=?") -> {
                    val eid = args[0] as String
                    entries.remove(eid)
                    fields.entries.removeIf { it.value["entry_id"] == eid }
                }
                s.startsWith("INSERT OR REPLACE INTO deleted_entries(") -> {
                    deletedEntries[args[0] as String] = (args[1] as Number).toLong()
                }
                s.startsWith("DELETE FROM deleted_entries WHERE id=?") -> {
                    deletedEntries.remove(args[0] as String)
                }
                s.startsWith("INSERT INTO fields(") -> {
                    val id = args[0] as String
                    fields[id] = mutableMapOf(
                        "id" to id, "entry_id" to args[1], "label" to args[2],
                        "value" to args[3], "secret" to (args[4] as Number).toLong(),
                        "position" to (args[5] as Number).toLong(), "kind" to args[6]
                    )
                }
                s.startsWith("DELETE FROM fields WHERE entry_id=?") -> {
                    val eid = args[0] as String
                    fields.entries.removeIf { it.value["entry_id"] == eid }
                }
                s.startsWith("DELETE FROM passkeys WHERE id=?") -> {
                    passkeys.remove(args[0] as String)
                }
                s.startsWith("INSERT OR REPLACE INTO deleted_passkeys(") -> {
                    deletedPasskeys[args[0] as String] = (args[1] as Number).toLong()
                }
                else -> throw AssertionError("Unexpected SQL: $s")
            }
        }

        private fun usernameFor(entryId: String): String? =
            fields.values
                .filter { it["entry_id"] == entryId && (it["secret"] as Long) == 0L && it["kind"] != "totp" }
                .sortedBy { it["position"] as Long }
                .firstOrNull()?.get("value") as? String

        override fun query(sql: String, args: Array<String?>): List<Map<String, Any?>> {
            val s = sql.trim()
            return when {
                s.startsWith("SELECT id, title, icon FROM groups") ->
                    groups.values.sortedBy { it["title"].toString() }.map { it.toMap() }
                s.startsWith("SELECT id FROM groups WHERE id=?") ->
                    groups[args[0]]?.let { listOf(mapOf("id" to it["id"])) } ?: emptyList()
                s.startsWith("SELECT g.id, g.title, g.icon, COUNT(e.id)") ->
                    groups.values.sortedBy { it["title"].toString() }.map { g ->
                        val c = entries.values.count { it["group_id"] == g["id"] }
                        g.toMap() + ("count" to c.toLong())
                    }
                s.contains("FROM entries WHERE group_id=?") ->
                    entries.values.filter { it["group_id"] == args[0] }
                        .sortedWith(compareByDescending<Map<String, Any?>> { it["favorite"] as Long }.thenBy { it["title"].toString() })
                        .map { it.toMap() + ("username" to usernameFor(it["id"] as String)) }
                s.contains("FROM entries WHERE favorite=1") ->
                    entries.values.filter { (it["favorite"] as Long) == 1L }
                        .sortedBy { it["title"].toString() }
                        .map { it.toMap() + ("username" to usernameFor(it["id"] as String)) }
                s.contains("WHERE title LIKE ? OR domain LIKE ?") -> {
                    val needle = (args[0] ?: "").removePrefix("%").removeSuffix("%").lowercase()
                    entries.values.filter { e ->
                        val u = usernameFor(e["id"] as String)?.lowercase() ?: ""
                        e["title"].toString().lowercase().contains(needle) ||
                            (e["domain"]?.toString()?.lowercase()?.contains(needle) == true) ||
                            u.contains(needle)
                    }.map { it.toMap() + ("username" to usernameFor(it["id"] as String)) }
                }
                s.contains("FROM entries WHERE id=?") ->
                    entries[args[0]]?.let { listOf(it.toMap()) } ?: emptyList()
                s.contains("FROM entries") ->
                    entries.values
                        .sortedWith(compareByDescending<Map<String, Any?>> { it["favorite"] as Long }.thenBy { it["title"].toString() })
                        .map { it.toMap() + ("username" to usernameFor(it["id"] as String)) }
                s.startsWith("SELECT id, value FROM fields WHERE entry_id=?") ->
                    fields.values.filter { it["entry_id"] == args[0] }
                        .map { mapOf("id" to it["id"], "value" to it["value"]) }
                s.startsWith("SELECT value FROM fields WHERE entry_id=? AND id=?") ->
                    fields.values.firstOrNull { it["entry_id"] == args[0] && it["id"] == args[1] }
                        ?.let { listOf(mapOf("value" to it["value"])) } ?: emptyList()
                s.startsWith("SELECT id, entry_id, label, value, secret, position, kind FROM fields WHERE entry_id=?") ->
                    fields.values.filter { it["entry_id"] == args[0] }
                        .sortedBy { it["position"] as Long }
                        .map { it.toMap() }
                s.contains("FROM passkeys WHERE rp_id=?") ->
                    passkeys.values.filter { it["rp_id"] == args[0] }.map { it.toMap() }
                s.contains("FROM passkeys WHERE credential_id=?") ->
                    passkeys.values.firstOrNull { it["credential_id"] == args[0] }?.let { listOf(it.toMap()) } ?: emptyList()
                s.startsWith("SELECT COUNT(*) AS n FROM passkeys") ->
                    listOf(mapOf("n" to passkeys.size.toLong()))
                s.contains("FROM passkeys") ->
                    passkeys.values.map { it.toMap() }
                else -> throw AssertionError("Unexpected query: $s")
            }
        }
    }

    @Test
    fun maskedGetEntryHidesSecretValuesAndRevealFieldReturnsValue() {
        val ex = FakeDbExecutor()
        val g = VaultDao.createGroup(ex, "Work", null)
        val entryId = VaultDao.saveEntry(
            ex,
            VaultDao.SaveEntryInput(
                id = null, groupId = g.id, title = "GitHub", domain = "github.com",
                packageName = null, notes = "note",
                fields = listOf(
                    VaultDao.FieldInput(label = "Username", value = "alice", secret = false),
                    VaultDao.FieldInput(label = "Password", value = "s3cr3t!", secret = true),
                )
            )
        )

        val listed = VaultDao.listEntries(ex, null)
        assertEquals(1, listed.size)
        assertEquals("alice", listed[0].username)

        val masked = VaultDao.getEntryMasked(ex, entryId)!!
        val userField = masked.fields.first { !it.secret }
        val passField = masked.fields.first { it.secret }
        assertEquals("alice", userField.value)
        assertNull(passField.value)
        assertTrue(passField.hasValue)

        assertEquals("s3cr3t!", VaultDao.revealField(ex, entryId, passField.id))
    }

    @Test
    fun saveEntryWithPreserveExistingKeepsMaskedSecret() {
        val ex = FakeDbExecutor()
        val g = VaultDao.createGroup(ex, "Personal", null)
        val entryId = VaultDao.saveEntry(
            ex,
            VaultDao.SaveEntryInput(
                id = null, groupId = g.id, title = "Mail", domain = "mail.example",
                packageName = null, notes = null,
                fields = listOf(VaultDao.FieldInput(label = "Password", value = "keep-me", secret = true))
            )
        )
        val passId = VaultDao.getEntryMasked(ex, entryId)!!.fields[0].id

        VaultDao.saveEntry(
            ex,
            VaultDao.SaveEntryInput(
                id = entryId, groupId = g.id, title = "Mail Updated", domain = "mail.example",
                packageName = null, notes = null,
                fields = listOf(
                    VaultDao.FieldInput(
                        id = passId, label = "Password", value = null, secret = true, preserveExisting = true
                    )
                )
            )
        )
        assertEquals("keep-me", VaultDao.revealField(ex, entryId, passId))
    }

    @Test
    fun searchMatchesTitleDomainAndUsernameAndFavoritesWork() {
        val ex = FakeDbExecutor()
        val g = VaultDao.createGroup(ex, "General", null)
        val id1 = VaultDao.saveEntry(
            ex,
            VaultDao.SaveEntryInput(
                id = null, groupId = g.id, title = "Bank", domain = "bank.id",
                packageName = null, notes = null,
                fields = listOf(VaultDao.FieldInput(label = "Username", value = "budi@mail.id", secret = false))
            )
        )
        VaultDao.setFavorite(ex, id1, true)

        assertEquals(1, VaultDao.searchEntries(ex, "budi").size)
        assertEquals(1, VaultDao.searchEntries(ex, "bank.id").size)
        assertEquals(1, VaultDao.listFavorites(ex).size)
    }

    @Test
    fun invalidIdsAndMissingGroupsAreRejected() {
        val ex = FakeDbExecutor()
        try {
            VaultDao.getEntryMasked(ex, "   ")
            fail("Expected InvalidArgumentException")
        } catch (_: VaultDao.InvalidArgumentException) {
        }

        val g = VaultDao.createGroup(ex, "Src", null)
        try {
            VaultDao.deleteGroup(ex, g.id, "missing-target")
            fail("Expected NotFoundException")
        } catch (_: VaultDao.NotFoundException) {
        }
    }

    @Test
    fun bulkDeleteRollsBackOnFailure() {
        val ex = FakeDbExecutor()
        val g = VaultDao.createGroup(ex, "Main", null)
        val id1 = VaultDao.saveEntry(
            ex,
            VaultDao.SaveEntryInput(null, g.id, "One", null, null, null, emptyList())
        )
        val id2 = VaultDao.saveEntry(
            ex,
            VaultDao.SaveEntryInput(null, g.id, "Two", null, null, null, emptyList())
        )

        ex.failOnNextExecContaining = "INSERT OR REPLACE INTO deleted_entries"
        try {
            VaultDao.bulkDeleteEntries(ex, listOf(id1, id2))
            fail("Expected simulated failure")
        } catch (_: RuntimeException) {
        }

        assertEquals(1, ex.rollbacks)
        assertEquals(2, VaultDao.listEntries(ex, null).size)
        assertTrue(ex.deletedEntries.isEmpty())
    }

    @Test
    fun passkeyMetadataOmitsPrivateKeyAndDeleteWritesTombstone() {
        val ex = FakeDbExecutor()
        ex.passkeys["pk1"] = mutableMapOf(
            "id" to "pk1", "credential_id" to "cred1", "rp_id" to "example.com",
            "rp_name" to "Example", "user_handle" to "u1", "user_name" to "alice",
            "user_display_name" to "Alice", "private_key_pkcs8" to "SECRET-KEY",
            "public_key_cose" to "PUB", "sign_count" to 3L, "entry_id" to null,
            "created_at" to 1L, "updated_at" to 2L
        )
        assertEquals(1, VaultDao.countPasskeys(ex))
        val meta = VaultDao.listPasskeys(ex, null).first()
        assertEquals("cred1", meta.credentialId)
        assertNotNull(VaultDao.findPasskeyByCredentialId(ex, "cred1"))

        VaultDao.deletePasskey(ex, "pk1")
        assertEquals(0, VaultDao.countPasskeys(ex))
        assertTrue(ex.deletedPasskeys.containsKey("pk1"))
    }
}
