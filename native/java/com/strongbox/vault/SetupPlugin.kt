package com.strongbox.vault

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.autofill.AutofillManager
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin

/**
 * SetupPlugin — mempermudah setup bagi orang awam.
 *
 * Masalah: menjadikan Strongbox layanan isi-otomatis biasanya terkubur di
 * Setelan Android → Kata sandi & akun → Layanan isi otomatis (jalur yang
 * berbeda-beda antar merek perangkat). Android menyediakan intent resmi
 * ACTION_REQUEST_SET_AUTOFILL_SERVICE yang memunculkan dialog konfirmasi
 * SATU KETUKAN langsung di atas app — tanpa menjelajah Setelan sama sekali.
 *
 * Tidak ada izin tambahan yang dibutuhkan; dialognya milik sistem, keputusan
 * tetap 100% di tangan pengguna.
 */
@CapacitorPlugin(name = "Setup")
class SetupPlugin : Plugin() {

    /** Status isi-otomatis: didukung perangkat? sudah aktif utk app ini? */
    @PluginMethod
    fun autofillStatus(call: PluginCall) {
        val afm = context.getSystemService(AutofillManager::class.java)
        call.resolve(JSObject()
            .put("supported", afm?.isAutofillSupported == true)
            .put("enabled", afm?.hasEnabledAutofillServices() == true))
    }

    /** Buka dialog sistem "Jadikan Strongbox layanan isi otomatis?" (1 ketukan). */
    @PluginMethod
    fun requestAutofill(call: PluginCall) {
        val afm = context.getSystemService(AutofillManager::class.java)
        if (afm?.isAutofillSupported != true) return call.reject("unsupported")
        if (afm.hasEnabledAutofillServices()) {
            return call.resolve(JSObject().put("enabled", true))
        }
        val intent = Intent(
            Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
            Uri.parse("package:${context.packageName}"),
        )
        startActivityForResult(call, intent, "onAutofillResult")
    }

    @ActivityCallback
    private fun onAutofillResult(call: PluginCall, result: androidx.activity.result.ActivityResult) {
        // Jangan percaya resultCode — sebagian OEM mengembalikan CANCELED walau
        // pengguna menyetujui. Sumber kebenaran: tanya ulang AutofillManager.
        val afm = context.getSystemService(AutofillManager::class.java)
        call.resolve(JSObject().put("enabled", afm?.hasEnabledAutofillServices() == true))
    }
}
