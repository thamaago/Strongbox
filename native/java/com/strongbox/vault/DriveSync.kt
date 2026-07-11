package com.strongbox.vault

import android.content.Context
import com.google.android.gms.auth.GoogleAuthUtil
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * DriveSync — inti sinkronisasi Drive yang dipakai bersama oleh DriveBackupPlugin
 * (interaktif) dan BackupWorker (terjadwal di latar belakang).
 *
 * Hanya file SQLCipher app.db (terenkripsi) + blob pembungkus DEK (tak berguna
 * tanpa master password) yang dipindahkan. Scope sempit drive.file.
 */
object DriveSync {
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val FOLDER = "Strongbox Backups"
    private const val FILE = "app.db"
    private const val FOLDER_MIME = "application/vnd.google-apps.folder"
    private const val API = "https://www.googleapis.com/drive/v3"
    private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
    private const val PREFS = "CapacitorStorage"

    private val http by lazy { OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build() }

    fun getToken(ctx: Context, account: android.accounts.Account): String =
        GoogleAuthUtil.getToken(ctx, account, "oauth2:$SCOPE")

    // ─────────────── upload ───────────────

    /** @return JSONObject {fileId,size,sha256,time}. */
    fun uploadBackup(ctx: Context, token: String): JSONObject {
        val dbFile = ctx.getDatabasePath(FILE)
        if (!dbFile.exists()) throw RuntimeException("no_local_db")
        val sha = sha256File(dbFile)               // streaming, hemat RAM

        val folderId = ensureFolder(token)
        val existing = findFile(token, folderId)
        val props = JSONObject().put("sha256", sha).put("ts", System.currentTimeMillis().toString())
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString("vault.salt", null)?.let { props.put("salt", it) }
        prefs.getString("vault.wrapPw", null)?.let { props.put("wrapPw", it) }
        prefs.getString("vault.kdf", null)?.let { props.put("kdf", it) }

        val fileId = if (existing == null) {
            createMetadata(token, JSONObject()
                .put("name", FILE).put("parents", JSONArray().put(folderId)).put("appProperties", props))
        } else {
            updateMetadata(token, existing, JSONObject().put("appProperties", props)); existing
        }
        uploadMedia(token, fileId, dbFile)         // body streaming dari file
        return JSONObject().put("fileId", fileId).put("size", dbFile.length())
            .put("sha256", sha).put("time", System.currentTimeMillis())
    }

    // ─────────────── metadata jarak jauh (untuk sinkron antar perangkat) ───────────────

    /** @return JSONObject {exists, ts, sha256} — ts=0 bila properti tak ada. */
    fun fetchMeta(token: String): JSONObject {
        val folderId = ensureFolder(token)
        val fileId = findFile(token, folderId) ?: return JSONObject().put("exists", false)
        val req = Request.Builder()
            .url("$API/files/$fileId?fields=appProperties")
            .header("Authorization", "Bearer $token").get().build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw RuntimeException("meta_failed_${res.code}")
            val props = JSONObject(res.body!!.string()).optJSONObject("appProperties") ?: JSONObject()
            return JSONObject().put("exists", true)
                .put("ts", props.optString("ts").toLongOrNull() ?: 0L)
                .put("sha256", props.optString("sha256"))
        }
    }

    // ─────────────── restore ───────────────

    fun restoreBackup(ctx: Context, token: String): JSONObject {
        val folderId = ensureFolder(token)
        val fileId = findFile(token, folderId) ?: throw RuntimeException("no_remote_backup")
        val props = getAppProperties(token, fileId)
        val expectedSha = props?.optString("sha256")?.ifEmpty { null }

        val dbFile = ctx.getDatabasePath(FILE)
        dbFile.parentFile?.mkdirs()
        val tmp = File(dbFile.parentFile, "$FILE.restore")
        val sha = downloadToFile(token, fileId, tmp)   // streaming + digest
        if (expectedSha != null && sha != expectedSha) { tmp.delete(); throw RuntimeException("integrity_check_failed") }
        if (!tmp.renameTo(dbFile)) { tmp.copyTo(dbFile, overwrite = true); tmp.delete() }

        if (props != null) {
            val ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            props.optString("salt").ifEmpty { null }?.let { ed.putString("vault.salt", it) }
            props.optString("wrapPw").ifEmpty { null }?.let { ed.putString("vault.wrapPw", it) }
            props.optString("kdf").ifEmpty { null }?.let { ed.putString("vault.kdf", it) }
            ed.putString("vault.setupDone", "1").putString("vault.migratedV2", "1")
            ed.remove("vault.wrapBio") // biometrik per-perangkat
            ed.apply()
        }
        return JSONObject().put("size", dbFile.length()).put("time", System.currentTimeMillis())
    }

    // ─────────────── REST helpers ───────────────

    private fun get(token: String, url: String): String {
        http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build())
            .execute().use { r -> if (!r.isSuccessful) throw RuntimeException("http_${r.code}"); return r.body?.string() ?: "" }
    }
    private fun postJson(token: String, url: String, body: JSONObject): String {
        http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build())
            .execute().use { r -> if (!r.isSuccessful) throw RuntimeException("http_${r.code}"); return r.body?.string() ?: "" }
    }
    private fun patchJson(token: String, url: String, body: JSONObject) {
        http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token")
            .patch(body.toString().toRequestBody("application/json".toMediaType())).build())
            .execute().use { r -> if (!r.isSuccessful) throw RuntimeException("http_${r.code}") }
    }
    private fun ensureFolder(token: String): String {
        val q = "mimeType='$FOLDER_MIME' and name='$FOLDER' and trashed=false"
        val files = JSONObject(get(token, "$API/files?q=${enc(q)}&spaces=drive&fields=files(id)")).optJSONArray("files")
        if (files != null && files.length() > 0) return files.getJSONObject(0).getString("id")
        return JSONObject(postJson(token, "$API/files?fields=id",
            JSONObject().put("name", FOLDER).put("mimeType", FOLDER_MIME))).getString("id")
    }
    private fun findFile(token: String, folderId: String): String? {
        val q = "name='$FILE' and '$folderId' in parents and trashed=false"
        val files = JSONObject(get(token, "$API/files?q=${enc(q)}&spaces=drive&fields=files(id)")).optJSONArray("files")
        return if (files != null && files.length() > 0) files.getJSONObject(0).getString("id") else null
    }
    private fun createMetadata(token: String, metadata: JSONObject): String =
        JSONObject(postJson(token, "$API/files?fields=id", metadata)).getString("id")
    private fun updateMetadata(token: String, fileId: String, metadata: JSONObject) =
        patchJson(token, "$API/files/$fileId", metadata)
    private fun uploadMedia(token: String, fileId: String, file: File) {
        http.newCall(Request.Builder().url("$UPLOAD/files/$fileId?uploadType=media")
            .header("Authorization", "Bearer $token")
            .patch(file.asRequestBody("application/octet-stream".toMediaType())).build())
            .execute().use { r -> if (!r.isSuccessful) throw RuntimeException("http_${r.code}") }
    }
    private fun getAppProperties(token: String, fileId: String): JSONObject? =
        JSONObject(get(token, "$API/files/$fileId?fields=appProperties")).optJSONObject("appProperties")

    /** Unduh streaming langsung ke berkas sambil menghitung SHA-256 (hemat RAM). */
    private fun downloadToFile(token: String, fileId: String, dest: File): String {
        http.newCall(Request.Builder().url("$API/files/$fileId?alt=media")
            .header("Authorization", "Bearer $token").build()).execute().use { r ->
            if (!r.isSuccessful) throw RuntimeException("http_${r.code}")
            val md = MessageDigest.getInstance("SHA-256")
            r.body?.byteStream()?.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(8192); var n: Int
                    while (input.read(buf).also { n = it } >= 0) { md.update(buf, 0, n); out.write(buf, 0, n) }
                }
            } ?: throw RuntimeException("empty_body")
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192); var n: Int
            while (input.read(buf).also { n = it } >= 0) md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
}
