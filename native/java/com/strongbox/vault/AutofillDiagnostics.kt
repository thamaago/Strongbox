package com.strongbox.vault

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AutofillDiagnostics — pencatat khusus untuk melacak masalah autofill
 * ("dropdown tak muncul"), dirancang untuk aplikasi MANAJER SANDI. Karena itu
 * ia patuh pada aturan ketat berikut, tanpa kompromi:
 *
 *  1) MATI SECARA DEFAULT. Tidak mencatat apa pun kecuali diaktifkan secara
 *     sengaja lewat perintah adb rahasia (lihat bawah). Tak ada jalan untuk
 *     mengaktifkannya dari UI biasa.
 *
 *  2) TAK PERNAH MENCATAT RAHASIA. Hanya METADATA: ada/tidaknya field, jumlah
 *     kandidat, jenis matchKey, panjang string (bukan isinya), hasil DAL.
 *     TIDAK PERNAH: username, password, isi field, nilai domain penuh, judul
 *     entri. Helper `redact()` memaksa ini — hanya menyimpan panjang & sidik.
 *
 *  3) BUKAN LOGCAT. Ditulis ke berkas di penyimpanan PRIVAT aplikasi
 *     (filesDir/diag/…), yang tak bisa dibaca aplikasi lain (sandbox Android).
 *     Sengaja TIDAK memakai android.util.Log agar tak bocor ke `logcat` yang
 *     bisa dibaca proses lain / alat di perangkat yang di-root.
 *
 *  4) AKSES TERBATAS & FANA. Dibaca hanya lewat adb (tarik berkasnya), auto-
 *     hapus setelah 24 jam atau saat flag dimatikan, dan dibatasi ukurannya.
 *
 * ── Cara pakai (hanya pemilik perangkat via adb) ──
 *   Aktifkan :  adb shell "am broadcast -a com.strongbox.vault.DIAG_ON --es token <TOKEN>"
 *   Reproduksi masalah autofill sekali/dua kali.
 *   Tarik log  :  adb shell "run-as com.strongbox.vault cat files/diag/autofill.log"
 *   Matikan    :  adb shell "am broadcast -a com.strongbox.vault.DIAG_OFF"
 *
 * TOKEN wajib cocok dengan yang tertanam saat build (BuildTokens.DIAG) sehingga
 * broadcast acak dari aplikasi lain tak bisa mengaktifkannya. `run-as` hanya
 * berfungsi pada build yang debuggable / oleh pemilik perangkat — lapisan
 * pertahanan tambahan.
 */
object AutofillDiagnostics {

    private const val MAX_BYTES = 64 * 1024          // batasi ukuran berkas
    private const val TTL_MS = 24 * 60 * 60 * 1000L  // auto-kedaluwarsa 24 jam
    private const val PREF = "diag_state"
    private const val KEY_ENABLED_AT = "autofill_enabled_at"

    /** Aktif hanya bila flag diset DAN belum kedaluwarsa. */
    fun isEnabled(ctx: Context): Boolean {
        val at = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong(KEY_ENABLED_AT, 0L)
        if (at == 0L) return false
        if (System.currentTimeMillis() - at > TTL_MS) { disable(ctx); return false }
        return true
    }

    fun enable(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putLong(KEY_ENABLED_AT, System.currentTimeMillis()).apply()
        log(ctx, "diag", "diaktifkan (auto-off dalam 24 jam)")
    }

    fun disable(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(KEY_ENABLED_AT).apply()
        runCatching { logFile(ctx).delete() } // hapus jejak saat dimatikan
    }

    /**
     * Catat satu peristiwa. `fields` HANYA metadata yang sudah aman — pemanggil
     * WAJIB memakai helper `redact()`/`present()` di bawah, jangan pernah oper
     * nilai mentah.
     */
    fun log(ctx: Context, tag: String, msg: String) {
        if (!isEnabled(ctx)) return
        runCatching {
            val f = logFile(ctx)
            if (f.exists() && f.length() > MAX_BYTES) f.writeText("") // rotasi sederhana
            val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            f.appendText("$ts [$tag] $msg\n")
        }
    }

    // ── Helper yang MEMAKSA keamanan: ubah nilai sensitif jadi metadata saja ──

    /** "ada"/"tidak" — untuk keberadaan field tanpa membocorkan nilainya. */
    fun present(v: Any?): String = if (v != null) "ada" else "tidak"

    /**
     * Ringkas string sensitif menjadi metadata TAK-BALIK: panjang + sidik pendek.
     * Contoh: username "andi@mail.com" → "len=13#a3f1". Cukup untuk membedakan
     * "dua entri berbeda vs sama" tanpa pernah menyimpan isinya.
     */
    fun redact(s: String?): String {
        if (s == null) return "null"
        if (s.isEmpty()) return "len=0"
        val h = (s.hashCode() and 0xFFFF).toString(16).padStart(4, '0')
        return "len=${s.length}#$h"
    }

    private fun logFile(ctx: Context): File =
        File(ctx.filesDir, "diag").apply { mkdirs() }.let { File(it, "autofill.log") }
}
