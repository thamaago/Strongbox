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
 * MigrationJournal — jurnal migrasi v2.0 dengan proteksi integritas HMAC (CP-041.3).
 *
 * Memisahkan secara tegas:
 *  - **Atomisitas/durabilitas tulis**: file `.tmp` → `fd.sync()` → `renameTo()`.
 *  - **Integritas kriptografis**: HMAC-SHA256 via Android Keystore key
 *    `strongbox_journal_hmac_v1` (tidak membutuhkan user auth agar pemulihan
 *    startup dapat memvalidasi jurnal sebelum vault dibuka).
 *
 * Jurnal TIDAK PERNAH menyimpan DEK, KEK, atau master password mentah.
 */
object MigrationJournal {

    const val JOURNAL_VERSION = 1
    const val JOURNAL_FILE_NAME = "migration_v2_journal.json"
    const val BACKUP_FILE_NAME = "app.db.v2bak"
    private const val KS_PROVIDER = "AndroidKeyStore"
    private const val HMAC_KEY_ALIAS = "strongbox_journal_hmac_v1"

    enum class MigrationState {
        PRE_BACKUP_VERIFIED,
        REKEY_IN_PROGRESS,
        DB_REKEYED_UNCOMMITTED,
        METADATA_PERSISTED,
        CLEANUP_PENDING,
        COMPLETED;

        companion object {
            fun parse(raw: String): MigrationState? =
                values().firstOrNull { it.name == raw }
        }
    }

    data class JournalData(
        val version: Int = JOURNAL_VERSION,
        val state: MigrationState,
        val startedAt: Long,
        val backupPath: String = BACKUP_FILE_NAME,
        val backupSha256: String,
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
            val spec = KeyGenParameterSpec.Builder(HMAC_KEY_ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setUserAuthenticationRequired(false)
                .build()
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

    fun canonicalPayload(d: JournalData): ByteArray =
        listOf(
            d.version.toString(),
            d.state.name,
            d.startedAt.toString(),
            d.backupPath,
            d.backupSha256,
            d.targetSalt,
            d.targetWrapPw,
            d.targetKdf,
        ).joinToString("|").toByteArray(Charsets.UTF_8)

    /** DAG transisi maju yang diizinkan. */
    fun canTransition(from: MigrationState?, to: MigrationState): Boolean = when (from) {
        null -> to == MigrationState.PRE_BACKUP_VERIFIED
        MigrationState.PRE_BACKUP_VERIFIED -> to == MigrationState.REKEY_IN_PROGRESS
        MigrationState.REKEY_IN_PROGRESS -> to == MigrationState.DB_REKEYED_UNCOMMITTED
        MigrationState.DB_REKEYED_UNCOMMITTED -> to == MigrationState.METADATA_PERSISTED
        MigrationState.METADATA_PERSISTED -> to == MigrationState.CLEANUP_PENDING
        MigrationState.CLEANUP_PENDING -> to == MigrationState.COMPLETED
        MigrationState.COMPLETED -> false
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

    private fun serializeJournal(d: JournalData): String = buildString {
        append('{')
        append("\"version\":").append(d.version).append(',')
        append("\"state\":\"").append(jsonEscape(d.state.name)).append("\",")
        append("\"startedAt\":").append(d.startedAt).append(',')
        append("\"backupPath\":\"").append(jsonEscape(d.backupPath)).append("\",")
        append("\"backupSha256\":\"").append(jsonEscape(d.backupSha256)).append("\",")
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
        val json = serializeJournal(signed)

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
            return LoadResult.Ambiguous("journal_unreadable")
        }
        if (raw.isBlank()) return LoadResult.Ambiguous("journal_empty")

        val obj = parseFlatJson(raw) ?: return LoadResult.Ambiguous("journal_malformed")

        val version = obj["version"]?.toIntOrNull() ?: -1
        if (version != JOURNAL_VERSION) return LoadResult.Ambiguous("journal_unknown_version")

        val stateStr = obj["state"].orEmpty()
        val state = MigrationState.parse(stateStr) ?: return LoadResult.Ambiguous("journal_unknown_state")

        val backupPath = obj["backupPath"].orEmpty()
        val backupSha = obj["backupSha256"].orEmpty()
        val salt = obj["targetSalt"].orEmpty()
        val wrapPw = obj["targetWrapPw"].orEmpty()
        val kdf = obj["targetKdf"].orEmpty()
        val hmac = obj["hmac"].orEmpty()
        val startedAt = obj["startedAt"]?.toLongOrNull() ?: 0L

        if (backupPath != BACKUP_FILE_NAME || backupSha.length != 64 ||
            salt.isEmpty() || wrapPw.isEmpty() || kdf.isEmpty() || hmac.isEmpty() || startedAt <= 0L
        ) {
            return LoadResult.Ambiguous("journal_incomplete")
        }

        val data = JournalData(
            version = version,
            state = state,
            startedAt = startedAt,
            backupPath = backupPath,
            backupSha256 = backupSha,
            targetSalt = salt,
            targetWrapPw = wrapPw,
            targetKdf = kdf,
            hmac = hmac,
        )
        if (!signer.verify(canonicalPayload(data), hmac)) {
            return LoadResult.Ambiguous("journal_hmac_invalid")
        }
        return LoadResult.Valid(data)
    }
}
