package com.strongbox.vault

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * BackupVerifier — utilitas verifikasi WAL, snapshot, checksum, dan pembersihan
 * file sementara yang aman (CP-041.3).
 */
object BackupVerifier {

    const val BACKUP_FORMAT_VERSION = 1
    const val MIN_SQLITE_BYTES = 4096L
    val REQUIRED_TABLES = setOf("groups", "entries", "fields", "passkeys")

    data class CheckpointResult(val busy: Int, val log: Int, val checkpointed: Int) {
        val isComplete: Boolean get() = busy == 0 && (log == 0 || checkpointed == log)
    }

    data class SnapshotVerification(
        val integrityOk: Boolean,
        val userVersion: Int,
        val tables: Set<String>,
    ) {
        val isValid: Boolean
            get() = integrityOk && userVersion >= 5 && tables.containsAll(REQUIRED_TABLES)
    }

    fun isWalSidecarClean(dbFile: File): Boolean {
        val wal = File("${dbFile.path}-wal")
        return !wal.exists() || wal.length() == 0L
    }

    fun isValidBackupMetaVersion(version: Int): Boolean = version == BACKUP_FORMAT_VERSION

    fun isValidSha256Hex(sha: String?): Boolean =
        sha != null && sha.length == 64 && sha.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            var n: Int
            while (input.read(buf).also { n = it } >= 0) {
                if (n > 0) md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun copyFileAtomicWithSync(src: File, dest: File) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        try {
            src.inputStream().use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(8192)
                    var n: Int
                    while (input.read(buf).also { n = it } >= 0) {
                        if (n > 0) output.write(buf, 0, n)
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                FileOutputStream(dest, true).use { it.fd.sync() }
                tmp.delete()
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    fun removeSidecars(dbFile: File) {
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            try {
                File("${dbFile.path}$suffix").delete()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Bersihkan file sementara sisa proses terputus.
     * TIDAK PERNAH menyentuh `app.db.v2bak`, `migration_v2_journal.json`, atau
     * `restore_journal.json`. Bila restore belum tuntas / ambigu, `app.db.prerestore`
     * dan `app.db.import` juga WAJIB dipertahankan.
     */
    fun sweepStaleTempFiles(
        databasesDir: File?,
        filesDir: File?,
        preserveRestoreArtifacts: Boolean? = null,
    ) {
        val restoreJournalExists = filesDir?.let { File(it, RestoreJournal.JOURNAL_FILE_NAME).exists() } == true
        val keepRestore = (preserveRestoreArtifacts ?: false) || restoreJournalExists

        val protectedNames = mutableSetOf(
            MigrationJournal.BACKUP_FILE_NAME,
            MigrationJournal.JOURNAL_FILE_NAME,
            RestoreJournal.JOURNAL_FILE_NAME,
            NativeVaultSession.DB_NAME,
        )
        if (keepRestore) {
            protectedNames.add(RestoreJournal.PRE_RESTORE_FILE_NAME)
            protectedNames.add(RestoreJournal.IMPORT_FILE_NAME)
        }

        databasesDir?.listFiles()?.forEach { f ->
            if (f.name in protectedNames) return@forEach
            if (f.name.endsWith(".import") || f.name.endsWith(".tmp") ||
                f.name.endsWith(".prerestore") || f.name.endsWith(".snap")
            ) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
        filesDir?.let { fd ->
            val mergeDir = File(fd, "merge")
            mergeDir.listFiles()?.forEach { f ->
                if (f.name == "remote.db" || f.name.endsWith(".tmp")) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
        }
    }
}
