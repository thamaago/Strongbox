package com.strongbox.vault

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardClearPolicyTest {

    @Test
    fun clearsOnlyWhenTokenAndFingerprintMatch() {
        val secret = "SuperSecret!123"
        val fp = NativeClipboard.fingerprint(secret)

        // Matching token and content -> clear
        assertTrue(NativeClipboard.shouldClear(1L, 1L, fp, secret))

        // User copied newer text from another app -> do NOT clear
        assertFalse(NativeClipboard.shouldClear(1L, 1L, fp, "other app text"))

        // User copied another Strongbox field (token advanced) -> do NOT clear
        assertFalse(NativeClipboard.shouldClear(1L, 2L, fp, secret))

        // Clipboard already empty -> do NOT clear
        assertFalse(NativeClipboard.shouldClear(1L, 1L, fp, ""))
        assertFalse(NativeClipboard.shouldClear(1L, 1L, fp, null))
    }
}
