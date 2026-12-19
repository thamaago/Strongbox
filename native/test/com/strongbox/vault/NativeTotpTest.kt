package com.strongbox.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class NativeTotpTest {

    // RFC 6238 Appendix B test secrets (Base32 of "12345678901234567890" etc.)
    private val secretSha1 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    private val secretSha256 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA===="
    private val secretSha512 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNA="

    @Test
    fun rfc6238Sha1Vector() {
        val r = NativeTotp.generate(
            "otpauth://totp/Example:alice?secret=$secretSha1&digits=8&period=30&algorithm=SHA1",
            timestampMs = 59_000L
        )
        assertEquals("94287082", r.code)
        assertEquals(8, r.digits)
        assertEquals(30, r.period)
        assertEquals(1, r.remainingSeconds)
    }

    @Test
    fun rfc6238Sha256Vector() {
        val r = NativeTotp.generate(
            "otpauth://totp/Example:alice?secret=$secretSha256&digits=8&period=30&algorithm=SHA256",
            timestampMs = 59_000L
        )
        assertEquals("46119246", r.code)
    }

    @Test
    fun rfc6238Sha512Vector() {
        val r = NativeTotp.generate(
            "otpauth://totp/Example:alice?secret=$secretSha512&digits=8&period=30&algorithm=SHA512",
            timestampMs = 59_000L
        )
        assertEquals("90693936", r.code)
    }

    @Test
    fun rawBase32UsesDefaults() {
        val r = NativeTotp.generate(secretSha1, timestampMs = 59_000L)
        assertEquals("287082", r.code)
        assertEquals(6, r.digits)
        assertEquals(30, r.period)
    }

    @Test
    fun invalidOrEmptySecretsAreRejected() {
        listOf("", "   ", "NOT!VALID@BASE32", "otpauth://totp/Test?issuer=X").forEach { bad ->
            try {
                NativeTotp.generate(bad, timestampMs = 59_000L)
                fail("Expected InvalidTotpException for input: $bad")
            } catch (_: NativeTotp.InvalidTotpException) {
            }
        }
    }
}
