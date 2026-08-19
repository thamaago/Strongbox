package com.strongbox.vault

import android.os.Bundle
import android.view.WindowManager
import com.getcapacitor.BridgeActivity

/**
 * MainActivity — host webview Capacitor.
 *
 * FLAG_SECURE (anti-temuan #4): mencegah screenshot, perekaman layar, dan
 * pratinjau di recent-apps untuk SELURUH aplikasi. Karena ini app vault,
 * tidak ada layar yang boleh tertangkap. Dipasang sebelum super.onCreate.
 */
class MainActivity : BridgeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        // Daftarkan plugin native sebelum bridge dibuat.
        registerPlugin(VaultCryptoPlugin::class.java)
        registerPlugin(SqlCipherPlugin::class.java)
        registerPlugin(LocalBackupPlugin::class.java)
        registerPlugin(SetupPlugin::class.java)
        registerPlugin(DiagnosticsPlugin::class.java)
        super.onCreate(savedInstanceState)
        // Diagnostik (T-058): tandai kelahiran activity. recreated=true berarti OS
        // membuat ulang activity (mis. process-death saat SAF picker) → vault
        // re-lock → pengguna harus login lagi. Metadata saja.
        AutofillDiagnostics.log(this, "boot", "activity dibuat, recreated=${savedInstanceState != null}")
    }
}
