package com.strongbox.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSecurityAuditTest {

    @Test
    fun detectsWeakAndReusedWithoutExposingPlaintext() {
        val summary = NativeSecurityAudit.analyze(
            listOf(
                NativeSecurityAudit.AuditCandidate("e1", "Bank", "Password", "123456"),
                NativeSecurityAudit.AuditCandidate("e2", "Shop", "Password", "123456"),
                NativeSecurityAudit.AuditCandidate("e3", "Work", "Password", "X9!kL2#mQ8@zP4\$vR7"),
            )
        )
        assertEquals(3, summary.total)
        assertEquals(2, summary.weak.size)
        assertEquals(2, summary.reused.size)
        assertEquals(1, summary.reusedGroupCount)
        assertEquals(1, summary.safeCount)
        assertEquals(2, summary.issueEntryCount)
        assertEquals(33, summary.score)
        assertTrue(summary.breachCheckAvailable)
        assertEquals(NativeHibp.STATUS_NOT_CHECKED, summary.breachStatus)
        assertNull(summary.lastAuditAt)

        val serialized = summary.toString()
        assertFalse(serialized.contains("123456"))
        assertFalse(serialized.contains("X9!kL2#mQ8@zP4\$vR7"))
        // Pastikan tidak ada hash SHA-1 password "123456" (7C4A8D09CA3762AF61E59520943DC26494F8941B)
        assertFalse(serialized.uppercase().contains("7C4A8D09"))
    }

    @Test
    fun multipleDuplicateGroupsCountedSeparately() {
        val summary = NativeSecurityAudit.analyze(
            listOf(
                NativeSecurityAudit.AuditCandidate("e1", "A", "Password", "StrongA!9xQ2#m"),
                NativeSecurityAudit.AuditCandidate("e2", "B", "Password", "StrongA!9xQ2#m"),
                NativeSecurityAudit.AuditCandidate("e3", "C", "Password", "StrongB!4kL8@z"),
                NativeSecurityAudit.AuditCandidate("e4", "D", "Password", "StrongB!4kL8@z"),
                NativeSecurityAudit.AuditCandidate("e5", "E", "Password", "UniqueC!7pR1\$w"),
            )
        )
        assertEquals(2, summary.reusedGroupCount)
        assertEquals(4, summary.reused.size)
        assertEquals(0, summary.weak.size)
        assertEquals(1, summary.safeCount)
        assertEquals(4, summary.issueEntryCount)
    }

    @Test
    fun differentStrongPasswordsHaveNoIssues() {
        val summary = NativeSecurityAudit.analyze(
            listOf(
                NativeSecurityAudit.AuditCandidate("e1", "One", "Password", "A7!mQ2#zK9@pL4\$vR8"),
                NativeSecurityAudit.AuditCandidate("e2", "Two", "Password", "B3^nW6*yJ1&tM5%cX2"),
            )
        )
        assertEquals(0, summary.weak.size)
        assertEquals(0, summary.reused.size)
        assertEquals(0, summary.reusedGroupCount)
        assertEquals(2, summary.safeCount)
        assertEquals(100, summary.score)
    }

    @Test
    fun emptyPasswordValuesAreIgnoredForDuplicateGrouping() {
        val summary = NativeSecurityAudit.analyze(
            listOf(
                NativeSecurityAudit.AuditCandidate("e1", "Empty1", "Password", ""),
                NativeSecurityAudit.AuditCandidate("e2", "Empty2", "Password", ""),
            )
        )
        assertEquals(0, summary.reused.size)
        assertEquals(0, summary.reusedGroupCount)
        assertEquals(2, summary.weak.size)
    }

    @Test
    fun largeVaultAuditCompletesDeterministically() {
        val candidates = (0 until 1200).map { i ->
            val pw = if (i % 100 == 0) {
                "SharedStrong!9xQ2#mZ"
            } else {
                "UniquePass!${i}#mQ8@zP4\$vR"
            }
            NativeSecurityAudit.AuditCandidate("e$i", "Entry $i", "Password", pw)
        }
        val summary = NativeSecurityAudit.analyze(candidates)
        assertEquals(1200, summary.total)
        assertEquals(1, summary.reusedGroupCount)
        assertEquals(12, summary.reused.size)
        assertEquals(0, summary.weak.size)
    }

    @Test
    fun emptyVaultReturnsPerfectScore() {
        val summary = NativeSecurityAudit.analyze(emptyList())
        assertEquals(0, summary.total)
        assertEquals(100, summary.score)
        assertEquals(0, summary.reusedGroupCount)
        assertTrue(summary.weak.isEmpty())
        assertTrue(summary.reused.isEmpty())
    }
}
