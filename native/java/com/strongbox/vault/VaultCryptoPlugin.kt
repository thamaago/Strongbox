package com.strongbox.vault

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode
import java.nio.CharBuffer
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * VaultCryptoPlugin — inti kriptografi Strongbox (CP-041.1).
 *
 * KONTRAK KEAMANAN:
 *  - Plugin TIDAK PERNAH mengembalikan DEK, KEK, sqlcipherKeyHex, rekeyToHex,
 *    atau master password ke JavaScript/WebView.
 *  - Kepemilikan DEK dan koneksi SQLCipher berada di `NativeVaultSession`.
 *  - JS hanya menerima blob terbungkus (salt, wrapPw, wrapBio, kdf) dan status.
 */
@CapacitorPlugin(name = "VaultCrypto")
class VaultCryptoPlugin : Plugin() {

    companion object {
        private const val KS_PROVIDER = "AndroidKeyStore"
        private const val BIO_KEY_ALIAS = "strongbox_dek_bio_v1"
        private const val GCM_TAG_BITS = 128
        private const val IV_LEN = 12
        private const val DEK_LEN = 32          // 256-bit
        private const val SALT_LEN = 16
        private const val PBKDF2_ITERS = 600_000
        private const val ARGON2_T = 3
        private const val ARGON2_P = 1
        private const val ARGON2_M_HI = 65_536
        private const val ARGON2_M_LO = 32_768
        private const val ARGON2_M_MIN = 16_384
    }

    private val SEP = "${'$'}"
    private val rng = SecureRandom()

    // ───────────────────────── Setup ─────────────────────────

    @PluginMethod
    fun setupVault(call: PluginCall) {
        val password = call.getString("password")
            ?: return call.reject("password required")
        val pw = password.toCharArray()
        var dek: ByteArray? = null
        var kek: ByteArray? = null
        try {
            val salt = randomBytes(SALT_LEN)
            dek = randomBytes(DEK_LEN)
            val kdf = chooseKdfDescriptor()
            kek = deriveKek(pw, salt, kdf)
            val wrapPw = aesGcmEncrypt(kek, dek)
            NativeVaultSession.openWithDek(context, dek)

            val ret = JSObject()
            ret.put("salt", b64(salt))
            ret.put("wrapPw", b64(wrapPw))
            ret.put("kdf", kdf)
            call.resolve(ret)
        } catch (_: Exception) {
            NativeVaultSession.lock()
            call.reject("setup_failed")
        } finally {
            zero(pw); zero(kek); zero(dek)
        }
    }

    // ──────────────────── Unlock via password ────────────────────

    @PluginMethod
    fun unlockWithPassword(call: PluginCall) {
        val password = call.getString("password") ?: return call.reject("password required")
        val salt = unb64(call.getString("salt") ?: return call.reject("salt required"))
        val wrapPw = unb64(call.getString("wrapPw") ?: return call.reject("wrapPw required"))
        val kdf = call.getString("kdf") ?: return call.reject("kdf required")
        val pw = password.toCharArray()
        var kek: ByteArray? = null
        var dek: ByteArray? = null
        try {
            kek = deriveKek(pw, salt, kdf)
            dek = aesGcmDecrypt(kek, wrapPw)
            NativeVaultSession.openWithDek(context, dek)
            call.resolve(JSObject().put("ok", true))
        } catch (_: javax.crypto.AEADBadTagException) {
            call.reject("invalid_password")
        } catch (_: Exception) {
            call.reject("unlock_failed")
        } finally {
            zero(pw); zero(kek); zero(dek)
        }
    }

    // ──────────────────── Biometrik (wrap & unlock) ────────────────────

    @PluginMethod
    fun enableBiometric(call: PluginCall) {
        if (!NativeVaultSession.isUnlocked()) return call.reject("vault_locked")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return call.reject("biometric_unsupported_below_api23")
        }
        try {
            val expectedGen = NativeVaultSession.currentGeneration()
            val key = getOrCreateBiometricKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
            promptBiometric(call, cipher, encrypt = true) { authedCipher ->
                try {
                    if (NativeVaultSession.currentGeneration() != expectedGen) {
                        return@promptBiometric call.reject("vault_locked")
                    }
                    val blob = NativeVaultSession.withUnlockedDek { dek ->
                        val iv = authedCipher.iv
                        val ct = authedCipher.doFinal(dek)
                        iv + ct
                    }
                    call.resolve(JSObject().put("wrapBio", b64(blob)))
                } catch (_: NativeVaultSession.VaultLockedException) {
                    call.reject("vault_locked")
                } catch (_: Exception) {
                    call.reject("enable_biometric_failed")
                }
            }
        } catch (_: Exception) {
            call.reject("enable_biometric_failed")
        }
    }

    @PluginMethod
    fun unlockWithBiometric(call: PluginCall) {
        val wrapBio = unb64(call.getString("wrapBio") ?: return call.reject("wrapBio required"))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return call.reject("biometric_unsupported_below_api23")
        }
        try {
            val expectedGen = NativeVaultSession.currentGeneration()
            val key = loadBiometricKey() ?: return call.reject("biometric_key_invalidated")
            val iv = wrapBio.copyOfRange(0, IV_LEN)
            val ct = wrapBio.copyOfRange(IV_LEN, wrapBio.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            promptBiometric(call, cipher, encrypt = false) { authedCipher ->
                var dek: ByteArray? = null
                try {
                    dek = authedCipher.doFinal(ct)
                    val opened = NativeVaultSession.openWithDek(context, dek, expectedGen)
                    if (!opened) {
                        call.reject("biometric_stale")
                    } else {
                        call.resolve(JSObject().put("ok", true))
                    }
                } catch (_: Exception) {
                    call.reject("unlock_biometric_failed")
                } finally {
                    zero(dek)
                }
            }
        } catch (_: android.security.keystore.KeyPermanentlyInvalidatedException) {
            deleteBiometricKey()
            call.reject("biometric_key_invalidated")
        } catch (_: Exception) {
            call.reject("unlock_biometric_failed")
        }
    }

    // ──────────────────── Ganti password (murah) ────────────────────

    @PluginMethod
    fun changePassword(call: PluginCall) {
        val newPassword = call.getString("newPassword") ?: return call.reject("newPassword required")
        val pw = newPassword.toCharArray()
        var kek: ByteArray? = null
        try {
            val salt = randomBytes(SALT_LEN)
            val kdf = chooseKdfDescriptor()
            kek = deriveKek(pw, salt, kdf)
            val wrapPw = NativeVaultSession.withUnlockedDek { dek ->
                aesGcmEncrypt(kek!!, dek)
            }
            val ret = JSObject()
            ret.put("salt", b64(salt))
            ret.put("kdf", kdf)
            ret.put("wrapPw", b64(wrapPw))
            call.resolve(ret)
        } catch (_: NativeVaultSession.VaultLockedException) {
            call.reject("vault_locked")
        } catch (_: Exception) {
            call.reject("change_password_failed")
        } finally {
            zero(pw); zero(kek)
        }
    }

    // ──────────────────── Lock / auto-lock ────────────────────

    @PluginMethod
    fun lock(call: PluginCall) {
        NativeVaultSession.lock()
        call.resolve(JSObject().put("locked", true))
    }

    @PluginMethod
    fun isUnlocked(call: PluginCall) {
        call.resolve(JSObject().put("unlocked", NativeVaultSession.isUnlocked()))
    }

    @PluginMethod
    fun detectV2(call: PluginCall) {
        val hasOldPref = try {
            context.getSharedPreferences("MY_SHARED_PREF", Context.MODE_PRIVATE).contains("password")
        } catch (_: Exception) {
            false
        }
        call.resolve(JSObject().put("isV2", hasOldPref))
    }

    // ──────────────────── Kunci pemulihan ────────────────────

    @PluginMethod
    fun createRecoveryKey(call: PluginCall) {
        if (!NativeVaultSession.isUnlocked()) return call.reject("vault_locked")
        val keyStr = base32(randomBytes(20))
        val salt = randomBytes(SALT_LEN)
        val kdf = chooseKdfDescriptor()
        val pw = normalizeRecovery(keyStr).toCharArray()
        var kek: ByteArray? = null
        try {
            kek = deriveKek(pw, salt, kdf)
            val wrap = NativeVaultSession.withUnlockedDek { dek ->
                aesGcmEncrypt(kek!!, dek)
            }
            call.resolve(
                JSObject()
                    .put("recoveryKey", groupKey(keyStr))
                    .put("salt", b64(salt))
                    .put("wrap", b64(wrap))
                    .put("kdf", kdf)
            )
        } catch (_: NativeVaultSession.VaultLockedException) {
            call.reject("vault_locked")
        } catch (_: Exception) {
            call.reject("recovery_create_failed")
        } finally {
            zero(pw); zero(kek)
        }
    }

    @PluginMethod
    fun unlockWithRecovery(call: PluginCall) {
        val key = call.getString("recoveryKey") ?: return call.reject("recoveryKey required")
        val salt = unb64(call.getString("salt") ?: return call.reject("salt required"))
        val wrap = unb64(call.getString("wrap") ?: return call.reject("wrap required"))
        val kdf = call.getString("kdf") ?: return call.reject("kdf required")
        val pw = normalizeRecovery(key).toCharArray()
        var kek: ByteArray? = null
        var dek: ByteArray? = null
        try {
            kek = deriveKek(pw, salt, kdf)
            dek = aesGcmDecrypt(kek, wrap)
            NativeVaultSession.openWithDek(context, dek)
            call.resolve(JSObject().put("ok", true))
        } catch (_: javax.crypto.AEADBadTagException) {
            call.reject("invalid_recovery_key")
        } catch (_: Exception) {
            call.reject("unlock_recovery_failed")
        } finally {
            zero(pw); zero(kek); zero(dek)
        }
    }

    @PluginMethod
    fun wipeVault(call: PluginCall) {
        NativeVaultSession.wipe(context)
        call.resolve(JSObject().put("ok", true))
    }

    private val B32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private fun base32(bytes: ByteArray): String {
        val sb = StringBuilder(); var buffer = 0; var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff); bits += 8
            while (bits >= 5) { bits -= 5; sb.append(B32[(buffer ushr bits) and 0x1f]) }
        }
        if (bits > 0) sb.append(B32[(buffer shl (5 - bits)) and 0x1f])
        return sb.toString()
    }
    private fun groupKey(s: String): String = s.chunked(4).joinToString("-")
    private fun normalizeRecovery(s: String): String =
        s.uppercase().replace('O', '0').replace('I', '1').replace('L', '1').filter { it in B32 }

    // ──────────────────── Migrasi dari v2.0 ────────────────────

    @PluginMethod
    fun migrateFromV2(call: PluginCall) {
        val oldPassword = call.getString("oldMasterPassword")
            ?: return call.reject("oldMasterPassword required")
        val pw = oldPassword.toCharArray()
        var dek: ByteArray? = null
        var kek: ByteArray? = null
        try {
            dek = randomBytes(DEK_LEN)
            val salt = randomBytes(SALT_LEN)
            val kdf = chooseKdfDescriptor()
            kek = deriveKek(pw, salt, kdf)
            val wrapPw = aesGcmEncrypt(kek, dek)
            val saltB64 = b64(salt)
            val wrapB64 = b64(wrapPw)
            NativeVaultSession.migrateFromV2Safe(context, oldPassword, dek, saltB64, wrapB64, kdf)

            val ret = JSObject()
            ret.put("salt", saltB64)
            ret.put("wrapPw", wrapB64)
            ret.put("kdf", kdf)
            call.resolve(ret)
        } catch (_: Exception) {
            NativeVaultSession.lock()
            call.reject("migration_failed")
        } finally {
            zero(pw); zero(kek); zero(dek)
        }
    }

    // ═════════════════════ Internal: KDF ═════════════════════

    private val argon2 by lazy { runCatching { Argon2Kt() }.getOrNull() }
    private fun argon2Available(): Boolean = argon2 != null

    private fun argon2MemoryKiB(): Int = try {
        val am = activity?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        if (am == null) ARGON2_M_LO
        else {
            val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val totalMb = mi.totalMem / (1024L * 1024L)
            when {
                am.isLowRamDevice || totalMb < 1536 -> ARGON2_M_MIN
                totalMb < 3072 -> ARGON2_M_LO
                else -> ARGON2_M_HI
            }
        }
    } catch (_: Exception) {
        ARGON2_M_LO
    }

    private fun chooseKdfDescriptor(): String =
        if (argon2Available()) {
            "argon2id" + SEP + "m=${argon2MemoryKiB()},t=$ARGON2_T,p=$ARGON2_P"
        } else {
            val algo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) "pbkdf2-sha256" else "pbkdf2-sha1"
            algo + SEP + "i=$PBKDF2_ITERS"
        }

    private fun deriveKek(password: CharArray, salt: ByteArray, descriptor: String): ByteArray {
        val parts = descriptor.split(SEP, limit = 2)
        val algo = parts[0]
        val params = (parts.getOrNull(1) ?: "").split(",").filter { it.isNotEmpty() }
            .associate { val (k, v) = it.split("="); k to v.toInt() }
        return when (algo) {
            "argon2id" -> argon2id(
                password, salt,
                params["m"] ?: ARGON2_M_HI, params["t"] ?: ARGON2_T, params["p"] ?: ARGON2_P
            )
            "pbkdf2-sha256" -> pbkdf2(password, salt, params["i"] ?: PBKDF2_ITERS, sha256 = true)
            "pbkdf2-sha1" -> pbkdf2(password, salt, params["i"] ?: PBKDF2_ITERS, sha256 = false)
            else -> throw IllegalArgumentException("unknown_kdf:$algo")
        }
    }

    private fun argon2id(password: CharArray, salt: ByteArray, m: Int, t: Int, p: Int): ByteArray {
        val a = argon2 ?: throw IllegalStateException("argon2_unavailable")
        val pwBytes = charsToUtf8(password)
        try {
            val res = a.hash(
                mode = Argon2Mode.ARGON2_ID,
                password = pwBytes,
                salt = salt,
                tCostInIterations = t,
                mCostInKibibyte = m,
                parallelism = p,
                hashLengthInBytes = DEK_LEN,
            )
            return res.rawHashAsByteArray()
        } finally {
            zero(pwBytes)
        }
    }

    private fun pbkdf2(password: CharArray, salt: ByteArray, iters: Int, sha256: Boolean): ByteArray {
        val algo = if (sha256) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"
        val spec = PBEKeySpec(password, salt, iters, DEK_LEN * 8)
        try {
            return SecretKeyFactory.getInstance(algo).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun charsToUtf8(chars: CharArray): ByteArray {
        val bb = Charsets.UTF_8.encode(CharBuffer.wrap(chars))
        val out = ByteArray(bb.remaining())
        bb.get(out)
        if (bb.hasArray()) java.util.Arrays.fill(bb.array(), 0)
        return out
    }

    // ═════════════════════ Internal: AES-GCM ═════════════════════

    private fun aesGcmEncrypt(key: ByteArray, plain: ByteArray): ByteArray {
        val iv = randomBytes(IV_LEN)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return iv + c.doFinal(plain)
    }

    private fun aesGcmDecrypt(key: ByteArray, blob: ByteArray): ByteArray {
        val iv = blob.copyOfRange(0, IV_LEN)
        val ct = blob.copyOfRange(IV_LEN, blob.size)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return c.doFinal(ct)
    }

    // ═════════════════════ Internal: Keystore ═════════════════════

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.M)
    private fun getOrCreateBiometricKey(): SecretKey {
        loadBiometricKey()?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KS_PROVIDER)
        val builder = KeyGenParameterSpec.Builder(
            BIO_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            builder.setInvalidatedByBiometricEnrollment(true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                builder.setIsStrongBoxBacked(true)
                gen.init(builder.build()); return gen.generateKey()
            } catch (_: android.security.keystore.StrongBoxUnavailableException) {
                builder.setIsStrongBoxBacked(false)
            }
        }
        gen.init(builder.build()); return gen.generateKey()
    }

    private fun loadBiometricKey(): SecretKey? {
        val ks = KeyStore.getInstance(KS_PROVIDER).apply { load(null) }
        return ks.getKey(BIO_KEY_ALIAS, null) as? SecretKey
    }

    private fun deleteBiometricKey() {
        try {
            KeyStore.getInstance(KS_PROVIDER).apply { load(null) }.deleteEntry(BIO_KEY_ALIAS)
        } catch (_: Exception) {
        }
    }

    private fun promptBiometric(
        call: PluginCall, cipher: Cipher, encrypt: Boolean,
        onSuccess: (Cipher) -> Unit
    ) {
        val activity = activity as? FragmentActivity
            ?: return call.reject("no_fragment_activity")
        activity.runOnUiThread {
            val executor = androidx.core.content.ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity, executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val c = result.cryptoObject?.cipher
                        if (c == null) call.reject("no_crypto_object") else onSuccess(c)
                    }

                    override fun onAuthenticationError(code: Int, msg: CharSequence) {
                        call.reject("biometric_error_$code")
                    }
                }
            )
            val inId = activity.resources.configuration.locales[0].language == "in"
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(
                    when {
                        encrypt && inId -> "Aktifkan buka cepat"
                        encrypt -> "Enable quick unlock"
                        inId -> "Buka Strongbox Vault"
                        else -> "Unlock Strongbox Vault"
                    }
                )
                .setSubtitle(if (inId) "Verifikasi biometrik" else "Biometric verification")
                .setNegativeButtonText(if (inId) "Gunakan master password" else "Use master password")
                .setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .build()
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        }
    }

    // ═════════════════════ Util ═════════════════════

    private fun randomBytes(n: Int) = ByteArray(n).also { rng.nextBytes(it) }
    private fun zero(b: ByteArray?) {
        b?.let { java.util.Arrays.fill(it, 0) }
    }
    private fun zero(c: CharArray?) {
        c?.let { java.util.Arrays.fill(it, '\u0000') }
    }
    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    private fun unb64(s: String) = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)
}
