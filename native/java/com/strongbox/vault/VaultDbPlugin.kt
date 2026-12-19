package com.strongbox.vault

import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin

/**
 * VaultDbPlugin — API database native terstruktur (CP-041.2).
 *
 * Menggantikan `SqlCipherPlugin` generik (`execute`/`query`).
 * Seluruh operasi dieksekusi di bawah `NativeVaultSession.withDatabase`
 * dan tidak pernah mengembalikan SQL mentah, DEK, atau private key passkey.
 */
@CapacitorPlugin(name = "VaultDb")
class VaultDbPlugin : Plugin() {

    private fun runDb(call: PluginCall, block: (VaultDao.DbExecutor) -> JSObject) {
        try {
            val result = NativeVaultSession.withDatabase { db ->
                block(VaultDao.executorFor(db))
            }
            call.resolve(result)
        } catch (_: NativeVaultSession.VaultLockedException) {
            call.reject("vault_locked")
        } catch (e: VaultDao.InvalidArgumentException) {
            call.reject(e.message ?: "invalid_argument")
        } catch (e: VaultDao.NotFoundException) {
            call.reject(e.message ?: "not_found")
        } catch (_: SecurityException) {
            call.reject("path_not_allowed")
        } catch (_: Exception) {
            call.reject("db_error")
        }
    }

    // ───────────────────────── Lifecycle / Sync ─────────────────────────

    @PluginMethod
    fun isOpen(call: PluginCall) {
        call.resolve(JSObject().put("open", NativeVaultSession.isDbOpen()))
    }

    @PluginMethod
    fun flush(call: PluginCall) {
        NativeVaultSession.flush()
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun mergeRemoteVault(call: PluginCall) {
        val path = call.getString("path") ?: return call.reject("invalid_argument")
        try {
            val r = NativeMergeEngine.mergeRemoteIntoLocal(context, path)
            call.resolve(
                JSObject()
                    .put("entriesFromRemote", r.entriesFromRemote)
                    .put("entriesKeptLocal", r.entriesKeptLocal)
                    .put("entriesDeleted", r.entriesDeleted)
                    .put("groupsFromRemote", r.groupsFromRemote)
                    .put("conflicts", r.conflicts)
                    .put("passkeysFromRemote", r.passkeysFromRemote)
                    .put("passkeysDeleted", r.passkeysDeleted)
            )
        } catch (_: NativeVaultSession.VaultLockedException) {
            call.reject("vault_locked")
        } catch (_: SecurityException) {
            call.reject("path_not_allowed")
        } catch (_: Exception) {
            call.reject("merge_failed")
        }
    }

    // ───────────────────────── Groups ─────────────────────────

    @PluginMethod
    fun listGroups(call: PluginCall) = runDb(call) { ex ->
        val arr = JSArray()
        for (g in VaultDao.listGroups(ex)) {
            arr.put(JSObject().put("id", g.id).put("title", g.title).put("icon", g.icon))
        }
        JSObject().put("groups", arr)
    }

    @PluginMethod
    fun listGroupsWithCounts(call: PluginCall) = runDb(call) { ex ->
        val arr = JSArray()
        for (g in VaultDao.listGroupsWithCounts(ex)) {
            arr.put(
                JSObject()
                    .put("id", g.id)
                    .put("title", g.title)
                    .put("icon", g.icon)
                    .put("count", g.count)
            )
        }
        JSObject().put("groups", arr)
    }

    @PluginMethod
    fun createGroup(call: PluginCall) = runDb(call) { ex ->
        val g = VaultDao.createGroup(ex, call.getString("title") ?: "", call.getString("icon"))
        JSObject().put("group", JSObject().put("id", g.id).put("title", g.title).put("icon", g.icon))
    }

    @PluginMethod
    fun renameGroup(call: PluginCall) = runDb(call) { ex ->
        VaultDao.renameGroup(ex, call.getString("id") ?: "", call.getString("title") ?: "")
        JSObject().put("ok", true)
    }

    @PluginMethod
    fun deleteGroup(call: PluginCall) = runDb(call) { ex ->
        VaultDao.deleteGroup(
            ex,
            call.getString("id") ?: "",
            call.getString("reassignToId") ?: ""
        )
        JSObject().put("ok", true)
    }

    // ───────────────────────── Entries & Fields ─────────────────────────

    private fun entryToJson(e: VaultDao.EntryRow): JSObject = JSObject()
        .put("id", e.id)
        .put("groupId", e.groupId)
        .put("title", e.title)
        .put("domain", e.domain)
        .put("packageName", e.packageName)
        .put("username", e.username)
        .put("notes", e.notes)
        .put("favorite", e.favorite)
        .put("createdAt", e.createdAt)
        .put("updatedAt", e.updatedAt)

    @PluginMethod
    fun listEntries(call: PluginCall) = runDb(call) { ex ->
        val arr = JSArray()
        for (e in VaultDao.listEntries(ex, call.getString("groupId"))) arr.put(entryToJson(e))
        JSObject().put("entries", arr)
    }

    @PluginMethod
    fun listFavorites(call: PluginCall) = runDb(call) { ex ->
        val arr = JSArray()
        for (e in VaultDao.listFavorites(ex)) arr.put(entryToJson(e))
        JSObject().put("entries", arr)
    }

    @PluginMethod
    fun searchEntries(call: PluginCall) = runDb(call) { ex ->
        val arr = JSArray()
        for (e in VaultDao.searchEntries(ex, call.getString("term") ?: "")) arr.put(entryToJson(e))
        JSObject().put("entries", arr)
    }

    @PluginMethod
    fun getEntry(call: PluginCall) = runDb(call) { ex ->
        val res = VaultDao.getEntryMasked(ex, call.getString("id") ?: "")
            ?: return@runDb JSObject().put("entry", null as Any?)
        val eJson = entryToJson(res.entry)
        val fArr = JSArray()
        for (f in res.fields) {
            fArr.put(
                JSObject()
                    .put("id", f.id)
                    .put("entryId", f.entryId)
                    .put("label", f.label)
                    .put("value", f.value as Any?)
                    .put("hasValue", f.hasValue)
                    .put("secret", f.secret)
                    .put("position", f.position)
                    .put("kind", f.kind)
            )
        }
        eJson.put("fields", fArr)
        JSObject().put("entry", eJson)
    }

    @PluginMethod
    fun revealField(call: PluginCall) = runDb(call) { ex ->
        val value = VaultDao.revealField(
            ex,
            call.getString("entryId") ?: "",
            call.getString("fieldId") ?: ""
        )
        JSObject().put("value", value)
    }

    @PluginMethod
    fun saveEntry(call: PluginCall) = runDb(call) { ex ->
        val rawFields = call.getArray("fields", JSArray()) ?: JSArray()
        val fields = mutableListOf<VaultDao.FieldInput>()
        for (i in 0 until rawFields.length()) {
            val obj = rawFields.optJSONObject(i) ?: continue
            fields.add(
                VaultDao.FieldInput(
                    id = obj.optString("id").ifEmpty { null },
                    label = obj.optString("label"),
                    value = if (obj.isNull("value")) null else obj.optString("value"),
                    secret = obj.optBoolean("secret", false),
                    kind = obj.optString("kind", "text"),
                    preserveExisting = obj.optBoolean("preserveExisting", false),
                )
            )
        }
        val id = VaultDao.saveEntry(
            ex,
            VaultDao.SaveEntryInput(
                id = call.getString("id"),
                groupId = call.getString("groupId") ?: "",
                title = call.getString("title") ?: "",
                domain = call.getString("domain"),
                packageName = call.getString("packageName"),
                notes = call.getString("notes"),
                fields = fields,
            )
        )
        JSObject().put("id", id)
    }

    @PluginMethod
    fun deleteEntry(call: PluginCall) = runDb(call) { ex ->
        VaultDao.deleteEntry(ex, call.getString("id") ?: "")
        JSObject().put("ok", true)
    }

    @PluginMethod
    fun setFavorite(call: PluginCall) = runDb(call) { ex ->
        VaultDao.setFavorite(ex, call.getString("id") ?: "", call.getBoolean("favorite", false) == true)
        JSObject().put("ok", true)
    }

    @PluginMethod
    fun bulkMoveEntries(call: PluginCall) = runDb(call) { ex ->
        val ids = parseIdArray(call.getArray("ids", JSArray()) ?: JSArray())
        VaultDao.bulkMoveEntries(ex, ids, call.getString("groupId") ?: "")
        JSObject().put("ok", true)
    }

    @PluginMethod
    fun bulkDeleteEntries(call: PluginCall) = runDb(call) { ex ->
        val ids = parseIdArray(call.getArray("ids", JSArray()) ?: JSArray())
        VaultDao.bulkDeleteEntries(ex, ids)
        JSObject().put("ok", true)
    }

    @PluginMethod
    fun listAuditFieldsLegacy(call: PluginCall) = runDb(call) { ex ->
        val arr = JSArray()
        for (item in VaultDao.listAuditFieldsLegacy(ex)) {
            arr.put(
                JSObject()
                    .put("entryId", item.entryId)
                    .put("entryTitle", item.entryTitle)
                    .put("label", item.label)
                    .put("value", item.value)
            )
        }
        JSObject().put("items", arr)
    }

    // ───────────────────────── Passkeys (metadata only) ─────────────────────────

    private fun passkeyToJson(p: VaultDao.PasskeyMetaRow): JSObject = JSObject()
        .put("id", p.id)
        .put("credentialId", p.credentialId)
        .put("rpId", p.rpId)
        .put("rpName", p.rpName)
        .put("userHandle", p.userHandle)
        .put("userName", p.userName)
        .put("userDisplayName", p.userDisplayName)
        .put("signCount", p.signCount)
        .put("entryId", p.entryId)
        .put("createdAt", p.createdAt)
        .put("updatedAt", p.updatedAt)

    @PluginMethod
    fun listPasskeys(call: PluginCall) = runDb(call) { ex ->
        val arr = JSArray()
        for (p in VaultDao.listPasskeys(ex, call.getString("rpId"))) arr.put(passkeyToJson(p))
        JSObject().put("passkeys", arr)
    }

    @PluginMethod
    fun findPasskeyByCredentialId(call: PluginCall) = runDb(call) { ex ->
        val p = VaultDao.findPasskeyByCredentialId(ex, call.getString("credentialId") ?: "")
        JSObject().put("passkey", p?.let(::passkeyToJson) as Any?)
    }

    @PluginMethod
    fun countPasskeys(call: PluginCall) = runDb(call) { ex ->
        JSObject().put("count", VaultDao.countPasskeys(ex))
    }

    @PluginMethod
    fun deletePasskey(call: PluginCall) = runDb(call) { ex ->
        VaultDao.deletePasskey(ex, call.getString("id") ?: "")
        JSObject().put("ok", true)
    }

    private fun parseIdArray(arr: JSArray): List<String> {
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val v = arr.optString(i)
            if (v.isNotEmpty()) out.add(v)
        }
        return out
    }
}
