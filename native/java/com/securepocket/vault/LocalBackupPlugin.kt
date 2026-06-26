package com.securepocket.vault

import android.content.Context
import android.content.Intent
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
 * Berkas .pocketvault = ZIP berisi:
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
    }

    // ─────────────── export ───────────────

    @PluginMethod
    fun export(call: PluginCall) {
        val name = call.getString("filename") ?: "pocket-backup.pocketvault"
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
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

                context.contentResolver.openOutputStream(uri)?.use { os ->
                    ZipOutputStream(os).use { zip ->
                        // app.db: stream + digest sekaligus (hemat RAM).
                        val md = MessageDigest.getInstance("SHA-256")
                        zip.putNextEntry(ZipEntry(FILE))
                        dbFile.inputStream().use { input ->
                            val buf = ByteArray(8192); var n: Int
                            while (input.read(buf).also { n = it } >= 0) { md.update(buf, 0, n); zip.write(buf, 0, n) }
                        }
                        zip.closeEntry()
                        val sha = md.digest().joinToString("") { "%02x".format(it) }

                        val meta = JSONObject().put("version", 1).put("sha256", sha)
                            .put("ts", System.currentTimeMillis())
                        prefs.getString("vault.salt", null)?.let { meta.put("salt", it) }
                        prefs.getString("vault.wrapPw", null)?.let { meta.put("wrapPw", it) }
                        prefs.getString("vault.kdf", null)?.let { meta.put("kdf", it) }
                        zip.putNextEntry(ZipEntry("meta.json"))
                        zip.write(meta.toString().toByteArray()); zip.closeEntry()
                    }
                } ?: run { call.reject("open_failed"); return@Thread }

                call.resolve(JSObject().put("ok", true).put("size", dbFile.length()).put("time", System.currentTimeMillis()))
            } catch (e: Exception) { call.reject("export_failed: ${e.message}") }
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
