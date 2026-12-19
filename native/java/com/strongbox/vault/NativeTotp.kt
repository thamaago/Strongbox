package com.strongbox.vault

import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.util.Arrays
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

/**
 * NativeTotp — perhitungan TOTP (RFC 6238) murni di native Kotlin (CP-041.2 Remediation).
 *
 * Menerima secret Base32 mentah atau URI `otpauth://totp/...` dari VaultDao di dalam
 * TCB native, dan hanya mengembalikan `{ code, period, remainingSeconds, digits }`.
 * Secret TOTP tidak pernah dikembalikan ke lapisan JavaScript/WebView.
 */
object NativeTotp {

    private const val B32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    data class TotpParams(
        val secret: String,
        val digits: Int,
        val period: Int,
        val hmacAlgorithm: String,
    )

    data class TotpCodeResult(
        val code: String,
        val period: Int,
        val remainingSeconds: Int,
        val digits: Int,
    )

    class InvalidTotpException(code: String = "invalid_totp") : IllegalArgumentException(code)

    fun base32Decode(input: String): ByteArray {
        val clean = input.uppercase().replace(Regex("[\\s=-]"), "")
        if (clean.isEmpty()) throw InvalidTotpException("invalid_totp")
        var bits = 0
        var buffer = 0
        val out = ArrayList<Byte>((clean.length * 5) / 8 + 1)
        for (ch in clean) {
            val v = B32_ALPHABET.indexOf(ch)
            if (v < 0) throw InvalidTotpException("invalid_totp")
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer ushr bits) and 0xff).toByte())
            }
        }
        if (out.isEmpty()) throw InvalidTotpException("invalid_totp")
        return ByteArray(out.size) { out[it] }
    }

    fun parse(rawValue: String): TotpParams {
        val v = rawValue.trim()
        if (v.isEmpty()) throw InvalidTotpException("invalid_totp")
        if (v.lowercase().startsWith("otpauth://")) {
            val uri = try {
                URI(v)
            } catch (_: Exception) {
                throw InvalidTotpException("invalid_totp")
            }
            val params = parseQuery(uri.rawQuery ?: "")
            val secret = params["secret"]?.trim().orEmpty()
            if (secret.isEmpty()) throw InvalidTotpException("invalid_totp")
            val algo = when (params["algorithm"]?.uppercase()) {
                "SHA256", "SHA-256" -> "HmacSHA256"
                "SHA512", "SHA-512" -> "HmacSHA512"
                else -> "HmacSHA1"
            }
            val digits = (params["digits"]?.toIntOrNull() ?: 6).coerceIn(4, 10)
            val period = (params["period"]?.toIntOrNull() ?: 30).coerceAtLeast(5)
            // Validasi Base32 sejak parse
            val check = base32Decode(secret)
            Arrays.fill(check, 0.toByte())
            return TotpParams(secret = secret, digits = digits, period = period, hmacAlgorithm = algo)
        }
        val check = base32Decode(v)
        Arrays.fill(check, 0.toByte())
        return TotpParams(secret = v, digits = 6, period = 30, hmacAlgorithm = "HmacSHA1")
    }

    fun generate(rawValue: String, timestampMs: Long = System.currentTimeMillis()): TotpCodeResult {
        val params = parse(rawValue)
        val epochSec = Math.floorDiv(timestampMs, 1000L)
        val counter = Math.floorDiv(epochSec, params.period.toLong())
        val rem = params.period - Math.floorMod(epochSec, params.period.toLong()).toInt()
        val msg = ByteBuffer.allocate(8).putLong(counter).array()

        var keyBytes: ByteArray? = null
        var macBytes: ByteArray? = null
        try {
            keyBytes = base32Decode(params.secret)
            val mac = Mac.getInstance(params.hmacAlgorithm)
            mac.init(SecretKeySpec(keyBytes, params.hmacAlgorithm))
            macBytes = mac.doFinal(msg)

            val off = macBytes[macBytes.size - 1].toInt() and 0x0f
            val bin = ((macBytes[off].toInt() and 0x7f) shl 24) or
                ((macBytes[off + 1].toInt() and 0xff) shl 16) or
                ((macBytes[off + 2].toInt() and 0xff) shl 8) or
                (macBytes[off + 3].toInt() and 0xff)
            val mod = 10.0.pow(params.digits.toDouble()).toLong()
            val code = (bin.toLong() % mod).toString().padStart(params.digits, '0')
            return TotpCodeResult(
                code = code,
                period = params.period,
                remainingSeconds = rem,
                digits = params.digits,
            )
        } finally {
            keyBytes?.let { Arrays.fill(it, 0.toByte()) }
            macBytes?.let { Arrays.fill(it, 0.toByte()) }
            Arrays.fill(msg, 0.toByte())
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in query.split("&")) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8").lowercase()
            val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            map[k] = v
        }
        return map
    }
}
