package com.strongbox.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeHibpTest {

    // SHA-1("password") = 5BAA61E4C9B93F3F0682250B6CF8331B7EE68FD8
    private val pwHash = "5BAA61E4C9B93F3F0682250B6CF8331B7EE68FD8"
    private val pwPrefix = pwHash.substring(0, 5)
    private val pwSuffix = pwHash.substring(5)

    @Test
    fun sha1MatchesKnownVector() {
        assertEquals(pwHash, NativeHibp.sha1HexUpper("password"))
    }

    @Test
    fun sendsOnlyFiveCharPrefixDeduplicatesAndDetectsBreach() {
        val sentPrefixes = mutableListOf<String>()
        val result = NativeHibp.checkCandidates(
            candidates = listOf(
                NativeSecurityAudit.AuditCandidate("e1", "Old", "Password", "password"),
                NativeSecurityAudit.AuditCandidate("e2", "Dup", "Password", "password"),
            ),
            fetcher = { prefix ->
                sentPrefixes.add(prefix)
                // Sertakan entri padding (count 0) dan sufiks asli.
                "00000000000000000000000000000000000:0\n$pwSuffix:42\n"
            },
            nowProvider = { 123456L },
        )

        assertEquals(listOf(pwPrefix), sentPrefixes)
        assertTrue(sentPrefixes.all { it.length == 5 })
        assertEquals(NativeHibp.STATUS_BREACHED, result.status)
        assertEquals(2, result.checkedCount)
        assertEquals(1, result.uniquePrefixCount)
        assertEquals(2, result.breachedCount)
        assertEquals(0, result.unavailableCount)
        assertEquals(42, result.breached[0].count)
        assertEquals(123456L, result.checkedAt)

        // Tidak boleh ada password, hash penuh, sufiks, atau prefix dalam respons.
        val serialized = result.toString()
        assertFalse(serialized.contains("password"))
        assertFalse(serialized.contains(pwHash))
        assertFalse(serialized.contains(pwSuffix))
        assertFalse(serialized.contains(pwPrefix))
    }

    @Test
    fun paddingCountZeroIsNotTreatedAsBreached() {
        val result = NativeHibp.checkCandidates(
            candidates = listOf(
                NativeSecurityAudit.AuditCandidate("e1", "Safe", "Password", "password"),
            ),
            fetcher = { "$pwSuffix:0\n" },
        )
        assertEquals(NativeHibp.STATUS_CLEAN, result.status)
        assertEquals(0, result.breachedCount)
        assertEquals(0, result.unavailableCount)
    }

    @Test
    fun networkFailureReturnsUnavailableNeverClean() {
        val result = NativeHibp.checkCandidates(
            candidates = listOf(
                NativeSecurityAudit.AuditCandidate("e1", "Bank", "Password", "X9!kL2#mQ8@zP4\$vR7"),
            ),
            fetcher = { null },
        )
        assertEquals(NativeHibp.STATUS_UNAVAILABLE, result.status)
        assertEquals(0, result.breachedCount)
        assertEquals(1, result.unavailableCount)
    }

    @Test
    fun mixedSuccessAndFailureWithNoBreachReturnsUnavailableNeverClean() {
        val hashA = NativeHibp.sha1HexUpper("Alpha!9xQ2#mZ")
        val prefixA = hashA.substring(0, 5)
        val result = NativeHibp.checkCandidates(
            candidates = listOf(
                NativeSecurityAudit.AuditCandidate("e1", "A", "Password", "Alpha!9xQ2#mZ"),
                NativeSecurityAudit.AuditCandidate("e2", "B", "Password", "Beta!4kL8@wN"),
            ),
            fetcher = { prefix ->
                if (prefix == prefixA) "00000000000000000000000000000000000:0\n" else null
            },
        )
        assertEquals(NativeHibp.STATUS_UNAVAILABLE, result.status)
        assertEquals(1, result.unavailableCount)
        assertEquals(0, result.breachedCount)
    }

    @Test
    fun sessionInvalidationMidScanAbortsCleanly() {
        var calls = 0
        try {
            NativeHibp.checkCandidates(
                candidates = listOf(
                    NativeSecurityAudit.AuditCandidate("e1", "A", "Password", "Alpha!9xQ2#mZ"),
                    NativeSecurityAudit.AuditCandidate("e2", "B", "Password", "Beta!4kL8@wN"),
                ),
                fetcher = {
                    calls++
                    "00000000000000000000000000000000000:0\n"
                },
                isSessionValid = { calls == 0 },
            )
            assertTrue("Expected SessionInvalidatedException", false)
        } catch (_: NativeHibp.SessionInvalidatedException) {
            // Expected: aborted without returning partial results.
        }
    }

    @Test
    fun emptyCandidatesReturnsCleanWithZeroRequests() {
        var calls = 0
        val result = NativeHibp.checkCandidates(
            candidates = emptyList(),
            fetcher = { calls++; null },
        )
        assertEquals(0, calls)
        assertEquals(NativeHibp.STATUS_CLEAN, result.status)
        assertEquals(0, result.checkedCount)
    }
}
