package com.strongbox.vault

import android.app.Application

/**
 * StrongboxApp — Application kustom.
 *
 * PENTING (anti-temuan #7): TIDAK menginisialisasi database di sini. v2.0 membuka
 * vault diam-diam saat start; di sini DB hanya dibuka SETELAH unlock berhasil.
 * Tidak ada inisialisasi Firebase/Analytics/Crashlytics (telemetri opt-in).
 */
class StrongboxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Inisialisasi pemilik sesi tunggal (tidak membuka DB sebelum unlock).
        NativeVaultSession.init(this)
        try {
            NativeVaultSession.recoverPendingMigrationIfNeeded(this)
        } catch (_: Exception) {
            // Biarkan artefak pemulihan tetap utuh bila state ambigu.
        }
        try {
            BackupVerifier.sweepStaleTempFiles(getDatabasePath(NativeVaultSession.DB_NAME).parentFile, filesDir)
        } catch (_: Exception) {
        }
    }
}
