package com.strongbox.vault

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Arrays
import java.util.Locale

/**
 * NativeHibp — pengecekan kebocoran password k-anonymity di native Kotlin (CP-041.4).
 *
 * KONTRAK KEAMANAN:
 *  - Password di-hash SHA-1 secara lokal di dalam native Kotlin.
 *  - HANYA 5 karakter heksadesimal pertama (prefix) yang dikirim lewat HTTPS
 *    ke endpoint range Have I Been Pwned dengan header `Add-Padding: true`.
 *  - Pencocokan sufiks 35 karakter dilakukan 100% lokal.
 *  - Password, hash penuh, sufiks, maupun prefix TIDAK pernah dikembalikan ke JS
 *    dan TIDAK pernah dicatat ke log.
 *  - Buffer byte sementara (`passwordBytes`, `digest`) di-zeroize di blok `finally`.
 *    (Catatan: `String` Kotlin/JVM immutable yang berasal dari kursor SQLite
 *    tidak dapat dijamin terhapus dari memori JVM.)
 *  - Kegagalan jaringan/HTTP/timeout menghasilkan status `unavailable`, TIDAK pernah `clean`.
 */
object NativeHibp {

    private const val API_BASE = "https://api.pwnedpasswords.com/range/"
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_RESPONSE_BYTES = 1 * 1024 * 1024 // 1 MiB safety cap
    private val HEX_CHARS = "0123456789ABCDEF".toCharArray()
    private val PREFIX_REGEX = Regex("^[0-9A-F]{5}$")

    const val STATUS_NOT_CHECKED = "not_checked"
    const val STATUS_CLEAN = "clean"
    const val STATUS_BREACHED = "breached"
    const val STATUS_UNAVAILABLE = "unavailable"

    class SessionInvalidatedException : IllegalStateException("vault_locked")

    data class BreachedItem(
        val entryId: String,
        val entryTitle: String,
        val label: String,
        val count: Int,
    )

    data class HibpSummary(
        val status: String,
        val checkedCount: Int,
        val uniquePrefixCount: Int,
        val breachedCount: Int,
        val unavailableCount: Int,
        val breached: List<BreachedItem>,
        val checkedAt: Long,
    )

    private data class CandidateHash(
        val candidate: NativeSecurityAudit.AuditCandidate,
        val prefix: String,
        val suffix: String,
    )

    /** Hitung SHA-1 uppercase 40-char hex dan zeroize buffer sementara. */
    internal fun sha1HexUpper(input: String): String {
        val bytes = input.toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-1")
        val hash = try {
            digest.digest(bytes)
        } finally {
            Arrays.fill(bytes, 0.toByte())
        }
        val chars = CharArray(hash.size * 2)
        try {
            for (i in hash.indices) {
                val v = hash[i].toInt() and 0xFF
                chars[i * 2] = HEX_CHARS[v ushr 4]
                chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(chars)
        } finally {
            Arrays.fill(hash, 0.toByte())
            Arrays.fill(chars, '\u0000')
        }
    }

    /** Parse respons `SUFFIX:COUNT` dari HIBP menjadi peta sufiks -> jumlah (> 0). */
    internal fun parseRangeResponse(body: String): Map<String, Int> {
        val map = HashMap<String, Int>(256)
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon != 35) continue
            val suf = line.substring(0, 35).uppercase(Locale.US)
            val count = line.substring(colon + 1).toIntOrNull() ?: continue
            // Add-Padding memakai count 0 untuk menyamarkan ukuran respons.
            if (count > 0) {
                map[suf] = count
            }
        }
        return map
    }

    /** Fetcher HTTPS bawaan dengan validasi prefix ketat, timeout, dan batas ukuran respons. */
    fun defaultFetchRange(prefix5: String): String? {
        if (!PREFIX_REGEX.matches(prefix5)) return null
        val url = URL(API_BASE + prefix5)
        if (url.protocol != "https") return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Add-Padding", "true")
                setRequestProperty("User-Agent", "Strongbox-Android")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            val sb = StringBuilder()
            var totalBytes = 0
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                val buf = CharArray(4096)
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    totalBytes += n
                    if (totalBytes > MAX_RESPONSE_BYTES) return null
                    sb.append(buf, 0, n)
                }
            }
            sb.toString()
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Cek kandidat audit secara k-anonymity dengan deduplikasi prefix 5-char.
     *
     * @param candidates kandidat field secret non-TOTP dari `VaultDao`.
     * @param fetcher fungsi HTTP range fetcher (diinjeksi untuk unit test offline).
     * @param isSessionValid callback pengecekan unlock & `authGeneration` sebelum tiap request.
     * @param nowProvider penyedia timestamp (diinjeksi untuk test deterministik).
     */
    fun checkCandidates(
        candidates: List<NativeSecurityAudit.AuditCandidate>,
        fetcher: (String) -> String? = ::defaultFetchRange,
        isSessionValid: () -> Boolean = { true },
        nowProvider: () -> Long = System::currentTimeMillis,
    ): HibpSummary {
        if (!isSessionValid()) throw SessionInvalidatedException()

        val valid = candidates.filter { it.value.isNotEmpty() }
        if (valid.isEmpty()) {
            return HibpSummary(
                status = STATUS_CLEAN,
                checkedCount = 0,
                uniquePrefixCount = 0,
                breachedCount = 0,
                unavailableCount = 0,
                breached = emptyList(),
                checkedAt = nowProvider(),
            )
        }

        val hashed = valid.map { c ->
            val full = sha1HexUpper(c.value)
            CandidateHash(c, full.substring(0, 5), full.substring(5))
        }

        val uniquePrefixes = LinkedHashSet<String>()
        for (h in hashed) uniquePrefixes.add(h.prefix)

        val prefixResults = HashMap<String, Map<String, Int>?>(uniquePrefixes.size)
        for (prefix in uniquePrefixes) {
            if (!isSessionValid()) throw SessionInvalidatedException()
            val body = try {
                fetcher(prefix)
            } catch (_: Exception) {
                null
            }
            if (!isSessionValid()) throw SessionInvalidatedException()
            prefixResults[prefix] = body?.let(::parseRangeResponse)
        }

        val breached = mutableListOf<BreachedItem>()
        var unavailableCount = 0
        for (h in hashed) {
            val map = prefixResults[h.prefix]
            if (map == null) {
                unavailableCount++
            } else {
                val count = map[h.suffix]
                if (count != null && count > 0) {
                    breached.add(
                        BreachedItem(
                            entryId = h.candidate.entryId,
                            entryTitle = h.candidate.entryTitle,
                            label = h.candidate.label,
                            count = count,
                        )
                    )
                }
            }
        }

        val status = when {
            breached.isNotEmpty() -> STATUS_BREACHED
            unavailableCount > 0 -> STATUS_UNAVAILABLE
            else -> STATUS_CLEAN
        }

        return HibpSummary(
            status = status,
            checkedCount = hashed.size,
            uniquePrefixCount = uniquePrefixes.size,
            breachedCount = breached.size,
            unavailableCount = unavailableCount,
            breached = breached,
            checkedAt = nowProvider(),
        )
    }
}
