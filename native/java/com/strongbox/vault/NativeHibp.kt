package com.strongbox.vault

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Arrays
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * NativeHibp — pengecekan kebocoran password k-anonymity di native Kotlin (CP-041.4).
 *
 * KONTRAK KEAMANAN:
 *  - Kandidat plaintext dikonversi menjadi `CandidateDigest` (tanpa referensi ke
 *    `AuditCandidate` maupun plaintext `value`) **sebelum** I/O jaringan dimulai.
 *  - HANYA 5 karakter heksadesimal pertama (prefix) yang dikirim lewat HTTPS
 *    ke endpoint range Have I Been Pwned dengan header `Add-Padding: true`.
 *  - Pencocokan sufiks 35 karakter dilakukan 100% lokal.
 *  - Password, hash penuh, sufiks, maupun prefix TIDAK pernah dikembalikan ke JS
 *    dan TIDAK pernah dicatat ke log.
 *  - Buffer mutable sementara (`bytes`, `hash`, `chars`) di-zeroize di blok `finally`.
 *    (Catatan: `String` Kotlin/JVM immutable yang berasal dari kursor SQLite
 *    tidak dapat dijamin terhapus dari heap JVM/ART.)
 *  - Kegagalan jaringan/HTTP/timeout menghasilkan status `unavailable`, TIDAK pernah `clean`.
 *  - `AuditCoordinator` membatasi konkurensi (single-flight) dan mencegah hasil basi
 *    (akibat edit/hapus, lock/unlock, perubahan `authGeneration`, atau run lebih baru)
 *    menimpa status audit terbaru.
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
    class StaleAuditException : IllegalStateException("audit_stale")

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

    /**
     * Representasi minimal yang ditahan selama I/O jaringan.
     * Tidak menyimpan referensi ke `AuditCandidate` maupun plaintext password.
     * `toString()` disamarkan agar prefix/suffix tidak pernah bocor ke log.
     */
    class CandidateDigest(
        val entryId: String,
        val entryTitle: String,
        val label: String,
        internal val prefix: String,
        internal val suffix: String,
    ) {
        override fun toString(): String = "CandidateDigest(entryId=$entryId, label=$label)"
    }

    data class RunToken(
        val runId: Long,
        val startEpoch: String,
        val startGen: Long,
        val startDataRevision: Long,
    )

    enum class PublishOutcome {
        PUBLISHED,
        STALE_SESSION,
        STALE_DATA,
        STALE_RUN,
    }

    /**
     * Validasi apakah metadata HIBP yang tersimpan di SharedPreferences masih segar.
     * `sessionEpoch` unik per proses sehingga counter `authGeneration` dan `dataRevision`
     * yang kembali ke 0 setelah restart proses tidak pernah bertabrakan dengan metadata lama.
     */
    fun isPersistedMetadataFresh(
        savedEpoch: String?,
        savedGen: Long,
        savedRev: Long,
        currentEpoch: String,
        currentGen: Long,
        currentRev: Long,
    ): Boolean =
        savedEpoch != null &&
            savedEpoch == currentEpoch &&
            savedGen == currentGen &&
            savedRev == currentRev

    /**
     * Koordinator konkurensi & konsistensi snapshot audit HIBP.
     * - Maksimum 1 audit HIBP aktif (`inFlight` single-flight).
     * - `runId` monotonik mencegah run lama menimpa hasil run baru.
     * - Urutan kunci: pemanggil wajib memegang `NativeVaultSession.sessionLock`
     *   saat memanggil `tryPublish(...)` (urutan: `sessionLock -> publishLock`).
     */
    class AuditCoordinator {
        private val inFlight = AtomicBoolean(false)
        private val latestIssuedRunId = AtomicLong(0L)
        private val latestPublishedRunId = AtomicLong(0L)
        private val activeRunId = AtomicLong(-1L)
        private val publishLock = Any()

        fun tryBeginRun(
            startEpoch: String,
            startGen: Long,
            startDataRevision: Long,
        ): RunToken? {
            if (!inFlight.compareAndSet(false, true)) return null
            val runId = latestIssuedRunId.incrementAndGet()
            activeRunId.set(runId)
            return RunToken(runId, startEpoch, startGen, startDataRevision)
        }

        /** Hanya untuk pengujian deterministik overlap dua run & penolakan hasil basi. */
        internal fun beginRunForTest(
            startEpoch: String,
            startGen: Long,
            startDataRevision: Long,
        ): RunToken {
            val runId = latestIssuedRunId.incrementAndGet()
            return RunToken(runId, startEpoch, startGen, startDataRevision)
        }

        fun isSnapshotValid(
            token: RunToken,
            isUnlocked: Boolean,
            currentEpoch: String,
            currentGen: Long,
            currentDataRevision: Long,
        ): Boolean {
            if (!isUnlocked || currentEpoch != token.startEpoch || currentGen != token.startGen) {
                return false
            }
            if (currentDataRevision != token.startDataRevision) return false
            return token.runId > latestPublishedRunId.get()
        }

        fun tryPublish(
            token: RunToken,
            isUnlocked: Boolean,
            currentEpoch: String,
            currentGen: Long,
            currentDataRevision: Long,
            onPublish: () -> Unit,
        ): PublishOutcome = synchronized(publishLock) {
            if (!isUnlocked || currentEpoch != token.startEpoch || currentGen != token.startGen) {
                return PublishOutcome.STALE_SESSION
            }
            if (currentDataRevision != token.startDataRevision) {
                return PublishOutcome.STALE_DATA
            }
            if (token.runId <= latestPublishedRunId.get()) {
                return PublishOutcome.STALE_RUN
            }
            onPublish()
            latestPublishedRunId.set(token.runId)
            return PublishOutcome.PUBLISHED
        }

        fun finishRun(token: RunToken) {
            if (activeRunId.compareAndSet(token.runId, -1L)) {
                inFlight.set(false)
            }
        }

        fun isRunning(): Boolean = inFlight.get()
    }

    val coordinator = AuditCoordinator()

    /**
     * Hitung SHA-1 dan ekstrak `(prefix5, suffix35)` langsung dari buffer `CharArray` mutable
     * tanpa membuat `String` hex 40-karakter penuh. Buffer `bytes`, `hash`, dan `chars`
     * di-zeroize di blok `finally`.
     */
    internal fun sha1PrefixAndSuffix(input: String): Pair<String, String> {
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
            return Pair(String(chars, 0, 5), String(chars, 5, 35))
        } finally {
            Arrays.fill(hash, 0.toByte())
            Arrays.fill(chars, '\u0000')
        }
    }

    /**
     * Konversi kandidat plaintext menjadi `CandidateDigest` minimal.
     * Pemanggil dapat segera melepas list `candidates` sebelum I/O jaringan dimulai.
     */
    fun prepareDigests(candidates: List<NativeSecurityAudit.AuditCandidate>): List<CandidateDigest> {
        val out = ArrayList<CandidateDigest>(candidates.size)
        for (c in candidates) {
            if (c.value.isEmpty()) continue
            val (prefix, suffix) = sha1PrefixAndSuffix(c.value)
            out.add(
                CandidateDigest(
                    entryId = c.entryId,
                    entryTitle = c.entryTitle,
                    label = c.label,
                    prefix = prefix,
                    suffix = suffix,
                )
            )
        }
        return out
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
     * Cek digest yang sudah disiapkan (tanpa menahan plaintext `AuditCandidate` selama jaringan).
     */
    fun checkPreparedDigests(
        digests: List<CandidateDigest>,
        fetcher: (String) -> String? = ::defaultFetchRange,
        isSessionValid: () -> Boolean = { true },
        isDataCurrent: () -> Boolean = { true },
        nowProvider: () -> Long = System::currentTimeMillis,
    ): HibpSummary {
        if (!isSessionValid()) throw SessionInvalidatedException()
        if (!isDataCurrent()) throw StaleAuditException()

        if (digests.isEmpty()) {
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

        val uniquePrefixes = LinkedHashSet<String>()
        for (d in digests) uniquePrefixes.add(d.prefix)

        val prefixResults = HashMap<String, Map<String, Int>?>(uniquePrefixes.size)
        try {
            for (prefix in uniquePrefixes) {
                if (!isSessionValid()) throw SessionInvalidatedException()
                if (!isDataCurrent()) throw StaleAuditException()
                val body = try {
                    fetcher(prefix)
                } catch (_: Exception) {
                    null
                }
                if (!isSessionValid()) throw SessionInvalidatedException()
                if (!isDataCurrent()) throw StaleAuditException()
                prefixResults[prefix] = body?.let(::parseRangeResponse)
            }

            val breached = mutableListOf<BreachedItem>()
            var unavailableCount = 0
            for (d in digests) {
                val map = prefixResults[d.prefix]
                if (map == null) {
                    unavailableCount++
                } else {
                    val count = map[d.suffix]
                    if (count != null && count > 0) {
                        breached.add(
                            BreachedItem(
                                entryId = d.entryId,
                                entryTitle = d.entryTitle,
                                label = d.label,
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
                checkedCount = digests.size,
                uniquePrefixCount = uniquePrefixes.size,
                breachedCount = breached.size,
                unavailableCount = unavailableCount,
                breached = breached,
                checkedAt = nowProvider(),
            )
        } finally {
            prefixResults.clear()
        }
    }

    /** Convenience wrapper: langsung konversi kandidat ke digest lalu lepaskan referensi plaintext. */
    fun checkCandidates(
        candidates: List<NativeSecurityAudit.AuditCandidate>,
        fetcher: (String) -> String? = ::defaultFetchRange,
        isSessionValid: () -> Boolean = { true },
        isDataCurrent: () -> Boolean = { true },
        nowProvider: () -> Long = System::currentTimeMillis,
    ): HibpSummary {
        val digests = prepareDigests(candidates)
        return checkPreparedDigests(
            digests = digests,
            fetcher = fetcher,
            isSessionValid = isSessionValid,
            isDataCurrent = isDataCurrent,
            nowProvider = nowProvider,
        )
    }
}
