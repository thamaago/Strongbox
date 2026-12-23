package com.strongbox.vault

import com.strongbox.vault.MigrationCoordinator.CommittedMeta
import com.strongbox.vault.MigrationCoordinator.RecoveryOutcome
import com.strongbox.vault.MigrationJournal.MigrationState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class MigrationRecoveryTest {

    private class FakeHmacSigner(private val key: ByteArray = "test-hmac-key-32bytes-0123456789".toByteArray()) :
        MigrationJournal.HmacSigner {
        override fun sign(canonicalPayload: ByteArray): String {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
            return Base64.getEncoder().encodeToString(mac.doFinal(canonicalPayload))
        }

        override fun verify(canonicalPayload: ByteArray, expectedB64: String): Boolean {
            val expected = try { Base64.getDecoder().decode(expectedB64) } catch (_: Exception) { return false }
            val actual = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(canonicalPayload)
            return MessageDigest.isEqual(actual, expected)
        }
    }

    private class FakeMetadataStore : MigrationCoordinator.MetadataStore {
        var committed: CommittedMeta? = null
        var legacyPasswordPresent = true
        var failCommit = false
        var failClearLegacy = false

        override fun commitNewVaultMetadata(salt: String, wrapPw: String, kdf: String): Boolean {
            if (failCommit) return false
            committed = CommittedMeta(salt, wrapPw, kdf, "1", "1")
            return true
        }

        override fun readCommittedMetadata(): CommittedMeta? = committed

        override fun clearLegacyCredentials(): Boolean {
            if (failClearLegacy) return false
            legacyPasswordPresent = false
            return true
        }
    }

    private class FakeDbOps(
        var failPreCheck: Boolean = false,
        var failVerifyBackup: Boolean = false,
        var failRekey: Boolean = false,
        var failVerifyNew: Boolean = false,
        private val oldContent: ByteArray = "OLD_V2_DB".repeat(600).toByteArray(),
        private val newContent: ByteArray = "NEW_V3_DB".repeat(600).toByteArray(),
    ) : MigrationCoordinator.DbOps {
        override fun checkpointAndVerifyOld(dbFile: File) {
            if (failPreCheck) throw IllegalStateException("migration_checkpoint_busy")
        }

        override fun verifyBackupWithOldKey(backupFile: File) {
            if (failVerifyBackup) throw IllegalStateException("integrity_check_failed")
        }

        override fun rekeyToNewDek(dbFile: File) {
            if (failRekey) throw IllegalStateException("rekey_failed")
            dbFile.writeBytes(newContent)
        }

        override fun verifyDbWithNewKey(dbFile: File) {
            if (failVerifyNew) throw IllegalStateException("new_key_verify_failed")
        }
    }

    private lateinit var dir: File
    private lateinit var dbFile: File
    private lateinit var backupFile: File
    private lateinit var journalFile: File
    private lateinit var signer: FakeHmacSigner
    private val oldBytes = "OLD_V2_DB".repeat(600).toByteArray()
    private val newBytes = "NEW_V3_DB".repeat(600).toByteArray()

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("strongbox-mig-test").toFile()
        dbFile = File(dir, "app.db").apply { writeBytes(oldBytes) }
        backupFile = File(dir, MigrationJournal.BACKUP_FILE_NAME)
        journalFile = File(dir, MigrationJournal.JOURNAL_FILE_NAME)
        signer = FakeHmacSigner()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun happyPathCompletesAndCleansLegacyAndArtifacts() {
        val meta = FakeMetadataStore()
        MigrationCoordinator.runMigration(
            dbFile, backupFile, journalFile, "saltB64", "wrapB64", "argon2id\$m=65536,t=3,p=1",
            signer, meta, FakeDbOps(oldContent = oldBytes, newContent = newBytes), nowMs = 1000L
        )
        assertTrue(dbFile.readBytes().contentEquals(newBytes))
        assertNotNull(meta.committed)
        assertFalse(meta.legacyPasswordPresent)
        assertFalse(backupFile.exists())
        assertFalse(journalFile.exists())
    }

    @Test
    fun preBackupFailureAbortsWithoutTouchingOriginalOrLegacy() {
        val meta = FakeMetadataStore()
        try {
            MigrationCoordinator.runMigration(
                dbFile, backupFile, journalFile, "s", "w", "k",
                signer, meta, FakeDbOps(failVerifyBackup = true), nowMs = 1000L
            )
            fail("Expected failure")
        } catch (_: IllegalStateException) {
        }
        assertTrue(dbFile.readBytes().contentEquals(oldBytes))
        assertTrue(meta.legacyPasswordPresent)
        assertFalse(backupFile.exists())
        assertFalse(journalFile.exists())
    }

    @Test
    fun crashAtPreBackupVerifiedRecoversToV2() {
        val meta = FakeMetadataStore()
        try {
            MigrationCoordinator.runMigration(
                dbFile, backupFile, journalFile, "s", "w", "k",
                signer, meta, FakeDbOps(), nowMs = 1000L,
                afterStatePersisted = { st -> if (st == MigrationState.PRE_BACKUP_VERIFIED) throw RuntimeException("crash") }
            )
            fail("Expected simulated crash")
        } catch (_: RuntimeException) {
        }
        val outcome = MigrationCoordinator.recoverPendingMigration(dbFile, backupFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.RecoveredToV2, outcome)
        assertTrue(dbFile.readBytes().contentEquals(oldBytes))
        assertTrue(meta.legacyPasswordPresent)
        assertFalse(backupFile.exists())
        assertFalse(journalFile.exists())
    }

    @Test
    fun crashAtRekeyInProgressRestoresVerifiedBackup() {
        val meta = FakeMetadataStore()
        try {
            MigrationCoordinator.runMigration(
                dbFile, backupFile, journalFile, "s", "w", "k",
                signer, meta, FakeDbOps(oldContent = oldBytes, newContent = newBytes), nowMs = 1000L,
                afterStatePersisted = { st -> if (st == MigrationState.REKEY_IN_PROGRESS) throw RuntimeException("crash") }
            )
            fail("Expected simulated crash")
        } catch (_: RuntimeException) {
        }
        // Simulate partial/corrupted rekey on app.db
        dbFile.writeBytes("CORRUPT_HALF_REKEY".toByteArray())

        val outcome = MigrationCoordinator.recoverPendingMigration(dbFile, backupFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.RecoveredToV2, outcome)
        assertTrue(dbFile.readBytes().contentEquals(oldBytes))
        assertTrue(meta.legacyPasswordPresent)
        assertFalse(backupFile.exists())
        assertFalse(journalFile.exists())
    }

    @Test
    fun crashAtDbRekeyedUncommittedPromotesMetadataForward() {
        val meta = FakeMetadataStore()
        try {
            MigrationCoordinator.runMigration(
                dbFile, backupFile, journalFile, "s", "w", "k",
                signer, meta, FakeDbOps(oldContent = oldBytes, newContent = newBytes), nowMs = 1000L,
                afterStatePersisted = { st -> if (st == MigrationState.DB_REKEYED_UNCOMMITTED) throw RuntimeException("crash") }
            )
            fail("Expected simulated crash")
        } catch (_: RuntimeException) {
        }
        val outcome = MigrationCoordinator.recoverPendingMigration(dbFile, backupFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.CompletedForward, outcome)
        assertTrue(dbFile.readBytes().contentEquals(newBytes))
        assertNotNull(meta.committed)
        assertFalse(meta.legacyPasswordPresent)
        assertFalse(backupFile.exists())
        assertFalse(journalFile.exists())
    }

    @Test
    fun crashAtMetadataPersistedCompletesCleanupForward() {
        val meta = FakeMetadataStore()
        try {
            MigrationCoordinator.runMigration(
                dbFile, backupFile, journalFile, "s", "w", "k",
                signer, meta, FakeDbOps(oldContent = oldBytes, newContent = newBytes), nowMs = 1000L,
                afterStatePersisted = { st -> if (st == MigrationState.METADATA_PERSISTED) throw RuntimeException("crash") }
            )
            fail("Expected simulated crash")
        } catch (_: RuntimeException) {
        }
        assertTrue(meta.legacyPasswordPresent)
        val outcome = MigrationCoordinator.recoverPendingMigration(dbFile, backupFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.CompletedForward, outcome)
        assertFalse(meta.legacyPasswordPresent)
        assertFalse(backupFile.exists())
        assertFalse(journalFile.exists())
    }

    @Test
    fun tamperedOrMalformedJournalHoldsWithoutDeletingBackup() {
        backupFile.writeBytes(oldBytes)
        journalFile.writeText("{corrupted-json")
        val meta = FakeMetadataStore()
        val malformed = MigrationCoordinator.recoverPendingMigration(dbFile, backupFile, journalFile, signer, meta)
        assertTrue(malformed is RecoveryOutcome.HoldAmbiguous)
        assertTrue(backupFile.exists())
        assertTrue(journalFile.exists())

        // Valid JSON but invalid HMAC
        val badData = MigrationJournal.JournalData(
            state = MigrationState.REKEY_IN_PROGRESS,
            startedAt = 1234L,
            backupSha256 = BackupVerifier.sha256File(backupFile),
            targetSalt = "s", targetWrapPw = "w", targetKdf = "k",
        )
        MigrationJournal.writeAtomic(journalFile, badData, FakeHmacSigner("different-key-32bytes-0123456789".toByteArray()))
        val tampered = MigrationCoordinator.recoverPendingMigration(dbFile, backupFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.HoldAmbiguous("journal_hmac_invalid"), tampered)
        assertTrue(backupFile.exists())
        assertTrue(journalFile.exists())
    }
}
