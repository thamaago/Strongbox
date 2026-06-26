package com.securepocket.vault

import android.app.Application

/**
 * PocketApp — Application kustom.
 *
 * PENTING (anti-temuan #7): TIDAK menginisialisasi database di sini. v2.0 membuka
 * vault diam-diam saat start; di sini DB hanya dibuka SETELAH unlock berhasil.
 * Tidak ada inisialisasi Firebase/Analytics/Crashlytics (telemetri opt-in).
 */
class PocketApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Sengaja kosong: tidak ada DB, tidak ada telemetri.
    }
}
