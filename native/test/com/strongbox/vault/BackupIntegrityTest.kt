package com.strongbox.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupIntegrityTest {

    @Test
    fun walCheckpointValidationRejectsBusyOrIncomplete() {
        assertTrue(BackupVerifier.CheckpointResult(busy = 0, log = 0, checkpointed = 0).isComplete)
        assertTrue(BackupVerifier.CheckpointResult(busy = 0, log = 12, checkpointed = 12).isComplete)
        assertFalse(BackupVerifier.CheckpointResult(busy = 1, log = 12, checkpointed = 12).isComplete)
        assertFalse(BackupVerifier.CheckpointResult(busy = 0, log = 12, checkpointed = 10).isComplete)
    }

    @Test
    fun walSidecarDetectionChecksLength() {
        val dir = Files.createTempDirectory("strongbox-wal-test").toFile()
        try {
            val db = File(dir, "app.db").apply { writeBytes(ByteArray(4096)) }
            assertTrue(BackupVerifier.isWalSidecarClean(db))

            val wal = File(dir, "app.db-wal").apply { writeBytes(ByteArray(0)) }
            assertTrue(BackupVerifier.isWalSidecarClean(db))

            wal.writeBytes(ByteArray(64))
            assertFalse(BackupVerifier.isWalSidecarClean(db))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun snapshotVerificationChecksIntegrityVersionAndTables() {
        val ok = BackupVerifier.SnapshotVerification(
            integrityOk = true,
            userVersion = 5,
            tables = setOf("groups", "entries", "fields", "passkeys"),
        )
        assertTrue(ok.isValid)
        assertFalse(ok.copy(integrityOk = false).isValid)
        assertFalse(ok.copy(userVersion = 4).isValid)
        assertFalse(ok.copy(tables = setOf("groups", "entries")).isValid)
    }

    @Test
    fun backupMetaVersionAndShaValidation() {
        assertTrue(BackupVerifier.isValidBackupMetaVersion(1))
        assertFalse(BackupVerifier.isValidBackupMetaVersion(2))
        assertFalse(BackupVerifier.isValidBackupMetaVersion(0))

        assertTrue(BackupVerifier.isValidSha256Hex("a".repeat(64)))
        assertFalse(BackupVerifier.isValidSha256Hex("abc"))
        assertFalse(BackupVerifier.isValidSha256Hex("z".repeat(64)))
    }

    @Test
    fun sweepStaleTempFilesPreservesRecoveryArtifacts() {
        val dbDir = Files.createTempDirectory("strongbox-db-sweep").toFile()
        val filesDir = Files.createTempDirectory("strongbox-files-sweep").toFile()
        try {
            val appDb = File(dbDir, "app.db").apply { writeText("live") }
            val v2Bak = File(dbDir, MigrationJournal.BACKUP_FILE_NAME).apply { writeText("bak") }
            val journal = File(dbDir, MigrationJournal.JOURNAL_FILE_NAME).apply { writeText("j") }
            val staleImport = File(dbDir, "app.db.import").apply { writeText("x") }
            val staleSnap = File(dbDir, "app.db.snap").apply { writeText("x") }
            val stalePre = File(dbDir, "app.db.prerestore").apply { writeText("x") }
            val restoreJournal = File(filesDir, RestoreJournal.JOURNAL_FILE_NAME).apply { writeText("rj") }
            val mergeDir = File(filesDir, "merge").apply { mkdirs() }
            val staleRemote = File(mergeDir, "remote.db").apply { writeText("x") }

            BackupVerifier.sweepStaleTempFiles(dbDir, filesDir)

            assertTrue(appDb.exists())
            assertTrue(v2Bak.exists())
            assertTrue(journal.exists())
            assertTrue(restoreJournal.exists())
            assertTrue(stalePre.exists())
            assertTrue(staleImport.exists())
            assertFalse(staleSnap.exists())
            assertFalse(staleRemote.exists())
            assertEquals(5, dbDir.listFiles()?.size)
        } finally {
            dbDir.deleteRecursively()
            filesDir.deleteRecursively()
        }
    }
}
