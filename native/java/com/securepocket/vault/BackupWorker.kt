package com.securepocket.vault

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.signin.GoogleSignIn

/**
 * BackupWorker — backup periodik di latar belakang.
 *
 * Tidak butuh unlock: hanya membaca file SQLCipher app.db (sudah terenkripsi) dan
 * mengunggahnya. Jika belum sign-in, tidak melakukan apa-apa (sukses). Memakai
 * DriveSync yang sama dengan jalur interaktif.
 */
class BackupWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE)
        val account = GoogleSignIn.getLastSignedInAccount(applicationContext)?.account
            ?: return Result.success() // belum sign-in → tak ada yang dicadangkan
        return try {
            val token = DriveSync.getToken(applicationContext, account)
            DriveSync.uploadBackup(applicationContext, token)
            prefs.edit()
                .putString("vault.lastBackup", System.currentTimeMillis().toString())
                .putString("vault.lastBackupStatus", "ok")
                .apply()
            Result.success()
        } catch (e: Exception) {
            prefs.edit().putString("vault.lastBackupStatus", "fail").apply()
            Result.retry()
        }
    }
}
