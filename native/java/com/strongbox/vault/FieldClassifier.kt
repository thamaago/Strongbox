package com.strongbox.vault

/**
 * FieldClassifier — logika MURNI penentu peran sebuah field autofill
 * (username / password / bukan), dipisahkan dari kerangka Android
 * (AssistStructure/ViewNode) agar BISA DIUJI tanpa perangkat.
 *
 * Motivasi (T-053): deteksi field adalah akar kegagalan autofill di aplikasi
 * nyata (Instagram dll) yang tak memasang autofillHints resmi. Logika ini kritis
 * tapi sebelumnya tak punya satu pun uji. Dengan mengekstraknya, StrongboxAutofillService
 * hanya bertugas MEMBACA sinyal dari node, lalu mendelegasikan KEPUTUSAN ke sini —
 * dan keputusan itu diverifikasi vektor uji (lihat FieldClassifierTest bila ada
 * harness JVM, atau minimal terdokumentasi di sini).
 *
 * Prioritas sinyal (paling kuat → cadangan):
 *   1. autofillHints resmi (USERNAME/EMAIL/PASSWORD)
 *   2. inputType (varian PASSWORD/EMAIL) & htmlInfo (type=password, autocomplete)
 *      — hampir selalu diset aplikasi/web nyata meski hint tak ada
 *   3. teks bebas (hint/idEntry/contentDescription)
 */
object FieldClassifier {

    enum class Role { USERNAME, PASSWORD, NONE }

    /** Sinyal satu field, sudah diekstrak dari ViewNode oleh pemanggil. */
    data class Signals(
        val isTextField: Boolean,       // autofillType == AUTOFILL_TYPE_TEXT
        val hasUsernameHint: Boolean,   // AUTOFILL_HINT_USERNAME/EMAIL_ADDRESS
        val hasPasswordHint: Boolean,   // AUTOFILL_HINT_PASSWORD
        val isPasswordInputType: Boolean,
        val isEmailInputType: Boolean,
        val htmlIsPassword: Boolean,
        val htmlIsUserish: Boolean,
        val text: String,               // hint + idEntry + contentDescription, lowercase
    )

    private val USER_WORDS = listOf(
        "email", "e-mail", "user", "login", "phone", "telepon", "username",
        "nama pengguna", "account", "akun", "mobile", "nomor",
    )
    private val PASS_WORDS = listOf("pass", "sandi", "kata sandi")

    fun classify(s: Signals): Role {
        // 1) Hint resmi (paling kuat)
        if (s.hasPasswordHint) return Role.PASSWORD
        if (s.hasUsernameHint) return Role.USERNAME
        // 2) inputType / htmlInfo (andal; sering satu-satunya sinyal di app nyata)
        if (s.isPasswordInputType || s.htmlIsPassword) return Role.PASSWORD
        if ((s.isEmailInputType || s.htmlIsUserish) && s.isTextField) return Role.USERNAME
        // 3) teks bebas (cadangan)
        if (s.isTextField && !s.isPasswordInputType && PASS_WORDS.any { s.text.contains(it) }) {
            // Password pada input non-secure jarang & ambigu → jangan tebak sbg password.
            return Role.NONE
        }
        if (s.isTextField && USER_WORDS.any { s.text.contains(it) }) return Role.USERNAME
        return Role.NONE
    }
}
