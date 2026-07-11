package com.strongbox.vault

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.signin.GoogleSignIn

/**
 * BackupWorker — backup periodik di latar belakang.
 *
 * Urutan: (1) backup lokal ke folder SAF terpilih (tanpa jaringan/akun),
 * (2) unggah ke Drive bila pengguna sudah sign-in. Tidak butuh unlock:
 * hanya menyalin file SQLCipher (sudah terenkripsi).
 */
class BackupWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE)
        var anyFail = false

        // 1) lokal (independen dari Drive)
        try { LocalBackupPlugin.runAutoLocal(applicationContext) }
        catch (e: Exception) { anyFail = true }

        // 2) Drive (hanya bila sign-in)
        val account = GoogleSignIn.getLastSignedInAccount(applicationContext)?.account
        if (account != null) {
            try {
                val token = DriveSync.getToken(applicationContext, account)
                DriveSync.uploadBackup(applicationContext, token)
                prefs.edit()
                    .putString("vault.lastBackup", System.currentTimeMillis().toString())
                    .putString("vault.lastBackupStatus", "ok")
                    .apply()
            } catch (e: Exception) {
                prefs.edit().putString("vault.lastBackupStatus", "fail").apply()
                anyFail = true
            }
        }
        return if (anyFail) Result.retry() else Result.success()
    }
}
