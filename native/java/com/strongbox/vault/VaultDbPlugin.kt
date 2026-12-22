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
        if (call.hasOption("path")) {
            return call.reject("path_not_allowed")
        }
        try {
            val r = NativeMergeEngine.mergeRemoteIntoLocal(context)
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
        } catch (_: IllegalArgumentException) {
            call.reject("no_staged_db")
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
    fun getTotpCode(call: PluginCall) {
        val entryId = call.getString("entryId") ?: return call.reject("invalid_argument")
        val fieldId = call.getString("fieldId") ?: return call.reject("invalid_argument")
        val ts = if (call.hasOption("timestampMs")) call.getLong("timestampMs") else System.currentTimeMillis()
        try {
            val result = NativeVaultSession.withDatabase { db ->
                val ex = VaultDao.executorFor(db)
                val secret = VaultDao.getTotpSecretForNative(ex, entryId, fieldId)
                NativeTotp.generate(secret, ts ?: System.currentTimeMillis())
            }
            call.resolve(
                JSObject()
                    .put("code", result.code)
                    .put("period", result.period)
                    .put("remainingSeconds", result.remainingSeconds)
                    .put("digits", result.digits)
            )
        } catch (_: NativeVaultSession.VaultLockedException) {
            call.reject("vault_locked")
        } catch (e: VaultDao.NotFoundException) {
            call.reject(e.message ?: "not_found")
        } catch (_: NativeTotp.InvalidTotpException) {
            call.reject("invalid_totp")
        } catch (e: VaultDao.InvalidArgumentException) {
            call.reject(e.message ?: "invalid_argument")
        } catch (_: Exception) {
            call.reject("totp_failed")
        }
    }

    @PluginMethod
    fun copyFieldToClipboard(call: PluginCall) {
        val entryId = call.getString("entryId") ?: return call.reject("invalid_argument")
        val fieldId = call.getString("fieldId") ?: return call.reject("invalid_argument")
        val clearAfterMs = call.getLong("clearAfterMs") ?: 30_000L
        try {
            val value = NativeVaultSession.withDatabase { db ->
                val ex = VaultDao.executorFor(db)
                VaultDao.revealField(ex, entryId, fieldId)
            }
            NativeClipboard.copySensitive(context, value, clearAfterMs)
            call.resolve(JSObject().put("ok", true))
        } catch (_: NativeVaultSession.VaultLockedException) {
            call.reject("vault_locked")
        } catch (e: VaultDao.NotFoundException) {
            call.reject(e.message ?: "not_found")
        } catch (e: VaultDao.InvalidArgumentException) {
            call.reject(e.message ?: "invalid_argument")
        } catch (_: Exception) {
            call.reject("clipboard_failed")
        }
    }

    private fun auditPrefs() = context.getSharedPreferences("strongbox_audit_meta", android.content.Context.MODE_PRIVATE)

    @PluginMethod
    fun getSecurityAuditSummary(call: PluginCall) = runDb(call) { ex ->
        val prefs = auditPrefs()
        val currentEpoch = NativeVaultSession.currentSessionEpoch()
        val currentGen = NativeVaultSession.currentGeneration()
        val currentRev = VaultDao.currentAuditDataRevision()
        val savedEpoch = prefs.getString("sessionEpoch", null)
        val savedGen = if (prefs.contains("authGeneration")) prefs.getLong("authGeneration", -1L) else -1L
        val savedRev = if (prefs.contains("dataRevision")) prefs.getLong("dataRevision", -1L) else -1L
        val fresh = NativeHibp.isPersistedMetadataFresh(
            savedEpoch = savedEpoch,
            savedGen = savedGen,
            savedRev = savedRev,
            currentEpoch = currentEpoch,
            currentGen = currentGen,
            currentRev = currentRev,
        )

        val lastStatus = if (fresh) {
            prefs.getString("breachStatus", NativeHibp.STATUS_NOT_CHECKED)
                ?: NativeHibp.STATUS_NOT_CHECKED
        } else {
            NativeHibp.STATUS_NOT_CHECKED
        }
        val lastBreached = if (fresh) prefs.getInt("breachedCount", 0) else 0
        val lastUnavailable = if (fresh) prefs.getInt("unavailableCount", 0) else 0
        val lastAuditAt = if (fresh && prefs.contains("lastAuditAt")) prefs.getLong("lastAuditAt", 0L) else null

        val summary = NativeSecurityAudit.analyze(
            candidates = VaultDao.listAuditCandidatesForNative(ex),
            breachStatus = lastStatus,
            breachedCount = lastBreached,
            unavailableCount = lastUnavailable,
            lastAuditAt = lastAuditAt,
        )
        val weakArr = JSArray()
        for (w in summary.weak) {
            weakArr.put(
                JSObject()
                    .put("entryId", w.entryId)
                    .put("entryTitle", w.entryTitle)
                    .put("label", w.label)
                    .put("score", w.score)
            )
        }
        val reusedArr = JSArray()
        for (r in summary.reused) {
            reusedArr.put(
                JSObject()
                    .put("entryId", r.entryId)
                    .put("entryTitle", r.entryTitle)
                    .put("label", r.label)
                    .put("shared", r.shared)
            )
        }
        JSObject()
            .put("total", summary.total)
            .put("score", summary.score)
            .put("safeCount", summary.safeCount)
            .put("issueEntryCount", summary.issueEntryCount)
            .put("reusedGroupCount", summary.reusedGroupCount)
            .put("weak", weakArr)
            .put("reused", reusedArr)
            .put("breachCheckAvailable", summary.breachCheckAvailable)
            .put("breachStatus", summary.breachStatus)
            .put("breachedCount", summary.breachedCount)
            .put("unavailableCount", summary.unavailableCount)
            .put("lastAuditAt", summary.lastAuditAt as Any?)
    }

    @PluginMethod
    fun runHibpBreachCheck(call: PluginCall) {
        Thread {
            var token: NativeHibp.RunToken? = null
            try {
                // Konversi kandidat ke digest minimal di dalam lock DB; plaintext tidak pernah
                // ditahan selama I/O jaringan HTTPS.
                val snapshot = NativeVaultSession.withDatabase { db ->
                    val startEpoch = NativeVaultSession.currentSessionEpoch()
                    val startGen = NativeVaultSession.currentGeneration()
                    val startRev = VaultDao.currentAuditDataRevision()
                    val t = NativeHibp.coordinator.tryBeginRun(startEpoch, startGen, startRev)
                        ?: throw IllegalStateException("audit_in_progress")
                    token = t
                    val digests = NativeHibp.prepareDigests(
                        VaultDao.listAuditCandidatesForNative(VaultDao.executorFor(db))
                    )
                    Pair(t, digests)
                }
                val runToken = snapshot.first
                val digests = snapshot.second

                // I/O jaringan HTTPS berjalan sepenuhnya di luar sessionLock & publishLock.
                val hibp = NativeHibp.checkPreparedDigests(
                    digests = digests,
                    isSessionValid = {
                        NativeVaultSession.isUnlocked() &&
                            NativeVaultSession.currentSessionEpoch() == runToken.startEpoch &&
                            NativeVaultSession.currentGeneration() == runToken.startGen
                    },
                    isDataCurrent = {
                        VaultDao.currentAuditDataRevision() == runToken.startDataRevision
                    },
                )

                // Validasi akhir & publikasi persisten dijalankan secara atomik di bawah
                // NativeVaultSession.sessionLock -> AuditCoordinator.publishLock.
                val outcome = NativeVaultSession.withAuditPublication { isUnlocked, currentEpoch, currentGen ->
                    NativeHibp.coordinator.tryPublish(
                        token = runToken,
                        isUnlocked = isUnlocked,
                        currentEpoch = currentEpoch,
                        currentGen = currentGen,
                        currentDataRevision = VaultDao.currentAuditDataRevision(),
                        onPublish = {
                            auditPrefs().edit()
                                .putString("breachStatus", hibp.status)
                                .putInt("breachedCount", hibp.breachedCount)
                                .putInt("unavailableCount", hibp.unavailableCount)
                                .putInt("checkedCount", hibp.checkedCount)
                                .putLong("lastAuditAt", hibp.checkedAt)
                                .putString("sessionEpoch", runToken.startEpoch)
                                .putLong("dataRevision", runToken.startDataRevision)
                                .putLong("authGeneration", runToken.startGen)
                                .apply()
                        },
                    )
                }
                when (outcome) {
                    NativeHibp.PublishOutcome.STALE_SESSION -> {
                        call.reject("vault_locked")
                        return@Thread
                    }
                    NativeHibp.PublishOutcome.STALE_DATA,
                    NativeHibp.PublishOutcome.STALE_RUN -> {
                        call.reject("audit_stale")
                        return@Thread
                    }
                    NativeHibp.PublishOutcome.PUBLISHED -> Unit
                }

                val breachedArr = JSArray()
                for (b in hibp.breached) {
                    breachedArr.put(
                        JSObject()
                            .put("entryId", b.entryId)
                            .put("entryTitle", b.entryTitle)
                            .put("label", b.label)
                            .put("count", b.count)
                    )
                }
                call.resolve(
                    JSObject()
                        .put("status", hibp.status)
                        .put("checkedCount", hibp.checkedCount)
                        .put("uniquePrefixCount", hibp.uniquePrefixCount)
                        .put("breachedCount", hibp.breachedCount)
                        .put("unavailableCount", hibp.unavailableCount)
                        .put("breached", breachedArr)
                        .put("checkedAt", hibp.checkedAt)
                )
            } catch (_: NativeVaultSession.VaultLockedException) {
                call.reject("vault_locked")
            } catch (_: NativeHibp.SessionInvalidatedException) {
                call.reject("vault_locked")
            } catch (_: NativeHibp.StaleAuditException) {
                call.reject("audit_stale")
            } catch (e: IllegalStateException) {
                if (e.message == "audit_in_progress") {
                    call.reject("audit_in_progress")
                } else {
                    call.reject("hibp_failed")
                }
            } catch (_: Exception) {
                call.reject("hibp_failed")
            } finally {
                token?.let { NativeHibp.coordinator.finishRun(it) }
            }
        }.start()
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
