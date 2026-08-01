package com.strongbox.vault

import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import java.io.File

/**
 * DiagnosticsPlugin — akses in-app ke AutofillDiagnostics agar pengguna bisa
 * MELIHAT, MENYALIN, dan MEMBAGIKAN log tanpa perlu adb.
 *
 * Keamanan tetap dijaga: log HANYA berisi metadata (redact/present di
 * AutofillDiagnostics) — jadi meski kini mudah disalin/dibagikan, tak ada
 * username/password/isi field/domain penuh yang bisa bocor. Plugin ini hanya
 * membaca/mengosongkan berkas privat; tak menambah data sensitif apa pun.
 */
@CapacitorPlugin(name = "Diagnostics")
class DiagnosticsPlugin : Plugin() {

    @PluginMethod
    fun getState(call: PluginCall) {
        val ctx = context.applicationContext
        val f = File(File(ctx.filesDir, "diag"), "autofill.log")
        call.resolve(JSObject()
            .put("enabled", AutofillDiagnostics.isEnabled(ctx))
            .put("hasLog", f.exists() && f.length() > 0)
            .put("sizeBytes", if (f.exists()) f.length() else 0L))
    }

    /** Kembalikan isi log (metadata) sebagai teks utk ditampilkan/disalin di UI. */
    @PluginMethod
    fun read(call: PluginCall) {
        val ctx = context.applicationContext
        val f = File(File(ctx.filesDir, "diag"), "autofill.log")
        val text = if (f.exists()) runCatching { f.readText() }.getOrDefault("") else ""
        call.resolve(JSObject().put("text", text))
    }

    @PluginMethod
    fun enable(call: PluginCall) {
        AutofillDiagnostics.enable(context.applicationContext)
        call.resolve()
    }

    @PluginMethod
    fun disable(call: PluginCall) {
        AutofillDiagnostics.disable(context.applicationContext)
        call.resolve()
    }

    /** Kosongkan log tanpa mematikan pencatatan. */
    @PluginMethod
    fun clear(call: PluginCall) {
        val ctx = context.applicationContext
        runCatching { File(File(ctx.filesDir, "diag"), "autofill.log").writeText("") }
        call.resolve()
    }
}
