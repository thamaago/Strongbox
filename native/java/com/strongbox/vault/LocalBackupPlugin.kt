package com.strongbox.vault

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.concurrent.TimeUnit

/**
 * LocalBackupPlugin — ekspor/impor cadangan TERENKRIPSI ke berkas lokal (SAF).
 *
 * Berkas .strongbox = ZIP berisi:
 *   - app.db   : database SQLCipher (sudah terenkripsi DEK acak)
 *   - meta.json: sha256 + blob pembungkus DEK (salt/wrapPw/kdf) + versi
 *
 * Tetap aman tanpa master password (DEK dilindungi Argon2id). Tidak ada plaintext.
 */
@CapacitorPlugin(name = "LocalBackup")
class LocalBackupPlugin : Plugin() {

    companion object {
        private const val FILE = "app.db"
        private const val PREFS = "CapacitorStorage"
        private const val KEY_FOLDER = "backup.localFolder"
        private const val KEY_LAST_LOCAL = "backup.lastLocalAuto"
        private const val AUTO_PREFIX = "strongbox-auto-"
        private const val KEEP = 7
        // Berkas tunggal (tidak dirotasi) untuk sinkron antar-perangkat — ditulis
        // di folder SAF YANG SAMA dengan backup otomatis. Alternatif pengganti
        // Google Sign-In: folder itu sendiri boleh berada di dalam Google Drive,
        // Dropbox, OneDrive, dll. (masing-masing app menyediakan folder lewat SAF)
        // — sinkronisasi lintas-perangkat lalu terjadi lewat mesin sinkron app
        // cloud tsb secara transparan, tanpa OAuth/API key sama sekali.
        private const val SYNC_FILE = "strongbox-sync.strongbox"
        private const val WORK_NAME = "strongbox-auto-backup"
        private const val MIN_INTERVAL_HOURS = 1L

        /**
         * Tulis ZIP cadangan ke stream. @return JSONObject {sha256, ts}.
         *
         * URUTAN ENTRI PENTING (T-013): `meta.json` ditulis **lebih dulu** dari
         * `app.db`. ZipInputStream membaca berurutan, jadi pembaca yang hanya
         * butuh metadata (remoteMeta) bisa berhenti di entri pertama tanpa
         * menstream seluruh vault. Bila urutannya dibalik, setiap pengecekan
         * sinkron (tiap unlock!) akan mengunduh penuh vault dari folder cloud.
         * Konsekuensi: sha256 harus dihitung dari file DULU (satu pass lokal,
         * murah) sebelum entri mana pun ditulis.
         */
        fun writeBackupZip(ctx: Context, os: java.io.OutputStream): JSONObject {
            val dbFile = ctx.getDatabasePath(FILE)
            if (!dbFile.exists()) throw RuntimeException("no_local_db")
            val snap = File(dbFile.parentFile, "$FILE.snap")
            val sha = try {
                NativeVaultSession.createVerifiedSnapshot(ctx, snap)
            } catch (e: Exception) {
                snap.delete()
                throw e
            }
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ts = System.currentTimeMillis()
            try {
                ZipOutputStream(os).use { zip ->
                    val meta = JSONObject()
                        .put("version", BackupVerifier.BACKUP_FORMAT_VERSION)
                        .put("sha256", sha)
                        .put("ts", ts)
                    prefs.getString("vault.salt", null)?.let { meta.put("salt", it) }
                    prefs.getString("vault.wrapPw", null)?.let { meta.put("wrapPw", it) }
                    prefs.getString("vault.kdf", null)?.let { meta.put("kdf", it) }
                    zip.putNextEntry(ZipEntry("meta.json"))
                    zip.write(meta.toString().toByteArray(Charsets.UTF_8)); zip.closeEntry()

                    zip.putNextEntry(ZipEntry(FILE))
                    snap.inputStream().use { input ->
                        val buf = ByteArray(8192); var n: Int
                        while (input.read(buf).also { n = it } >= 0) zip.write(buf, 0, n)
                    }
                    zip.closeEntry()
                }
                return JSONObject().put("sha256", sha).put("ts", ts)
            } finally {
                snap.delete()
            }
        }

        /** SHA-256 streaming (hemat RAM — app.db tak pernah ditahan utuh di memori). */
        private fun sha256File(file: File): String = BackupVerifier.sha256File(file)

        /** Cari docId anak dari folder SAF berdasarkan nama persis. */
        private fun findChildDocId(resolver: android.content.ContentResolver, tree: Uri, name: String): String? {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree))
            resolver.query(children, arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { c ->
                while (c.moveToNext()) if (c.getString(0) == name) return c.getString(1)
            }
            return null
        }

        /**
         * Terapkan ZIP cadangan (app.db + meta.json) dari stream ke DB lokal.
         * Memvalidasi versi backup, checksum SHA-256, ukuran minimum SQLite, dan
         * mengganti DB secara atomik dengan rollback `app.db.prerestore`.
         */
        fun applyBackupZip(ctx: Context, input: java.io.InputStream): JSONObject {
            val dbFile = ctx.getDatabasePath(FILE)
            dbFile.parentFile?.mkdirs()
            val tmp = File(dbFile.parentFile, "$FILE.import")
            var computedSha: String? = null
            var meta: JSONObject? = null
            try {
                ZipInputStream(input).use { zip ->
                    val buf = ByteArray(8192)
                    var entry = zip.nextEntry
                    while (entry != null) {
                        when (entry.name) {
                            FILE -> {
                                val md = MessageDigest.getInstance("SHA-256")
                                java.io.FileOutputStream(tmp).use { out ->
                                    var n: Int
                                    while (zip.read(buf).also { n = it } >= 0) {
                                        if (n > 0) {
                                            md.update(buf, 0, n)
                                            out.write(buf, 0, n)
                                        }
                                    }
                                    out.flush()
                                    out.fd.sync()
                                }
                                computedSha = md.digest().joinToString("") { "%02x".format(it) }
                            }
                            "meta.json" -> meta = JSONObject(String(zip.readBytes(), Charsets.UTF_8))
                        }
                        entry = zip.nextEntry
                    }
                }
                if (!tmp.exists() || tmp.length() < BackupVerifier.MIN_SQLITE_BYTES) {
                    throw RuntimeException("invalid_backup")
                }
                val m = meta ?: throw RuntimeException("missing_meta")
                val version = m.optInt("version", -1)
                if (!BackupVerifier.isValidBackupMetaVersion(version)) {
                    throw RuntimeException("unsupported_backup_version")
                }
                val expected = m.optString("sha256", "")
                if (!BackupVerifier.isValidSha256Hex(expected) || !computedSha.equals(expected, ignoreCase = true)) {
                    throw RuntimeException("integrity_check_failed")
                }
                val salt = m.optString("salt").ifEmpty { null }
                val wrapPw = m.optString("wrapPw").ifEmpty { null }
                val kdf = m.optString("kdf").ifEmpty { null }
                val finalSize = NativeVaultSession.replaceDatabaseWithAtomicRollback(
                    ctx, tmp, expected.lowercase(), salt, wrapPw, kdf
                )
                return JSONObject().put("size", finalSize)
            } catch (e: Exception) {
                tmp.delete()
                throw e
            }
        }

        /** Tulis/timpa berkas sinkron tunggal di folder SAF. @return {sha256,ts} atau null bila folder belum dipilih. */
        fun runAutoSyncPush(ctx: Context): JSONObject? {
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val uriStr = prefs.getString(KEY_FOLDER, null) ?: return null
            val tree = Uri.parse(uriStr)
            val resolver = ctx.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree))
            val existingId = findChildDocId(resolver, tree, SYNC_FILE)

            // Menimpa berkas lama HARUS memotong sisa byte. Mode "wt" (truncate)
            // adalah cara benar, TAPI tidak semua DocumentsProvider mendukungnya —
            // beberapa penyedia cloud diam-diam memakai mode "w" biasa, sehingga
            // vault yang menyusut meninggalkan ekor byte lama → ZIP KORUP.
            // Karena itu: coba "wt"; bila ditolak, hapus lalu buat ulang.
            if (existingId != null) {
                val doc = DocumentsContract.buildDocumentUriUsingTree(tree, existingId)
                try {
                    resolver.openOutputStream(doc, "wt")?.use { return writeBackupZip(ctx, it) }
                        ?: throw RuntimeException("open_failed")
                } catch (e: Exception) {
                    // fallback: hapus berkas lama, buat baru dari nol
                    runCatching { DocumentsContract.deleteDocument(resolver, doc) }
                }
            }
            val doc = DocumentsContract.createDocument(
                resolver, parent, "application/octet-stream", SYNC_FILE)
                ?: throw RuntimeException("create_failed")
            resolver.openOutputStream(doc)?.use { return writeBackupZip(ctx, it) }
                ?: throw RuntimeException("open_failed")
        }


        fun runAutoLocal(ctx: Context): Boolean {
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val uriStr = prefs.getString(KEY_FOLDER, null) ?: return false
            val tree = Uri.parse(uriStr)
            val resolver = ctx.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree))
            val date = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                .format(java.util.Date())
            val doc = DocumentsContract.createDocument(
                resolver, parent, "application/octet-stream", "$AUTO_PREFIX$date.strongbox")
                ?: throw RuntimeException("create_failed")
            resolver.openOutputStream(doc)?.use { writeBackupZip(ctx, it) }
                ?: throw RuntimeException("open_failed")

            // Diagnostik (T-058): ukuran app.db yang baru saja dicadangkan. Kecil
            // (mis. < 40 KB) → vault kemungkinan KOSONG (bahaya: menimpa backup baik).
            AutofillDiagnostics.log(ctx, "backup",
                "tulis $AUTO_PREFIX$date : app.db=${ctx.getDatabasePath(FILE).length()}B (kecil=kemungkinan kosong)")

            // rotasi: hapus berkas auto terlama melebihi KEEP
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree))
            val autos = mutableListOf<Pair<String, String>>() // (name, docId)
            resolver.query(children, arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue
                    if (name.startsWith(AUTO_PREFIX)) autos.add(name to c.getString(1))
                }
            }
            autos.sortBy { it.first } // nama mengandung tanggal → urut kronologis
            // Diagnostik (T-058): berapa backup lama yang DIHAPUS rotasi. >0 berarti
            // percobaan ini menghapus backup baik yang lebih lama.
            if (autos.size > KEEP) AutofillDiagnostics.log(ctx, "backup",
                "rotasi: total=${autos.size}, KEEP=$KEEP → hapus ${autos.size - KEEP} berkas terlama")
            while (autos.size > KEEP) {
                val (_, id) = autos.removeAt(0)
                runCatching {
                    DocumentsContract.deleteDocument(resolver,
                        DocumentsContract.buildDocumentUriUsingTree(tree, id))
                }
            }
            prefs.edit().putString(KEY_LAST_LOCAL, System.currentTimeMillis().toString()).apply()
            return true
        }
    }

    // ─────────────── export ───────────────

    @PluginMethod
    fun export(call: PluginCall) {
        val name = call.getString("filename") ?: "strongbox-backup.strongbox"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, name)
        }
        startActivityForResult(call, intent, "onExportResult")
    }

    @ActivityCallback
    private fun onExportResult(call: PluginCall, result: androidx.activity.result.ActivityResult) {
        val uri = result.data?.data ?: return call.reject("cancelled")
        Thread {
            try {
                val dbFile = context.getDatabasePath(FILE)
                if (!dbFile.exists()) { call.reject("no_local_db"); return@Thread }

                context.contentResolver.openOutputStream(uri)?.use { os ->
                    writeBackupZip(context, os)
                } ?: run { call.reject("open_failed"); return@Thread }

                call.resolve(JSObject().put("ok", true).put("size", dbFile.length()).put("time", System.currentTimeMillis()))
            } catch (e: Exception) { call.reject("export_failed: ${e.message}") }
        }.start()
    }

    // ─────────────── backup lokal otomatis (folder SAF) ───────────────

    @PluginMethod
    fun pickAutoFolder(call: PluginCall) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        startActivityForResult(call, intent, "onFolderPicked")
    }

    @ActivityCallback
    private fun onFolderPicked(call: PluginCall, result: androidx.activity.result.ActivityResult) {
        val uri = result.data?.data ?: return call.reject("cancelled")
        try {
            // izin persisten agar worker latar belakang tetap bisa menulis
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_FOLDER, uri.toString()).apply()
            // Diagnostik (T-058): pengguna sering mengira ini "restore", padahal
            // ini MENGAKTIFKAN folder backup lalu MENULIS vault saat ini.
            AutofillDiagnostics.log(context, "folder", "folder dipilih → mengaktifkan backup + tulis cadangan (runAutoLocal)")
            // tulis cadangan pertama langsung sebagai konfirmasi
            Thread {
                try { runAutoLocal(context); call.resolve(autoStatusObj()) }
                catch (e: Exception) { call.reject("auto_failed: ${e.message}") }
            }.start()
        } catch (e: Exception) { call.reject("persist_failed: ${e.message}") }
    }

    @PluginMethod
    fun autoStatus(call: PluginCall) = call.resolve(autoStatusObj())

    private fun autoStatusObj(): JSObject {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val uri = prefs.getString(KEY_FOLDER, null)
        return JSObject()
            .put("configured", uri != null)
            .put("lastAuto", prefs.getString(KEY_LAST_LOCAL, null)?.toLongOrNull() ?: 0L)
    }

    @PluginMethod
    fun disableAutoFolder(call: PluginCall) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_FOLDER, null)?.let { u ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(u),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
        prefs.edit().remove(KEY_FOLDER).apply()
        call.resolve(JSObject().put("configured", false))
    }

    @PluginMethod
    fun autoNow(call: PluginCall) {
        Thread {
            try {
                if (runAutoLocal(context)) call.resolve(autoStatusObj())
                else call.reject("no_folder")
            } catch (e: Exception) { call.reject("auto_failed: ${e.message}") }
        }.start()
    }

    // ─────────────── import ───────────────

    @PluginMethod
    fun import(call: PluginCall) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(call, intent, "onImportResult")
    }

    @ActivityCallback
    private fun onImportResult(call: PluginCall, result: androidx.activity.result.ActivityResult) {
        val uri = result.data?.data ?: return call.reject("cancelled")
        Thread {
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@Thread call.reject("open_failed")
                val r = input.use { applyBackupZip(context, it) }
                call.resolve(JSObject().put("ok", true).put("size", r.getLong("size")))
            } catch (e: Exception) { call.reject("import_failed: ${e.message}") }
        }.start()
    }

    // ─────────────── sinkron antar-perangkat (folder SAF, tanpa OAuth) ───────────────
    //
    // Pengganti Google Sign-In: memakai folder SAF yang SAMA dengan backup
    // otomatis. Bila folder itu berada di dalam app cloud (Drive/Dropbox/OneDrive/
    // Nextcloud/dll.), sinkronisasi lintas-perangkat terjadi lewat mesin sinkron
    // app tsb — kita hanya baca/tulis satu berkas tetap (SYNC_FILE) di folder itu.

    @PluginMethod
    fun remoteMeta(call: PluginCall) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val uriStr = prefs.getString(KEY_FOLDER, null)
            ?: return call.resolve(JSObject().put("configured", false).put("exists", false))
        Thread {
            try {
                val tree = Uri.parse(uriStr)
                val resolver = context.contentResolver
                val existingId = findChildDocId(resolver, tree, SYNC_FILE)
                if (existingId == null) {
                    call.resolve(JSObject().put("configured", true).put("exists", false))
                    return@Thread
                }
                val doc = DocumentsContract.buildDocumentUriUsingTree(tree, existingId)
                resolver.openInputStream(doc)?.use { input ->
                    ZipInputStream(input).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            if (entry.name == "meta.json") {
                                val meta = JSONObject(String(zip.readBytes()))
                                call.resolve(JSObject().put("configured", true).put("exists", true)
                                    .put("ts", meta.optString("ts").toLongOrNull() ?: meta.optLong("ts"))
                                    .put("sha256", meta.optString("sha256")))
                                return@Thread
                            }
                            entry = zip.nextEntry
                        }
                    }
                }
                call.resolve(JSObject().put("configured", true).put("exists", false))
            } catch (e: Exception) { call.reject("meta_failed: ${e.message}") }
        }.start()
    }

    @PluginMethod
    fun syncPush(call: PluginCall) {
        Thread {
            try {
                val r = runAutoSyncPush(context) ?: return@Thread call.reject("no_folder")
                call.resolve(JSObject().put("ok", true)
                    .put("time", r.getLong("ts")).put("sha256", r.getString("sha256")))
            } catch (e: Exception) { call.reject("sync_push_failed: ${e.message}") }
        }.start()
    }

    @PluginMethod
    fun syncPull(call: PluginCall) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val uriStr = prefs.getString(KEY_FOLDER, null) ?: return call.reject("no_folder")
        Thread {
            try {
                val tree = Uri.parse(uriStr)
                val resolver = context.contentResolver
                val existingId = findChildDocId(resolver, tree, SYNC_FILE)
                    ?: return@Thread run {
                        AutofillDiagnostics.log(context, "restore", "syncPull: $SYNC_FILE TIDAK ADA di folder → no_remote_backup")
                        call.reject("no_remote_backup")
                    }
                val doc = DocumentsContract.buildDocumentUriUsingTree(tree, existingId)
                val input = resolver.openInputStream(doc) ?: return@Thread call.reject("open_failed")
                val r = input.use { applyBackupZip(context, it) }
                AutofillDiagnostics.log(context, "restore", "syncPull OK: app.db dipulihkan=${r.getLong("size")}B")
                call.resolve(JSObject().put("ok", true).put("size", r.getLong("size"))
                    .put("time", System.currentTimeMillis()))
            } catch (e: Exception) { call.reject("sync_pull_failed: ${e.message}") }
        }.start()
    }

    /**
     * Siapkan vault REMOTE untuk merge per-entri: ambil `strongbox-sync.strongbox`
     * dari folder SAF, ekstrak `app.db`-nya ke penyimpanan privat aplikasi, lalu
     * kembalikan path-nya agar bisa di-ATTACH.
     *
     * Berkas yang ditulis tetap berupa vault SQLCipher TERENKRIPSI — tidak ada
     * plaintext yang menyentuh disk. Wajib dibersihkan lewat clearStagedDb().
     */
    @PluginMethod
    fun stageRemoteDb(call: PluginCall) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val uriStr = prefs.getString(KEY_FOLDER, null) ?: return call.reject("no_folder")
        Thread {
            try {
                val tree = Uri.parse(uriStr)
                val resolver = context.contentResolver
                val id = findChildDocId(resolver, tree, SYNC_FILE)
                    ?: return@Thread call.reject("no_remote_backup")
                val doc = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                val outDir = File(context.filesDir, "merge").also { it.mkdirs() }
                val tmp = File(outDir, "remote.db.tmp")
                val out = File(outDir, "remote.db")
                var meta: JSONObject? = null
                var computedSha: String? = null
                var wrote = false
                try {
                    resolver.openInputStream(doc)?.use { input ->
                        ZipInputStream(input).use { zip ->
                            val buf = ByteArray(8192)
                            var e = zip.nextEntry
                            while (e != null) {
                                when (e.name) {
                                    FILE -> {
                                        val md = MessageDigest.getInstance("SHA-256")
                                        java.io.FileOutputStream(tmp).use { o ->
                                            var n: Int
                                            while (zip.read(buf).also { n = it } >= 0) {
                                                if (n > 0) {
                                                    md.update(buf, 0, n)
                                                    o.write(buf, 0, n)
                                                }
                                            }
                                            o.flush()
                                            o.fd.sync()
                                        }
                                        computedSha = md.digest().joinToString("") { "%02x".format(it) }
                                        wrote = true
                                    }
                                    "meta.json" -> meta = JSONObject(String(zip.readBytes(), Charsets.UTF_8))
                                }
                                e = zip.nextEntry
                            }
                        }
                    } ?: return@Thread call.reject("open_failed")
                    if (!wrote || tmp.length() < BackupVerifier.MIN_SQLITE_BYTES) {
                        tmp.delete()
                        return@Thread call.reject("invalid_backup")
                    }
                    val m = meta ?: run {
                        tmp.delete()
                        return@Thread call.reject("missing_meta")
                    }
                    if (!BackupVerifier.isValidBackupMetaVersion(m.optInt("version", -1))) {
                        tmp.delete()
                        return@Thread call.reject("unsupported_backup_version")
                    }
                    val expectedSha = m.optString("sha256", "")
                    if (!BackupVerifier.isValidSha256Hex(expectedSha) || !computedSha.equals(expectedSha, ignoreCase = true)) {
                        tmp.delete()
                        return@Thread call.reject("integrity_check_failed")
                    }
                    if (!tmp.renameTo(out)) {
                        BackupVerifier.copyFileAtomicWithSync(tmp, out)
                        tmp.delete()
                    }
                    call.resolve(JSObject()
                        .put("ts", m.optLong("ts", 0L))
                        .put("sha256", expectedSha))
                } catch (_: Exception) {
                    tmp.delete()
                    call.reject("stage_failed")
                }
            } catch (e: Exception) { call.reject("stage_failed: ${e.message}") }
        }.start()
    }

    /** Hapus salinan vault remote yang dipakai merge. WAJIB dipanggil setelah selesai. */
    @PluginMethod
    fun clearStagedDb(call: PluginCall) {
        try { File(File(context.filesDir, "merge"), "remote.db").delete() } catch (_: Exception) {}
        call.resolve(JSObject().put("ok", true))
    }

    // ─────────────── auto-backup terjadwal (WorkManager) ───────────────
    // Dipindah dari DriveBackupPlugin (dihapus) — kini generik, tak terikat akun.

    @PluginMethod
    fun setAutoBackup(call: PluginCall) {
        val enabled = call.getBoolean("enabled", false) == true
        val hours = call.getInt("intervalHours", 24)!!.toLong().coerceAtLeast(MIN_INTERVAL_HOURS)
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(WORK_NAME)
            return call.resolve(JSObject().put("enabled", false))
        }
        // Tanpa syarat jaringan: penulisan SAF murni lokal; bila folder ada di
        // app cloud, app itu sendiri yang menangani sinkronisasi jaringan.
        val req = PeriodicWorkRequestBuilder<BackupWorker>(hours, TimeUnit.HOURS).build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        call.resolve(JSObject().put("enabled", true).put("intervalHours", hours))
    }

    @PluginMethod
    fun getBackupState(call: PluginCall) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastTime = prefs.getString("vault.lastBackup", null)?.toLongOrNull() ?: 0L
        val lastStatus = prefs.getString("vault.lastBackupStatus", "") ?: ""
        var scheduled = false
        var running = false
        try {
            val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(WORK_NAME).get()
            for (wi in infos) when (wi.state) {
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> scheduled = true
                WorkInfo.State.RUNNING -> { scheduled = true; running = true }
                else -> {}
            }
        } catch (_: Exception) { /* abaikan */ }
        call.resolve(JSObject()
            .put("scheduled", scheduled).put("running", running)
            .put("lastTime", lastTime).put("lastStatus", lastStatus))
    }
}
