package com.strongbox.vault

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * DiagnosticsReceiver — mengaktifkan/mematikan AutofillDiagnostics lewat adb.
 * Dilindungi TOKEN: broadcast tanpa token yang cocok diabaikan, sehingga
 * aplikasi lain tak bisa menyalakan pencatatan diam-diam. Deklarasi manifest
 * memakai android:exported="true" HANYA agar `adb shell am broadcast` bisa
 * menjangkaunya; perlindungan sebenarnya ada pada token + sifat build.
 *
 * Ini murni alat diagnosa pemilik-perangkat. Tak ada UI yang memanggilnya.
 */
class DiagnosticsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "com.strongbox.vault.DIAG_ON" -> {
                val token = intent.getStringExtra("token")
                if (token != null && token == BuildTokens.DIAG) {
                    AutofillDiagnostics.enable(context.applicationContext)
                }
                // Token salah/absen → diam saja (jangan beri sinyal apa pun).
            }
            "com.strongbox.vault.DIAG_OFF" -> {
                AutofillDiagnostics.disable(context.applicationContext)
            }
        }
    }
}
