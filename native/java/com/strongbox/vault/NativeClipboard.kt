package com.strongbox.vault

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * NativeClipboard — menyalin secret langsung ke ClipboardManager Android tanpa
 * mengembalikan plaintext ke JavaScript/WebView (CP-041.2 Remediation).
 *
 * - Menandai konten sensitif dengan `EXTRA_IS_SENSITIVE = true`.
 * - Menyimpan hanya token monotonik + sidik jari SHA-256 (bukan plaintext)
 *   agar auto-clear TIDAK pernah menghapus clipboard baru milik aplikasi lain.
 */
object NativeClipboard {

    private const val DEFAULT_CLEAR_MS = 30_000L
    private const val MIN_CLEAR_MS = 5_000L
    private const val MAX_CLEAR_MS = 120_000L
    private const val EXTRA_IS_SENSITIVE_FALLBACK = "android.content.extra.IS_SENSITIVE"

    private val sequence = AtomicLong(0L)
    @Volatile private var activeToken: Long = 0L
    @Volatile private var activeFingerprint: String? = null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun fingerprint(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Keputusan murni (mudah diuji di JVM): hapus hanya jika token & sidik jari cocok. */
    internal fun shouldClear(
        scheduledToken: Long,
        currentToken: Long,
        scheduledFingerprint: String,
        currentClipboardText: String?,
    ): Boolean {
        if (scheduledToken != currentToken) return false
        if (currentClipboardText.isNullOrEmpty()) return false
        return fingerprint(currentClipboardText) == scheduledFingerprint
    }

    fun copySensitive(context: Context, value: String, clearAfterMs: Long = DEFAULT_CLEAR_MS) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: throw IllegalStateException("clipboard_unavailable")

        val clip = ClipData.newPlainText("strongbox", value)
        val extras = PersistableBundle().apply {
            val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ClipDescription.EXTRA_IS_SENSITIVE
            } else {
                EXTRA_IS_SENSITIVE_FALLBACK
            }
            putBoolean(key, true)
        }
        clip.description.extras = extras
        cm.setPrimaryClip(clip)

        val token = sequence.incrementAndGet()
        val fp = fingerprint(value)
        activeToken = token
        activeFingerprint = fp

        val delay = clearAfterMs.coerceIn(MIN_CLEAR_MS, MAX_CLEAR_MS)
        mainHandler.postDelayed({
            try {
                val current = cm.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(context)?.toString()
                if (shouldClear(token, activeToken, fp, current)) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        cm.clearPrimaryClip()
                    } else {
                        cm.setPrimaryClip(ClipData.newPlainText("", ""))
                    }
                    if (activeToken == token) {
                        activeFingerprint = null
                    }
                }
            } catch (_: Exception) {
                // Best-effort auto-clear; jangan crash aplikasi.
            }
        }, delay)
    }
}
