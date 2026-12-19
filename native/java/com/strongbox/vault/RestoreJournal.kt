package com.strongbox.vault

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * RestoreJournal — jurnal pemulihan restore tahan-crash dengan HMAC-SHA256 (CP-041.3 Remediasi).
 *
 * Memisahkan durabilitas atomik (`.tmp` → `fd.sync()` → `renameTo()`) dari
 * integritas kriptografis (HMAC-SHA256 melalui AndroidKeyStore key
 * `strongbox_restore_journal_hmac_v1`).
 *
 * Jurnal TIDAK PERNAH menyimpan DEK, KEK, atau master password mentah.
 */
object RestoreJournal {

    const val JOURNAL_VERSION = 1
    const val JOURNAL_FILE_NAME = "restore_journal.json"
    const val PRE_RESTORE_FILE_NAME = "app.db.prerestore"
    const val IMPORT_FILE_NAME = "app.db.import"
    private const val KS_PROVIDER = "AndroidKeyStore"
    private const val HMAC_KEY_ALIAS = "strongbox_restore_journal_hmac_v1"

    enum class RestoreState {
        RESTORE_STAGED,
        PRE_RESTORE_BACKUP_VERIFIED,
        RESTORE_REPLACEMENT_STARTED,
        RESTORE_REPLACED,
        RESTORE_VERIFICATION_PASSED,
        RESTORE_COMPLETED;

        companion object {
            fun parse(raw: String): RestoreState? = values().firstOrNull { it.name == raw }
        }
    }

    data class JournalData(
        val version: Int = JOURNAL_VERSION,
        val state: RestoreState,
        val startedAt: Long,
        val stagedSha256: String,
        val preRestoreExists: Boolean,
        val preRestoreSha256: String,
        val preSalt: String,
        val preWrapPw: String,
        val preKdf: String,
        val preWrapBio: String,
        val preSetupDone: String,
        val preMigratedV2: String,
        val targetSalt: String,
        val targetWrapPw: String,
        val targetKdf: String,
        val hmac: String = "",
    )

    sealed class LoadResult {
        object Absent : LoadResult()
        data class Valid(val data: JournalData) : LoadResult()
        data class Ambiguous(val reason: String) : LoadResult()
    }

    interface HmacSigner {
        fun sign(canonicalPayload: ByteArray): String
        fun verify(canonicalPayload: ByteArray, expectedB64: String): Boolean
    }

    object KeystoreHmacSigner : HmacSigner {
        private fun getOrCreateKey(): SecretKey {
            val ks = KeyStore.getInstance(KS_PROVIDER).apply { load(null) }
            (ks.getKey(HMAC_KEY_ALIAS, null) as? SecretKey)?.let { return it }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                throw IllegalStateException("keystore_hmac_unsupported")
            }
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KS_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                HMAC_KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            ).setUserAuthenticationRequired(false).build()
            gen.init(spec)
            return gen.generateKey()
        }

        override fun sign(canonicalPayload: ByteArray): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(getOrCreateKey())
            return Base64.encodeToString(mac.doFinal(canonicalPayload), Base64.NO_WRAP)
        }

        override fun verify(canonicalPayload: ByteArray, expectedB64: String): Boolean {
            if (expectedB64.isEmpty()) return false
            val expected = try {
                Base64.decode(expectedB64, Base64.NO_WRAP)
            } catch (_: Exception) {
                return false
            }
            val actual = try {
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(getOrCreateKey())
                mac.doFinal(canonicalPayload)
            } catch (_: Exception) {
                return false
            }
            return MessageDigest.isEqual(actual, expected)
        }
    }

    fun canonicalPayload(d: JournalData): ByteArray = listOf(
        d.version.toString(),
        d.state.name,
        d.startedAt.toString(),
        d.stagedSha256,
        if (d.preRestoreExists) "1" else "0",
        d.preRestoreSha256,
        d.preSalt,
        d.preWrapPw,
        d.preKdf,
        d.preWrapBio,
        d.preSetupDone,
        d.preMigratedV2,
        d.targetSalt,
        d.targetWrapPw,
        d.targetKdf,
    ).joinToString("|").toByteArray(Charsets.UTF_8)

    fun canTransition(from: RestoreState?, to: RestoreState): Boolean = when (from) {
        null -> to == RestoreState.RESTORE_STAGED
        RestoreState.RESTORE_STAGED -> to == RestoreState.PRE_RESTORE_BACKUP_VERIFIED
        RestoreState.PRE_RESTORE_BACKUP_VERIFIED -> to == RestoreState.RESTORE_REPLACEMENT_STARTED
        RestoreState.RESTORE_REPLACEMENT_STARTED -> to == RestoreState.RESTORE_REPLACED
        RestoreState.RESTORE_REPLACED -> to == RestoreState.RESTORE_VERIFICATION_PASSED
        RestoreState.RESTORE_VERIFICATION_PASSED -> to == RestoreState.RESTORE_COMPLETED
        RestoreState.RESTORE_COMPLETED -> false
    }

    private fun jsonEscape(s: String): String = buildString {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun serialize(d: JournalData): String = buildString {
        append('{')
        append("\"version\":").append(d.version).append(',')
        append("\"state\":\"").append(jsonEscape(d.state.name)).append("\",")
        append("\"startedAt\":").append(d.startedAt).append(',')
        append("\"stagedSha256\":\"").append(jsonEscape(d.stagedSha256)).append("\",")
        append("\"preRestoreExists\":").append(if (d.preRestoreExists) 1 else 0).append(',')
        append("\"preRestoreSha256\":\"").append(jsonEscape(d.preRestoreSha256)).append("\",")
        append("\"preSalt\":\"").append(jsonEscape(d.preSalt)).append("\",")
        append("\"preWrapPw\":\"").append(jsonEscape(d.preWrapPw)).append("\",")
        append("\"preKdf\":\"").append(jsonEscape(d.preKdf)).append("\",")
        append("\"preWrapBio\":\"").append(jsonEscape(d.preWrapBio)).append("\",")
        append("\"preSetupDone\":\"").append(jsonEscape(d.preSetupDone)).append("\",")
        append("\"preMigratedV2\":\"").append(jsonEscape(d.preMigratedV2)).append("\",")
        append("\"targetSalt\":\"").append(jsonEscape(d.targetSalt)).append("\",")
        append("\"targetWrapPw\":\"").append(jsonEscape(d.targetWrapPw)).append("\",")
        append("\"targetKdf\":\"").append(jsonEscape(d.targetKdf)).append("\",")
        append("\"hmac\":\"").append(jsonEscape(d.hmac)).append('"')
        append('}')
    }

    private val PAIR_REGEX = Regex("\"([A-Za-z0-9_]+)\"\\s*:\\s*(\"((?:\\\\.|[^\"])*)\"|(-?\\d+))")

    private fun parseFlatJson(raw: String): Map<String, String>? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val inner = trimmed.substring(1, trimmed.length - 1).trim()
        if (inner.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        var cursor = 0
        for (m in PAIR_REGEX.findAll(inner)) {
            val between = inner.substring(cursor, m.range.first).trim()
            if (cursor == 0) {
                if (between.isNotEmpty()) return null
            } else {
                if (between != ",") return null
            }
            val key = m.groupValues[1]
            val value = if (m.groups[3] != null) {
                m.groupValues[3]
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\")
                    .replace("\\n", "\n")
                    .replace("\\r", "\r")
                    .replace("\\t", "\t")
            } else {
                m.groupValues[4]
            }
            result[key] = value
            cursor = m.range.last + 1
        }
        if (inner.substring(cursor).trim().isNotEmpty()) return null
        return result
    }

    fun writeAtomic(file: File, data: JournalData, signer: HmacSigner) {
        val signed = data.copy(hmac = signer.sign(canonicalPayload(data)))
        val json = serialize(signed)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(json.toByteArray(Charsets.UTF_8))
            fos.flush()
            fos.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            FileOutputStream(file, true).use { it.fd.sync() }
            tmp.delete()
        }
    }

    fun loadVerified(file: File, signer: HmacSigner): LoadResult {
        if (!file.exists()) return LoadResult.Absent
        val raw = try {
            file.readText(Charsets.UTF_8)
        } catch (_: Exception) {
            return LoadResult.Ambiguous("restore_journal_unreadable")
        }
        if (raw.isBlank()) return LoadResult.Ambiguous("restore_journal_empty")

        val obj = parseFlatJson(raw) ?: return LoadResult.Ambiguous("restore_journal_malformed")
        val version = obj["version"]?.toIntOrNull() ?: -1
        if (version != JOURNAL_VERSION) return LoadResult.Ambiguous("restore_journal_unknown_version")

        val state = RestoreState.parse(obj["state"].orEmpty())
            ?: return LoadResult.Ambiguous("restore_journal_unknown_state")

        val startedAt = obj["startedAt"]?.toLongOrNull() ?: 0L
        val stagedSha = obj["stagedSha256"].orEmpty()
        val preExistsInt = obj["preRestoreExists"]?.toIntOrNull()
        val preSha = obj["preRestoreSha256"].orEmpty()
        val hmac = obj["hmac"].orEmpty()
        if (startedAt <= 0L || stagedSha.length != 64 || preExistsInt == null || hmac.isEmpty()) {
            return LoadResult.Ambiguous("restore_journal_incomplete")
        }
        val preExists = preExistsInt == 1
        if (preExists && preSha.length != 64) {
            return LoadResult.Ambiguous("restore_journal_incomplete")
        }

        val data = JournalData(
            version = version,
            state = state,
            startedAt = startedAt,
            stagedSha256 = stagedSha,
            preRestoreExists = preExists,
            preRestoreSha256 = preSha,
            preSalt = obj["preSalt"].orEmpty(),
            preWrapPw = obj["preWrapPw"].orEmpty(),
            preKdf = obj["preKdf"].orEmpty(),
            preWrapBio = obj["preWrapBio"].orEmpty(),
            preSetupDone = obj["preSetupDone"].orEmpty(),
            preMigratedV2 = obj["preMigratedV2"].orEmpty(),
            targetSalt = obj["targetSalt"].orEmpty(),
            targetWrapPw = obj["targetWrapPw"].orEmpty(),
            targetKdf = obj["targetKdf"].orEmpty(),
            hmac = hmac,
        )
        if (!signer.verify(canonicalPayload(data), hmac)) {
            return LoadResult.Ambiguous("restore_journal_hmac_invalid")
        }
        return LoadResult.Valid(data)
    }
}
