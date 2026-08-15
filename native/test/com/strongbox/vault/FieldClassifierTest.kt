package com.strongbox.vault

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Uji Kotlin untuk FieldClassifier (dijalankan CI via unit test JVM).
 * Logikanya identik dengan cermin TS di tests/fieldClassifier.logic.test.ts
 * yang sudah lolos di sandbox.
 */
class FieldClassifierTest {
    private fun sig(
        isTextField: Boolean = true,
        hasUsernameHint: Boolean = false,
        hasPasswordHint: Boolean = false,
        isPasswordInputType: Boolean = false,
        isEmailInputType: Boolean = false,
        htmlIsPassword: Boolean = false,
        htmlIsUserish: Boolean = false,
        text: String = "",
    ) = FieldClassifier.Signals(
        isTextField, hasUsernameHint, hasPasswordHint, isPasswordInputType,
        isEmailInputType, htmlIsPassword, htmlIsUserish, text,
    )

    @Test fun passwordFromInputTypeOnly() =
        assertEquals(FieldClassifier.Role.PASSWORD, FieldClassifier.classify(sig(isPasswordInputType = true)))

    @Test fun usernameFromEmailInputType() =
        assertEquals(FieldClassifier.Role.USERNAME, FieldClassifier.classify(sig(isEmailInputType = true)))

    @Test fun htmlWebViewSignals() {
        assertEquals(FieldClassifier.Role.PASSWORD, FieldClassifier.classify(sig(htmlIsPassword = true)))
        assertEquals(FieldClassifier.Role.USERNAME, FieldClassifier.classify(sig(htmlIsUserish = true)))
    }

    @Test fun officialHintWins() {
        assertEquals(FieldClassifier.Role.PASSWORD,
            FieldClassifier.classify(sig(hasPasswordHint = true, isEmailInputType = true)))
        assertEquals(FieldClassifier.Role.USERNAME, FieldClassifier.classify(sig(hasUsernameHint = true)))
    }

    @Test fun textFallbackUsername() =
        assertEquals(FieldClassifier.Role.USERNAME,
            FieldClassifier.classify(sig(text = "nomor telepon, nama pengguna, atau email")))

    @Test fun noPasswordGuessOnNonSecureInput() =
        assertEquals(FieldClassifier.Role.NONE,
            FieldClassifier.classify(sig(text = "password", isPasswordInputType = false)))

    @Test fun nonTextNoStrongSignalIsNone() =
        assertEquals(FieldClassifier.Role.NONE, FieldClassifier.classify(sig(isTextField = false, text = "user")))

    @Test fun emptyIsNone() = assertEquals(FieldClassifier.Role.NONE, FieldClassifier.classify(sig()))
}
