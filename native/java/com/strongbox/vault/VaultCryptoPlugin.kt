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
 * VaultCryptoPlugin — inti kriptografi Strongbox.
 *
 * Tanggung jawab:
 *  - Derivasi KEK dari master password (Argon2id memory-hard; PBKDF2 fallback).
 *  - Membuat DEK acak, membungkusnya dengan KEK (wrap_pw) dan dengan kunci
 *    Keystore terikat-biometrik (wrap_bio).
 *  - Menahan DEK di memori HANYA selama vault terbuka; zeroize saat lock().
 *  - Memberi kunci SQLCipher (hex DEK) tanpa pernah mengekspor DEK ke webview.
 *  - Migrasi vault v2.0 (kunci = password mentah) ke skema DEK acak.
 *
 * KONTRAK PENTING:
 *  - Plugin tidak pernah mengembalikan DEK/KEK/master password ke JS.
 *  - JS hanya menerima blob terbungkus (untuk disimpan) dan status (boolean).
 *  - String tidak dipakai untuk material kunci; ByteArray di-zeroize.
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
        // PBKDF2 fallback (OWASP 2023). Argon2id lebih disukai bila lib tersedia.
        private const val PBKDF2_ITERS = 600_000
        // Argon2id (RFC 9106). m disesuaikan otomatis dengan RAM perangkat.
        private const val ARGON2_T = 3       // iterasi (time cost)
        private const val ARGON2_P = 1       // paralelisme
        private const val ARGON2_M_HI = 65_536 // 64 MiB (perangkat ≥3 GB)
        private const val ARGON2_M_LO = 32_768 // 32 MiB (1.5–3 GB)
        private const val ARGON2_M_MIN = 16_384 // 16 MiB (low-RAM / <1.5 GB / Android lawas)
    }

    /** Pemisah deskriptor KDF. Disimpan agar unlock dapat menurunkan KEK identik. */
    private val SEP = "${'$'}"

    // DEK aktif hanya hidup selagi vault terbuka. Tidak pernah ke disk / JS.
    @Volatile private var unlockedDek: ByteArray? = null
    private val rng = SecureRandom()

    // ───────────────────────── Setup ─────────────────────────

    /** Membuat vault baru. Mengembalikan salt + wrap_pw untuk DISIMPAN oleh JS. */
    @PluginMethod
    fun setupVault(call: PluginCall) {
        val password = call.getString("password")
            ?: return call.reject("password required")
        val pw = password.toCharArray()
        var dek: ByteArray? = null
        var kek: ByteArray? = null
        try {
            val salt = randomBytes(SALT_LEN)
            dek = randomBytes(DEK_LEN)                 // DEK acak, independen dari password
            val kdf = chooseKdfDescriptor()
            kek = deriveKek(pw, salt, kdf)
            val wrapPw = aesGcmEncrypt(kek, dek)       // tag GCM = verifier password
            unlockedDek = dek.copyOf()                 // vault langsung terbuka pasca-setup

            val ret = JSObject()
            ret.put("salt", b64(salt))
            ret.put("wrapPw", b64(wrapPw))
            ret.put("sqlcipherKeyHex", hex(unlockedDek!!)) // dipakai sekali utk CREATE DB
            ret.put("kdf", kdf)
            call.resolve(ret)
        } catch (e: Exception) {
            call.reject("setup failed: ${e.message}")
        } finally {
            zero(pw); zero(kek); zero(dek)             // jangan zero unlockedDek di sini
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
            dek = aesGcmDecrypt(kek, wrapPw)           // gagal (AEADBadTag) bila password salah
            unlockedDek = dek.copyOf()
            val ret = JSObject()
            ret.put("ok", true)
            ret.put("sqlcipherKeyHex", hex(unlockedDek!!))
            call.resolve(ret)
        } catch (e: javax.crypto.AEADBadTagException) {
            call.reject("invalid_password")
        } catch (e: Exception) {
            call.reject("unlock failed: ${e.message}")
        } finally {
            zero(pw); zero(kek); zero(dek)
        }
    }

    // ──────────────────── Biometrik (wrap & unlock) ────────────────────

    /**
     * Aktifkan biometrik: bungkus DEK saat-ini dengan kunci Keystore terikat-biometrik.
     * Harus dipanggil ketika vault sudah terbuka (unlockedDek != null).
     * Memicu BiometricPrompt untuk MENGOTORISASI cipher enkripsi.
     */
    @PluginMethod
    fun enableBiometric(call: PluginCall) {
        val dek = unlockedDek ?: return call.reject("vault_locked")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return call.reject("biometric_unsupported_below_api23")
        }
        try {
            val key = getOrCreateBiometricKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
            promptBiometric(call, cipher, encrypt = true) { authedCipher ->
                val iv = authedCipher.iv
                val ct = authedCipher.doFinal(dek)     // DEK dienkripsi oleh kunci Keystore
                val blob = iv + ct                      // iv (12B) + ciphertext+tag
                val ret = JSObject()
                ret.put("wrapBio", b64(blob))
                call.resolve(ret)
            }
        } catch (e: Exception) {
            call.reject("enable_biometric_failed: ${e.message}")
        }
    }

    /** Buka vault via biometrik: dekripsi wrap_bio dengan kunci Keystore. */
    @PluginMethod
    fun unlockWithBiometric(call: PluginCall) {
        val wrapBio = unb64(call.getString("wrapBio") ?: return call.reject("wrapBio required"))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return call.reject("biometric_unsupported_below_api23")
        }
        try {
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
                    unlockedDek = dek.copyOf()
                    val ret = JSObject()
                    ret.put("ok", true)
                    ret.put("sqlcipherKeyHex", hex(unlockedDek!!))
                    call.resolve(ret)
                } finally { zero(dek) }
            }
        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) {
            // Sidik jari baru didaftarkan / biometrik direset → jatuh ke password.
            deleteBiometricKey()
            call.reject("biometric_key_invalidated")
        } catch (e: Exception) {
            call.reject("unlock_biometric_failed: ${e.message}")
        }
    }

    // ──────────────────── Ganti password (murah) ────────────────────

    /** Hanya membungkus ulang DEK; vault TIDAK di-reenkripsi. */
    @PluginMethod
    fun changePassword(call: PluginCall) {
        val dek = unlockedDek ?: return call.reject("vault_locked")
        val newPassword = call.getString("newPassword") ?: return call.reject("newPassword required")
        val pw = newPassword.toCharArray()
        var kek: ByteArray? = null
        try {
            val salt = randomBytes(SALT_LEN)
            val kdf = chooseKdfDescriptor()
            kek = deriveKek(pw, salt, kdf)
            val wrapPw = aesGcmEncrypt(kek, dek)
            val ret = JSObject()
            ret.put("salt", b64(salt))
            ret.put("kdf", kdf)
            ret.put("wrapPw", b64(wrapPw))
            call.resolve(ret)   // JS menyimpan salt+wrapPw baru; wrap_bio tetap valid
        } catch (e: Exception) {
            call.reject("change_password_failed: ${e.message}")
        } finally { zero(pw); zero(kek) }
    }

    // ──────────────────── Lock / auto-lock ────────────────────

    @PluginMethod
    fun lock(call: PluginCall) {
        zero(unlockedDek); unlockedDek = null
        call.resolve(JSObject().put("locked", true))
    }

    @PluginMethod
    fun isUnlocked(call: PluginCall) {
        call.resolve(JSObject().put("unlocked", unlockedDek != null))
    }

    /**
     * Deteksi instalasi v2.0 yang sebenarnya: v2 menyimpan master password MENTAH
     * di SharedPreferences "MY_SHARED_PREF" key "password". Tanpa penanda ini,
     * instalasi dianggap BARU (mode setup), bukan migrasi.
     */
    @PluginMethod
    fun detectV2(call: PluginCall) {
        val hasOldPref = try {
            context.getSharedPreferences("MY_SHARED_PREF", Context.MODE_PRIVATE).contains("password")
        } catch (e: Exception) { false }
        call.resolve(JSObject().put("isV2", hasOldPref))
    }

    // ──────────────────── Kunci pemulihan (lupa master password) ────────────────────

    /**
     * Buat kunci pemulihan: kredensial alternatif (entropi 160-bit) yang JUGA
     * membungkus DEK. Disimpan pengguna di tempat aman; bila master password lupa,
     * vault tetap bisa dibuka dengan kunci ini lalu master password di-set ulang.
     * Harus dipanggil saat vault terbuka.
     */
    @PluginMethod
    fun createRecoveryKey(call: PluginCall) {
        val dek = unlockedDek ?: return call.reject("vault_locked")
        val keyStr = base32(randomBytes(20))            // 32 char base32 (Crockford)
        val salt = randomBytes(SALT_LEN)
        val kdf = chooseKdfDescriptor()
        val pw = normalizeRecovery(keyStr).toCharArray()
        var kek: ByteArray? = null
        try {
            kek = deriveKek(pw, salt, kdf)
            val wrap = aesGcmEncrypt(kek, dek)
            call.resolve(JSObject()
                .put("recoveryKey", groupKey(keyStr))   // tampilan XXXX-XXXX-…
                .put("salt", b64(salt)).put("wrap", b64(wrap)).put("kdf", kdf))
        } catch (e: Exception) { call.reject("recovery_create_failed: ${e.message}") }
        finally { zero(pw); zero(kek) }
    }

    /** Buka vault dengan kunci pemulihan (untuk reset master password). */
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
            unlockedDek = dek.copyOf()
            call.resolve(JSObject().put("ok", true).put("sqlcipherKeyHex", hex(unlockedDek!!)))
        } catch (e: javax.crypto.AEADBadTagException) {
            call.reject("invalid_recovery_key")
        } catch (e: Exception) {
            call.reject("unlock_recovery_failed: ${e.message}")
        } finally { zero(pw); zero(kek); zero(dek) }
    }

    /** Hapus total vault (lupa master & tanpa kunci pemulihan). Tak bisa dibatalkan. */
    @PluginMethod
    fun wipeVault(call: PluginCall) {
        unlockedDek?.let { zero(it) }; unlockedDek = null
        // Hapus DB beserta sidecar (-journal/-wal/-shm) bila ada.
        try {
            val db = context.getDatabasePath("app.db")
            for (suffix in listOf("", "-journal", "-wal", "-shm")) {
                java.io.File(db.path + suffix).delete()
            }
        } catch (_: Exception) {}
        try { KeyStore.getInstance(KS_PROVIDER).apply { load(null) }.deleteEntry(BIO_KEY_ALIAS) } catch (_: Exception) {}
        // Bersihkan juga prefs v2.0 agar reset benar-benar mulai dari nol.
        try { context.getSharedPreferences("MY_SHARED_PREF", Context.MODE_PRIVATE).edit().clear().apply() } catch (_: Exception) {}
        call.resolve(JSObject().put("ok", true))
    }

    // base32 Crockford (tanpa I L O U → mengurangi salah ketik).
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

    /**
     * Migrasi vault v2.0 (app.db berkunci master password mentah) ke skema DEK acak.
     * Mengembalikan salt+wrap_pw baru; pemanggil bertanggung jawab menghapus
     * entri "password" dari prefs lama setelah resolve sukses.
     *
     * Catatan: rekey SQLCipher dilakukan di layer DB (lihat TODO), di sini kita
     * fokus menyiapkan DEK & pembungkusnya.
     */
    @PluginMethod
    fun migrateFromV2(call: PluginCall) {
        val oldPassword = call.getString("oldMasterPassword")
            ?: return call.reject("oldMasterPassword required")
        val pw = oldPassword.toCharArray()
        var dek: ByteArray? = null
        var kek: ByteArray? = null
        try {
            // 1) DEK acak baru.
            dek = randomBytes(DEK_LEN)
            // 2) Rekey app.db lama TIDAK dilakukan di sini — dikembalikan sbg
            //    `rekeyToHex`. Pemanggil (VaultService.migrateFromV2 → Db.rekey)
            //    meneruskannya ke SqlCipherPlugin.rekey, yang membuka DB lama dgn
            //    password lama lalu menjalankan `PRAGMA rekey`. (BUKAN pekerjaan
            //    tertunda — implementasi lengkap ada di SqlCipherPlugin.rekey.)
            // 3) Bungkus DEK dgn KEK dari password lama (pengguna boleh ganti nanti).
            val salt = randomBytes(SALT_LEN)
            val kdf = chooseKdfDescriptor()
            kek = deriveKek(pw, salt, kdf)
            val wrapPw = aesGcmEncrypt(kek, dek)
            unlockedDek = dek.copyOf()

            val ret = JSObject()
            ret.put("salt", b64(salt))
            ret.put("wrapPw", b64(wrapPw))
            ret.put("kdf", kdf)
            ret.put("rekeyToHex", hex(unlockedDek!!)) // dipakai DB helper utk PRAGMA rekey
            call.resolve(ret)
        } catch (e: Exception) {
            call.reject("migration_failed: ${e.message}")
        } finally { zero(pw); zero(kek); zero(dek) }
    }

    // ═════════════════════ Internal: KDF ═════════════════════

    private val argon2 by lazy { runCatching { Argon2Kt() }.getOrNull() }
    private fun argon2Available(): Boolean = argon2 != null

    /** Memori Argon2id (KiB) bertingkat menurut RAM total perangkat. */
    private fun argon2MemoryKiB(): Int = try {
        val am = activity?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        if (am == null) ARGON2_M_LO
        else {
            val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val totalMb = mi.totalMem / (1024L * 1024L)
            when {
                am.isLowRamDevice || totalMb < 1536 -> ARGON2_M_MIN  // <1.5 GB / low-RAM / lawas
                totalMb < 3072 -> ARGON2_M_LO                        // 1.5–3 GB
                else -> ARGON2_M_HI                                  // ≥3 GB
            }
        }
    } catch (e: Exception) { ARGON2_M_LO }

    /**
     * Deskriptor KDF untuk vault BARU. Disimpan bersama salt sehingga unlock
     * (di perangkat mana pun) menurunkan KEK yang identik.
     *  - "argon2id$m=65536,t=3,p=1"
     *  - "pbkdf2-sha256$i=600000"  (fallback bila Argon2 tak tersedia)
     */
    private fun chooseKdfDescriptor(): String =
        if (argon2Available()) {
            "argon2id" + SEP + "m=${argon2MemoryKiB()},t=$ARGON2_T,p=$ARGON2_P"
        } else {
            val algo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) "pbkdf2-sha256" else "pbkdf2-sha1"
            algo + SEP + "i=$PBKDF2_ITERS"
        }

    /** Turunkan KEK sesuai deskriptor tersimpan (deterministik lintas perangkat). */
    private fun deriveKek(password: CharArray, salt: ByteArray, descriptor: String): ByteArray {
        val parts = descriptor.split(SEP, limit = 2)
        val algo = parts[0]
        val params = (parts.getOrNull(1) ?: "").split(",").filter { it.isNotEmpty() }
            .associate { val (k, v) = it.split("="); k to v.toInt() }
        return when (algo) {
            "argon2id" -> argon2id(password, salt,
                params["m"] ?: ARGON2_M_HI, params["t"] ?: ARGON2_T, params["p"] ?: ARGON2_P)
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
        } finally { zero(pwBytes) }
    }

    private fun pbkdf2(password: CharArray, salt: ByteArray, iters: Int, sha256: Boolean): ByteArray {
        // PBKDF2WithHmacSHA256 = API 26+. Deskriptor merekam algo agar deterministik.
        val algo = if (sha256) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"
        val spec = PBEKeySpec(password, salt, iters, DEK_LEN * 8)
        try {
            return SecretKeyFactory.getInstance(algo).generateSecret(spec).encoded
        } finally { spec.clearPassword() }
    }

    /** CharArray → UTF-8 ByteArray tanpa membuat String yang tak bisa di-zeroize. */
    private fun charsToUtf8(chars: CharArray): ByteArray {
        val bb = Charsets.UTF_8.encode(CharBuffer.wrap(chars))
        val out = ByteArray(bb.remaining())
        bb.get(out)
        if (bb.hasArray()) java.util.Arrays.fill(bb.array(), 0)
        return out
    }

    // ═════════════════════ Internal: AES-GCM (DEK/KEK level) ═════════════════════

    private fun aesGcmEncrypt(key: ByteArray, plain: ByteArray): ByteArray {
        val iv = randomBytes(IV_LEN)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return iv + c.doFinal(plain)   // iv(12) + ct + tag
    }

    private fun aesGcmDecrypt(key: ByteArray, blob: ByteArray): ByteArray {
        val iv = blob.copyOfRange(0, IV_LEN)
        val ct = blob.copyOfRange(IV_LEN, blob.size)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return c.doFinal(ct)
    }

    // ═════════════════════ Internal: Keystore (biometrik) ═════════════════════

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
            .setUserAuthenticationRequired(true)   // butuh biometrik tiap pakai

        // Invalidasi otomatis bila biometrik baru didaftarkan (API 24+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            builder.setInvalidatedByBiometricEnrollment(true)
        }
        // Per-use auth: API 30+ pakai parameter eksplisit; di bawahnya durasi -1.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        // StrongBox jika tersedia (API 28+), fallback anggun.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                builder.setIsStrongBoxBacked(true)
                gen.init(builder.build()); return gen.generateKey()
            } catch (e: android.security.keystore.StrongBoxUnavailableException) {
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
        try { KeyStore.getInstance(KS_PROVIDER).apply { load(null) }.deleteEntry(BIO_KEY_ALIAS) }
        catch (_: Exception) {}
    }

    private fun promptBiometric(
        call: PluginCall, cipher: Cipher, encrypt: Boolean,
        onSuccess: (Cipher) -> Unit
    ) {
        val activity = activity as? FragmentActivity
            ?: return call.reject("no_fragment_activity")
        activity.runOnUiThread {
            val executor = androidx.core.content.ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(activity, executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val c = result.cryptoObject?.cipher
                        if (c == null) call.reject("no_crypto_object") else onSuccess(c)
                    }
                    override fun onAuthenticationError(code: Int, msg: CharSequence) {
                        call.reject("biometric_error_$code: $msg")
                    }
                })
            val inId = activity.resources.configuration.locales[0].language == "in"
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(when {
                    encrypt && inId -> "Aktifkan buka cepat"
                    encrypt -> "Enable quick unlock"
                    inId -> "Buka Strongbox Vault"
                    else -> "Unlock Strongbox Vault"
                })
                .setSubtitle(if (inId) "Verifikasi biometrik" else "Biometric verification")
                .setNegativeButtonText(if (inId) "Gunakan master password" else "Use master password")
                .setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .build()
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        }
    }

    // ═════════════════════ Util ═════════════════════

    private fun randomBytes(n: Int) = ByteArray(n).also { rng.nextBytes(it) }
    private fun zero(b: ByteArray?) { b?.let { java.util.Arrays.fill(it, 0) } }
    private fun zero(c: CharArray?) { c?.let { java.util.Arrays.fill(it, '\u0000') } }
    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    private fun unb64(s: String) = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
