package com.strongbox.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(1, summary.safeCount)
        assertEquals(2, summary.issueEntryCount)
        assertEquals(33, summary.score)
        assertFalse(summary.breachCheckAvailable)

        val serialized = summary.toString()
        assertFalse(serialized.contains("123456"))
        assertFalse(serialized.contains("X9!kL2#mQ8@zP4\$vR7"))
    }

    @Test
    fun emptyVaultReturnsPerfectScore() {
        val summary = NativeSecurityAudit.analyze(emptyList())
        assertEquals(0, summary.total)
        assertEquals(100, summary.score)
        assertTrue(summary.weak.isEmpty())
        assertTrue(summary.reused.isEmpty())
    }
}
