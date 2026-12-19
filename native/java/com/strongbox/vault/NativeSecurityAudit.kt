package com.strongbox.vault

import kotlin.math.log2
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * NativeSecurityAudit — analisis kekuatan & duplikasi password di native Kotlin
 * (CP-041.2 Remediation).
 *
 * Seluruh pembacaan field rahasia terjadi di dalam TCB native. Yang dikembalikan
 * ke JavaScript hanya metadata (`entryId`, `entryTitle`, `label`, `shared`, `score`).
 * Tidak ada password mentah maupun secret TOTP yang pernah meninggalkan lapisan native.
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
        val weak: List<WeakItem>,
        val reused: List<ReusedItem>,
        val breachCheckAvailable: Boolean = false,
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

    fun analyze(candidates: List<AuditCandidate>): AuditSummary {
        val weak = candidates.mapNotNull { c ->
            val score = estimateStrengthScore(c.value)
            if (score == 0) WeakItem(c.entryId, c.entryTitle, c.label, score) else null
        }

        val byValue = LinkedHashMap<String, MutableList<AuditCandidate>>()
        for (c in candidates) {
            byValue.getOrPut(c.value) { mutableListOf() }.add(c)
        }

        val reused = mutableListOf<ReusedItem>()
        for (group in byValue.values) {
            val uniqueEntryIds = group.map { it.entryId }.toSet()
            if (uniqueEntryIds.size > 1) {
                for (c in group) {
                    reused.add(ReusedItem(c.entryId, c.entryTitle, c.label, uniqueEntryIds.size))
                }
            }
        }

        val allEntries = candidates.map { it.entryId }.toSet()
        val issueEntries = (weak.map { it.entryId } + reused.map { it.entryId }).toSet()
        val safeCount = max(0, allEntries.size - issueEntries.size)
        val score = if (allEntries.isEmpty()) 100 else ((safeCount.toDouble() / allEntries.size) * 100.0).roundToInt()

        return AuditSummary(
            total = candidates.size,
            score = score,
            safeCount = safeCount,
            issueEntryCount = issueEntries.size,
            weak = weak,
            reused = reused,
            breachCheckAvailable = false,
        )
    }
}
