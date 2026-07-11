package com.strongbox.vault

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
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

        /** Tulis ZIP cadangan (app.db + meta.json) ke stream. @return sha256 db. */
        fun writeBackupZip(ctx: Context, os: java.io.OutputStream): String {
            val dbFile = ctx.getDatabasePath(FILE)
            if (!dbFile.exists()) throw RuntimeException("no_local_db")
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            var sha = ""
            ZipOutputStream(os).use { zip ->
                val md = MessageDigest.getInstance("SHA-256")
                zip.putNextEntry(ZipEntry(FILE))
                dbFile.inputStream().use { input ->
                    val buf = ByteArray(8192); var n: Int
                    while (input.read(buf).also { n = it } >= 0) { md.update(buf, 0, n); zip.write(buf, 0, n) }
                }
                zip.closeEntry()
                sha = md.digest().joinToString("") { "%02x".format(it) }
                val meta = JSONObject().put("version", 1).put("sha256", sha)
                    .put("ts", System.currentTimeMillis())
                prefs.getString("vault.salt", null)?.let { meta.put("salt", it) }
                prefs.getString("vault.wrapPw", null)?.let { meta.put("wrapPw", it) }
                prefs.getString("vault.kdf", null)?.let { meta.put("kdf", it) }
                zip.putNextEntry(ZipEntry("meta.json"))
                zip.write(meta.toString().toByteArray()); zip.closeEntry()
            }
            return sha
        }

        /** Backup otomatis ke folder SAF terpilih + rotasi (sisakan KEEP terbaru).
         *  Dipanggil dari plugin (manual) dan BackupWorker (terjadwal). */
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
                val dbFile = context.getDatabasePath(FILE)
                dbFile.parentFile?.mkdirs()
                val tmp = File(dbFile.parentFile, "$FILE.import")
                var computedSha: String? = null
                var meta: JSONObject? = null

                context.contentResolver.openInputStream(uri)?.use { input ->
                    ZipInputStream(input).use { zip ->
                        val buf = ByteArray(8192)
                        var entry = zip.nextEntry
                        while (entry != null) {
                            when (entry.name) {
                                FILE -> {
                                    val md = MessageDigest.getInstance("SHA-256")
                                    tmp.outputStream().use { out ->
                                        var n: Int
                                        while (zip.read(buf).also { n = it } >= 0) { md.update(buf, 0, n); out.write(buf, 0, n) }
                                    }
                                    computedSha = md.digest().joinToString("") { "%02x".format(it) }
                                }
                                "meta.json" -> meta = JSONObject(String(zip.readBytes()))
                            }
                            entry = zip.nextEntry
                        }
                    }
                } ?: run { call.reject("open_failed"); return@Thread }

                if (!tmp.exists()) { call.reject("invalid_backup"); return@Thread }
                val expected = meta?.optString("sha256")?.ifEmpty { null }
                if (expected != null && computedSha != expected) { tmp.delete(); call.reject("integrity_check_failed"); return@Thread }
                if (!tmp.renameTo(dbFile)) { tmp.copyTo(dbFile, overwrite = true); tmp.delete() }

                meta?.let { m ->
                    val ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    m.optString("salt").ifEmpty { null }?.let { ed.putString("vault.salt", it) }
                    m.optString("wrapPw").ifEmpty { null }?.let { ed.putString("vault.wrapPw", it) }
                    m.optString("kdf").ifEmpty { null }?.let { ed.putString("vault.kdf", it) }
                    ed.putString("vault.setupDone", "1").putString("vault.migratedV2", "1")
                    ed.remove("vault.wrapBio")
                    ed.apply()
                }
                call.resolve(JSObject().put("ok", true).put("size", dbFile.length()))
            } catch (e: Exception) { call.reject("import_failed: ${e.message}") }
        }.start()
    }
}
