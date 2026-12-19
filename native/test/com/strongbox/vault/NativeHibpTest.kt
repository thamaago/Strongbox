package com.strongbox.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun candidateDigestDoesNotRetainPlaintextReferenceOrExposeHashes() {
        val secret = "SuperSecret!9xQ2#mZ"
        val digests = NativeHibp.prepareDigests(
            listOf(NativeSecurityAudit.AuditCandidate("e1", "Bank", "Password", secret))
        )
        assertEquals(1, digests.size)
        val d = digests[0]

        // Pastikan class CandidateDigest tidak menyimpan field AuditCandidate / value plaintext.
        val fields = d.javaClass.declaredFields.map { it.type to it.name }
        assertFalse(fields.any { it.first == NativeSecurityAudit.AuditCandidate::class.java })
        assertFalse(fields.any { it.second == "value" || it.second == "candidate" })

        val s = d.toString()
        assertFalse(s.contains(secret))
        assertFalse(s.contains(d.prefix))
        assertFalse(s.contains(d.suffix))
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
    fun passwordEditedDuringHibpDiscardsStaleResult() {
        val startRev = VaultDao.currentAuditDataRevision()
        val digests = NativeHibp.prepareDigests(
            listOf(NativeSecurityAudit.AuditCandidate("e1", "Bank", "Password", "Alpha!9xQ2#mZ"))
        )
        try {
            NativeHibp.checkPreparedDigests(
                digests = digests,
                fetcher = {
                    // Simulasikan edit password yang menaikkan revisi data di tengah request.
                    VaultDao.bumpAuditDataRevision()
                    "00000000000000000000000000000000000:0\n"
                },
                isDataCurrent = { VaultDao.currentAuditDataRevision() == startRev },
            )
            assertTrue("Expected StaleAuditException after password edit", false)
        } catch (_: NativeHibp.StaleAuditException) {
            // Expected.
        }
    }

    @Test
    fun entryDeletedDuringHibpDiscardsStaleResult() {
        val coord = NativeHibp.AuditCoordinator()
        val revBefore = VaultDao.currentAuditDataRevision()
        val token = coord.tryBeginRun(startGen = 1L, startDataRevision = revBefore)
        assertNotNull(token)
        try {
            // Simulasikan penghapusan entri yang menaikkan revisi data.
            VaultDao.bumpAuditDataRevision()
            var published = false
            val outcome = coord.tryPublish(
                token = token!!,
                isUnlocked = true,
                currentGen = 1L,
                currentDataRevision = VaultDao.currentAuditDataRevision(),
                onPublish = { published = true },
            )
            assertEquals(NativeHibp.PublishOutcome.STALE_DATA, outcome)
            assertFalse(published)
        } finally {
            coord.finishRun(token!!)
        }
    }

    @Test
    fun vaultLockedDuringHibpAbortsCleanly() {
        var unlocked = true
        try {
            NativeHibp.checkCandidates(
                candidates = listOf(
                    NativeSecurityAudit.AuditCandidate("e1", "A", "Password", "Alpha!9xQ2#mZ"),
                ),
                fetcher = {
                    unlocked = false
                    "00000000000000000000000000000000000:0\n"
                },
                isSessionValid = { unlocked },
            )
            assertTrue("Expected SessionInvalidatedException on lock", false)
        } catch (_: NativeHibp.SessionInvalidatedException) {
            // Expected.
        }
    }

    @Test
    fun sessionGenerationChangeDuringHibpRejectsPublish() {
        val coord = NativeHibp.AuditCoordinator()
        val token = coord.tryBeginRun(startGen = 10L, startDataRevision = 5L)!!
        try {
            var published = false
            val outcome = coord.tryPublish(
                token = token,
                isUnlocked = true,
                currentGen = 11L, // lock + unlock menaikkan authGeneration
                currentDataRevision = 5L,
                onPublish = { published = true },
            )
            assertEquals(NativeHibp.PublishOutcome.STALE_SESSION, outcome)
            assertFalse(published)
        } finally {
            coord.finishRun(token)
        }
    }

    @Test
    fun twoConcurrentHibpRequestsEnforceSingleFlight() {
        val coord = NativeHibp.AuditCoordinator()
        val first = coord.tryBeginRun(startGen = 1L, startDataRevision = 0L)
        assertNotNull(first)
        assertTrue(coord.isRunning())

        val second = coord.tryBeginRun(startGen = 1L, startDataRevision = 0L)
        assertNull(second)

        coord.finishRun(first!!)
        assertFalse(coord.isRunning())

        val third = coord.tryBeginRun(startGen = 1L, startDataRevision = 0L)
        assertNotNull(third)
        coord.finishRun(third!!)
    }

    @Test
    fun staleRunCannotOverwriteNewerPublishedResult() {
        val coord = NativeHibp.AuditCoordinator()
        val older = coord.beginRunForTest(startGen = 1L, startDataRevision = 5L)
        val newer = coord.beginRunForTest(startGen = 1L, startDataRevision = 5L)

        var publishedTag = "none"
        val newerOutcome = coord.tryPublish(
            token = newer,
            isUnlocked = true,
            currentGen = 1L,
            currentDataRevision = 5L,
            onPublish = { publishedTag = "newer" },
        )
        assertEquals(NativeHibp.PublishOutcome.PUBLISHED, newerOutcome)
        assertEquals("newer", publishedTag)

        val olderOutcome = coord.tryPublish(
            token = older,
            isUnlocked = true,
            currentGen = 1L,
            currentDataRevision = 5L,
            onPublish = { publishedTag = "older" },
        )
        assertEquals(NativeHibp.PublishOutcome.STALE_RUN, olderOutcome)
        assertEquals("newer", publishedTag)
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
