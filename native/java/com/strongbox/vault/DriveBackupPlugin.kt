package com.strongbox.vault

import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import java.util.concurrent.TimeUnit

/**
 * DriveBackupPlugin — antarmuka interaktif untuk sinkronisasi Drive.
 * Logika inti ada di DriveSync (dibagi dengan BackupWorker terjadwal).
 *
 * Konfigurasi (WAJIB rilis): OAuth Client ID (Android) + SHA-1 + Drive API aktif.
 */
@CapacitorPlugin(name = "DriveBackup")
class DriveBackupPlugin : Plugin() {

    companion object {
        private const val WORK_NAME = "strongbox-auto-backup"
        private const val MIN_INTERVAL_HOURS = 1L
    }

    private fun signInClient() = GoogleSignIn.getClient(
        activity,
        GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail().requestScopes(Scope(DriveSync.SCOPE)).build(),
    )

    // ─────────────── sign-in ───────────────

    @PluginMethod
    fun signIn(call: PluginCall) {
        startActivityForResult(call, signInClient().signInIntent, "onSignInResult")
    }

    @ActivityCallback
    private fun onSignInResult(call: PluginCall, result: androidx.activity.result.ActivityResult) {
        try {
            val account = GoogleSignIn.getSignedInAccountFromIntent(result.data).result
            call.resolve(JSObject().put("signedIn", true).put("email", account?.email ?: ""))
        } catch (e: Exception) { call.reject("signin_failed: ${e.message}") }
    }

    @PluginMethod
    fun signOut(call: PluginCall) {
        signInClient().signOut().addOnCompleteListener {
            call.resolve(JSObject().put("signedIn", false))
        }
    }

    @PluginMethod
    fun status(call: PluginCall) {
        val acc = GoogleSignIn.getLastSignedInAccount(context)
        call.resolve(JSObject().put("signedIn", acc != null).put("email", acc?.email ?: ""))
    }

    // ─────────────── backup / restore ───────────────

    @PluginMethod
    fun backup(call: PluginCall) {
        val acc = GoogleSignIn.getLastSignedInAccount(context)?.account ?: return call.reject("needs_signin")
        Thread {
            try {
                val token = DriveSync.getToken(context, acc)
                val r = DriveSync.uploadBackup(context, token)
                call.resolve(JSObject().put("ok", true)
                    .put("fileId", r.optString("fileId")).put("size", r.optInt("size"))
                    .put("sha256", r.optString("sha256")).put("time", r.optLong("time")))
            } catch (e: UserRecoverableAuthException) { call.reject("needs_consent") }
            catch (e: Exception) { call.reject("backup_failed: ${e.message}") }
        }.start()
    }

    @PluginMethod
    fun restore(call: PluginCall) {
        val acc = GoogleSignIn.getLastSignedInAccount(context)?.account ?: return call.reject("needs_signin")
        Thread {
            try {
                val token = DriveSync.getToken(context, acc)
                val r = DriveSync.restoreBackup(context, token)
                call.resolve(JSObject().put("ok", true).put("size", r.optInt("size")).put("time", r.optLong("time")))
            } catch (e: UserRecoverableAuthException) { call.reject("needs_consent") }
            catch (e: Exception) { call.reject("restore_failed: ${e.message}") }
        }.start()
    }

    // ─────────────── auto-backup terjadwal (WorkManager) ───────────────

    /** Aktifkan/nonaktifkan backup periodik. Latar belakang, tanpa unlock. */
    @PluginMethod
    fun setAutoBackup(call: PluginCall) {
        val enabled = call.getBoolean("enabled", false) == true
        val hours = call.getInt("intervalHours", 24)!!.toLong().coerceAtLeast(MIN_INTERVAL_HOURS)
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(WORK_NAME)
            return call.resolve(JSObject().put("enabled", false))
        }
        val req = PeriodicWorkRequestBuilder<BackupWorker>(hours, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        call.resolve(JSObject().put("enabled", true).put("intervalHours", hours))
    }

    /** Status backup untuk UI: terjadwal/berjalan + waktu & hasil run terakhir. */
    @PluginMethod
    fun getBackupState(call: PluginCall) {
        val prefs = context.getSharedPreferences("CapacitorStorage", android.content.Context.MODE_PRIVATE)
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
