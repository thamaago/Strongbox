package com.strongbox.vault

import android.content.Context
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * BiometricVaultOpener — membuka kunci DEK lewat biometrik dan membuka DB SQLCipher.
 *
 * Dipakai oleh UnlockAndFillActivity (autofill isi) & SaveCredentialActivity
 * (autofill simpan) agar logika unlock tidak terduplikasi. Master password tidak
 * pernah dibaca; DEK di-zeroize segera setelah DB terbuka.
 *
 * Pemanggil bertanggung jawab MENUTUP db pada onReady setelah selesai.
 */
object BiometricVaultOpener {
    private const val PREFS = "CapacitorStorage"
    private const val KEY_WRAP_BIO = "vault.wrapBio"
    private const val KS_PROVIDER = "AndroidKeyStore"
    private const val BIO_KEY_ALIAS = "strongbox_dek_bio_v1"
    private const val IV_LEN = 12
    private const val GCM_TAG_BITS = 128
    private const val DB_NAME = "app.db"

    fun open(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onReady: (SQLiteDatabase) -> Unit,
        onCancel: () -> Unit,
    ) {
        val wrapBio = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WRAP_BIO, null) ?: return onCancel()
        val full = try { Base64.decode(wrapBio, Base64.NO_WRAP) } catch (e: Exception) { return onCancel() }
        val key = loadKey() ?: return onCancel()
        val cipher = try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, full.copyOfRange(0, IV_LEN)))
            }
        } catch (e: Exception) { return onCancel() }

        if (BiometricManager.from(activity)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
            return onCancel()
        }

        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val c = result.cryptoObject?.cipher ?: return onCancel()
                    Thread {
                        var dek: ByteArray? = null
                        try {
                            dek = c.doFinal(full.copyOfRange(IV_LEN, full.size))
                            System.loadLibrary("sqlcipher")
                            val db = SQLiteDatabase.openOrCreateDatabase(
                                activity.getDatabasePath(DB_NAME),
                                "x'${dek.joinToString("") { "%02x".format(it) }}'",
                                null, null, null,
                            )
                            onReady(db)   // berjalan di thread latar; caller marshal UI sendiri
                        } catch (e: Exception) {
                            activity.runOnUiThread { onCancel() }
                        } finally {
                            dek?.let { java.util.Arrays.fill(it, 0) }
                        }
                    }.start()
                }
                override fun onAuthenticationError(code: Int, msg: CharSequence) { onCancel() }
            })

        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title).setSubtitle(subtitle)
                .setNegativeButtonText("Batal")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .build(),
            BiometricPrompt.CryptoObject(cipher),
        )
    }

    private fun loadKey(): SecretKey? {
        val ks = KeyStore.getInstance(KS_PROVIDER).apply { load(null) }
        return ks.getKey(BIO_KEY_ALIAS, null) as? SecretKey
    }
}
