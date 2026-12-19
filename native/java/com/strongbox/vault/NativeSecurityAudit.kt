package com.strongbox.vault

import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * NativeSecurityAudit — analisis kekuatan & duplikasi password di native Kotlin
 * (CP-041.2 Remediation, diperluas CP-041.4).
 *
 * Seluruh pembacaan field rahasia terjadi di dalam TCB native. Yang dikembalikan
 * ke JavaScript hanya metadata (`entryId`, `entryTitle`, `label`, `shared`, `score`).
 * Pengelompokan duplikat memakai kunci HMAC-SHA256 epemeral per panggilan sehingga
 * tidak ada fingerprint password stabil maupun plaintext yang disimpan/diekspos.
 */
object NativeSecurityAudit {

    private val SEQUENCES = listOf(
        "abcdefghijklmnopqrstuvwxyz",
        "qwertyuiopasdfghjklzxcvbnm",
        "0123456789",
    )

    private val COMMON = listOf(
        "password", "passwd", "letmein", "welcome", "admin", "login", "master",
        "qwerty", "asdf", "zxcv", "iloveyou", "dragon", "monkey", "football",
        "sandi", "katasandi", "rahasia", "bismillah", "indonesia", "jakarta",
        "sayang", "cinta", "bandung", "surabaya",
    )

    private val YEAR_REGEX = Regex("(19[5-9]\\d|20[0-2]\\d)")

    data class AuditCandidate(
        val entryId: String,
        val entryTitle: String,
        val label: String,
        val value: String,
    )

    data class WeakItem(
        val entryId: String,
        val entryTitle: String,
        val label: String,
        val score: Int,
    )

    data class ReusedItem(
        val entryId: String,
        val entryTitle: String,
        val label: String,
        val shared: Int,
    )

    data class AuditSummary(
        val total: Int,
        val score: Int,
        val safeCount: Int,
        val issueEntryCount: Int,
        val reusedGroupCount: Int,
        val weak: List<WeakItem>,
        val reused: List<ReusedItem>,
        val breachCheckAvailable: Boolean = true,
        val breachStatus: String = NativeHibp.STATUS_NOT_CHECKED,
        val breachedCount: Int = 0,
        val unavailableCount: Int = 0,
        val lastAuditAt: Long? = null,
    )

    fun estimateStrengthScore(pw: String): Int {
        if (pw.isEmpty()) return 0
        var pool = 0
        if (pw.any { it in 'a'..'z' }) pool += 26
        if (pw.any { it in 'A'..'Z' }) pool += 26
        if (pw.any { it in '0'..'9' }) pool += 10
        if (pw.any { !it.isLetterOrDigit() }) pool += 33

        var bits = pw.length * log2(max(pool, 2).toDouble())
        val lower = pw.lowercase()

        for (w in COMMON) {
            if (lower.contains(w)) bits -= w.length * log2(26.0) * 0.9
        }

        var seqRun = 0
        for (i in 1 until lower.length) {
            val isSeq = SEQUENCES.any { s ->
                val a = s.indexOf(lower[i - 1])
                a >= 0 && (
                    (a + 1 < s.length && s[a + 1] == lower[i]) ||
                        (a - 1 >= 0 && s[a - 1] == lower[i])
                    )
            }
            if (isSeq) {
                seqRun++
                if (seqRun >= 2) bits -= 4.0
            } else {
                seqRun = 0
            }
        }

        for (i in 2 until pw.length) {
            if (pw[i] == pw[i - 1] && pw[i] == pw[i - 2]) bits -= 3.0
        }

        if (YEAR_REGEX.containsMatchIn(pw)) bits -= 8.0

        val effective = max(0, bits.roundToInt())
        return when {
            effective < 40 -> 0
            effective < 60 -> 1
            effective < 80 -> 2
            else -> 3
        }
    }

    private class ByteKey(val bytes: ByteArray) {
        override fun equals(other: Any?): Boolean = other is ByteKey && Arrays.equals(bytes, other.bytes)
        override fun hashCode(): Int = Arrays.hashCode(bytes)
    }

    fun analyze(
        candidates: List<AuditCandidate>,
        breachStatus: String = NativeHibp.STATUS_NOT_CHECKED,
        breachedCount: Int = 0,
        unavailableCount: Int = 0,
        lastAuditAt: Long? = null,
    ): AuditSummary {
        val weak = candidates.mapNotNull { c ->
            val score = estimateStrengthScore(c.value)
            if (score == 0) WeakItem(c.entryId, c.entryTitle, c.label, score) else null
        }

        val ephemeralKey = ByteArray(32)
        SecureRandom().nextBytes(ephemeralKey)
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(ephemeralKey, "HmacSHA256"))
        }

        val byTag = LinkedHashMap<ByteKey, MutableList<AuditCandidate>>()
        try {
            for (c in candidates) {
                if (c.value.isEmpty()) continue
                val raw = c.value.toByteArray(Charsets.UTF_8)
                val tag = try {
                    mac.doFinal(raw)
                } finally {
                    Arrays.fill(raw, 0.toByte())
                }
                byTag.getOrPut(ByteKey(tag)) { mutableListOf() }.add(c)
            }
        } finally {
            Arrays.fill(ephemeralKey, 0.toByte())
        }

        val reused = mutableListOf<ReusedItem>()
        var reusedGroupCount = 0
        for (group in byTag.values) {
            val uniqueEntryIds = group.map { it.entryId }.toSet()
            if (uniqueEntryIds.size > 1) {
                reusedGroupCount++
                for (c in group) {
                    reused.add(ReusedItem(c.entryId, c.entryTitle, c.label, uniqueEntryIds.size))
                }
            }
        }
        // Clear ephemeral tags after grouping.
        for (k in byTag.keys) Arrays.fill(k.bytes, 0.toByte())

        val allEntries = candidates.map { it.entryId }.toSet()
        val issueEntries = (weak.map { it.entryId } + reused.map { it.entryId }).toSet()
        val safeCount = max(0, allEntries.size - issueEntries.size)
        val score = if (allEntries.isEmpty()) 100 else ((safeCount.toDouble() / allEntries.size) * 100.0).roundToInt()

        return AuditSummary(
            total = candidates.size,
            score = score,
            safeCount = safeCount,
            issueEntryCount = issueEntries.size,
            reusedGroupCount = reusedGroupCount,
            weak = weak,
            reused = reused,
            breachCheckAvailable = true,
            breachStatus = breachStatus,
            breachedCount = breachedCount,
            unavailableCount = unavailableCount,
            lastAuditAt = lastAuditAt,
        )
    }
}
