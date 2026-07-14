package com.strongbox.vault

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * BackupWorker — backup periodik di latar belakang.
 *
 * Urutan: (1) backup rotasi ke folder SAF terpilih, (2) bila sinkron antar-
 * perangkat aktif, timpa berkas sinkron tunggal di folder SAF yang SAMA.
 * Tidak ada akun/OAuth — keduanya operasi file lokal murni (DEK tak pernah
 * disentuh; hanya menyalin app.db yang sudah terenkripsi SQLCipher). Bila
 * folder itu berada di dalam app cloud (Drive/Dropbox/OneDrive/dll.), app
 * itu sendiri yang menyinkronkan berkasnya ke perangkat lain.
 */
class BackupWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE)
        var anyFail = false

        // 1) backup rotasi (independen dari sinkron)
        try { LocalBackupPlugin.runAutoLocal(applicationContext) }
        catch (e: Exception) { anyFail = true }

        // 2) sinkron antar-perangkat (hanya bila diaktifkan pengguna)
        val syncOn = prefs.getString("sync.auto", "0") == "1"
        if (syncOn) {
            try {
                // null = folder belum dipilih → TIDAK ada berkas ditulis. Jangan
                // tandai "ok": status palsu membuat UI melaporkan backup berhasil
                // padahal tak ada apa pun tersimpan.
                val r = LocalBackupPlugin.runAutoSyncPush(applicationContext)
                if (r == null) {
                    prefs.edit().putString("vault.lastBackupStatus", "fail").apply()
                    anyFail = true
                } else {
                    // WAJIB (T-016): perbarui penanda sinkron yang dibaca
                    // SyncService.decide() di sisi JS. Bila dilewati, unlock
                    // berikutnya melihat berkas yang BARU SAJA kita tulis sendiri
                    // sebagai "versi lebih baru dari perangkat lain" → dialog
                    // konflik hantu. Kunci ini dibaca @capacitor/preferences dari
                    // SharedPreferences yang sama ("CapacitorStorage").
                    prefs.edit()
                        .putString("vault.lastBackup", r.getLong("ts").toString())
                        .putString("vault.lastBackupStatus", "ok")
                        .putString("sync.lastTs", r.getLong("ts").toString())
                        .putString("sync.lastSha", r.getString("sha256"))
                        .apply()
                }
            } catch (e: Exception) {
                prefs.edit().putString("vault.lastBackupStatus", "fail").apply()
                anyFail = true
            }
        }
        return if (anyFail) Result.retry() else Result.success()
    }
}
