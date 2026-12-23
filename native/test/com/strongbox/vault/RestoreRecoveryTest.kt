package com.strongbox.vault

import com.strongbox.vault.RestoreCoordinator.RecoveryOutcome
import com.strongbox.vault.RestoreCoordinator.VaultMetadataSnapshot
import com.strongbox.vault.RestoreJournal.RestoreState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

class RestoreRecoveryTest {

    private class FakeHmacSigner(private val key: ByteArray = "restore-hmac-key-32bytes-0123456".toByteArray()) :
        RestoreJournal.HmacSigner {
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

    private class FakeMetadataStore(var snap: VaultMetadataSnapshot) : RestoreCoordinator.MetadataStore {
        var failCommit = false
        var failRestore = false

        override fun readSnapshot(): VaultMetadataSnapshot = snap

        override fun commitTargetMetadata(salt: String, wrapPw: String, kdf: String): Boolean {
            if (failCommit) return false
            snap = VaultMetadataSnapshot(salt, wrapPw, kdf, wrapBio = "", setupDone = "1", migratedV2 = "1")
            return true
        }

        override fun restoreMetadataSnapshot(snapshot: VaultMetadataSnapshot): Boolean {
            if (failRestore) return false
            snap = snapshot
            return true
        }
    }

    private lateinit var dbDir: File
    private lateinit var filesDir: File
    private lateinit var dbFile: File
    private lateinit var stagedFile: File
    private lateinit var preRestoreFile: File
    private lateinit var journalFile: File
    private lateinit var signer: FakeHmacSigner

    private val oldDbBytes = "ORIGINAL_HEALTHY_VAULT".repeat(300).toByteArray()
    private val newDbBytes = "RESTORED_TARGET_VAULT!".repeat(300).toByteArray()
    private val preMeta = VaultMetadataSnapshot("oldSalt", "oldWrap", "oldKdf", "oldBio", "1", "1")

    @Before
    fun setUp() {
        dbDir = Files.createTempDirectory("strongbox-restore-db").toFile()
        filesDir = Files.createTempDirectory("strongbox-restore-files").toFile()
        dbFile = File(dbDir, "app.db").apply { writeBytes(oldDbBytes) }
        stagedFile = File(dbDir, RestoreJournal.IMPORT_FILE_NAME).apply { writeBytes(newDbBytes) }
        preRestoreFile = File(dbDir, RestoreJournal.PRE_RESTORE_FILE_NAME)
        journalFile = File(filesDir, RestoreJournal.JOURNAL_FILE_NAME)
        signer = FakeHmacSigner()
    }

    @After
    fun tearDown() {
        dbDir.deleteRecursively()
        filesDir.deleteRecursively()
    }

    private fun runCrashAt(state: RestoreState): Pair<FakeMetadataStore, String> {
        val meta = FakeMetadataStore(preMeta)
        val sha = BackupVerifier.sha256File(stagedFile)
        try {
            RestoreCoordinator.executeRestore(
                dbFile, stagedFile, preRestoreFile, journalFile, sha,
                "newSalt", "newWrap", "newKdf", signer, meta, nowMs = 1000L,
                afterStatePersisted = { st -> if (st == state) throw RuntimeException("crash_$state") }
            )
            fail("Expected simulated crash at $state")
        } catch (_: RuntimeException) {
        }
        return meta to sha
    }

    @Test
    fun happyPathReplacesDbAndMetadataAndCleansArtifacts() {
        val meta = FakeMetadataStore(preMeta)
        val sha = BackupVerifier.sha256File(stagedFile)
        RestoreCoordinator.executeRestore(
            dbFile, stagedFile, preRestoreFile, journalFile, sha,
            "newSalt", "newWrap", "newKdf", signer, meta, nowMs = 1000L
        )
        assertTrue(dbFile.readBytes().contentEquals(newDbBytes))
        assertEquals("newSalt", meta.snap.salt)
        assertEquals("", meta.snap.wrapBio)
        assertFalse(preRestoreFile.exists())
        assertFalse(stagedFile.exists())
        assertFalse(journalFile.exists())
    }

    @Test
    fun crashAfterStagingRollsBackCleanly() {
        val (meta, _) = runCrashAt(RestoreState.RESTORE_STAGED)
        val out = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.RolledBackToOriginal, out)
        assertTrue(dbFile.readBytes().contentEquals(oldDbBytes))
        assertEquals(preMeta, meta.snap)
    }

    @Test
    fun crashAfterPreRestoreBackupRollsBackCleanly() {
        val (meta, _) = runCrashAt(RestoreState.PRE_RESTORE_BACKUP_VERIFIED)
        assertTrue(preRestoreFile.exists())
        val out = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.RolledBackToOriginal, out)
        assertTrue(dbFile.readBytes().contentEquals(oldDbBytes))
        assertEquals(preMeta, meta.snap)
    }

    @Test
    fun crashBeforeAndAfterDbReplacementRollsBackBothDbAndMetadata() {
        val (metaStarted, _) = runCrashAt(RestoreState.RESTORE_REPLACEMENT_STARTED)
        assertEquals(
            RecoveryOutcome.RolledBackToOriginal,
            RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, metaStarted)
        )
        assertTrue(dbFile.readBytes().contentEquals(oldDbBytes))
        assertEquals(preMeta, metaStarted.snap)

        // Reset staged & test crash immediately after replacement
        stagedFile.writeBytes(newDbBytes)
        val (metaReplaced, _) = runCrashAt(RestoreState.RESTORE_REPLACED)
        assertTrue(dbFile.readBytes().contentEquals(newDbBytes))
        assertEquals(
            RecoveryOutcome.RolledBackToOriginal,
            RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, metaReplaced)
        )
        assertTrue(dbFile.readBytes().contentEquals(oldDbBytes))
        assertEquals(preMeta, metaReplaced.snap)
    }

    @Test
    fun failureBeforeMetadataCommitRollsBackOriginalDbAndBioMetadata() {
        val meta = FakeMetadataStore(preMeta).apply { failCommit = true }
        val sha = BackupVerifier.sha256File(stagedFile)
        try {
            RestoreCoordinator.executeRestore(
                dbFile, stagedFile, preRestoreFile, journalFile, sha,
                "newSalt", "newWrap", "newKdf", signer, meta, nowMs = 1000L
            )
            fail("Expected metadata commit failure")
        } catch (_: IllegalStateException) {
        }
        assertTrue(dbFile.readBytes().contentEquals(oldDbBytes))
        assertEquals(preMeta, meta.snap)
    }

    @Test
    fun crashAtVerificationPassedCompletesForwardWhenConsistentAndHoldsWhenMismatched() {
        val (meta, _) = runCrashAt(RestoreState.RESTORE_VERIFICATION_PASSED)
        val out = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.CompletedForward, out)
        assertTrue(dbFile.readBytes().contentEquals(newDbBytes))
        assertEquals("newSalt", meta.snap.salt)

        // Now simulate mismatch between DB and metadata
        dbFile.writeBytes(oldDbBytes)
        stagedFile.writeBytes(newDbBytes)
        val (metaBad, _) = runCrashAt(RestoreState.RESTORE_VERIFICATION_PASSED)
        metaBad.snap = preMeta // mismatch!
        val held = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, metaBad)
        assertEquals(RecoveryOutcome.HoldAmbiguous("restored_metadata_mismatch"), held)
        assertTrue(preRestoreFile.exists())
        assertTrue(journalFile.exists())
    }

    @Test
    fun corruptedOrInvalidHmacJournalPreservesRollbackArtifactsDuringSweep() {
        preRestoreFile.writeBytes(oldDbBytes)
        journalFile.writeText("{broken-json")
        val meta = FakeMetadataStore(preMeta)
        val out1 = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta)
        assertTrue(out1 is RecoveryOutcome.HoldAmbiguous)

        // Startup sweep MUST preserve preRestore, import, and journal
        BackupVerifier.sweepStaleTempFiles(dbDir, filesDir, preserveRestoreArtifacts = true)
        assertTrue(preRestoreFile.exists())
        assertTrue(stagedFile.exists())
        assertTrue(journalFile.exists())

        // Invalid HMAC
        val badData = RestoreJournal.JournalData(
            state = RestoreState.RESTORE_REPLACED,
            startedAt = 1000L,
            stagedSha256 = BackupVerifier.sha256File(stagedFile),
            preRestoreExists = true,
            preRestoreSha256 = BackupVerifier.sha256File(preRestoreFile),
            preSalt = "oldSalt", preWrapPw = "oldWrap", preKdf = "oldKdf",
            preWrapBio = "oldBio", preSetupDone = "1", preMigratedV2 = "1",
            targetSalt = "newSalt", targetWrapPw = "newWrap", targetKdf = "newKdf",
        )
        RestoreJournal.writeAtomic(journalFile, badData, FakeHmacSigner("wrong-key-32bytes-0123456789abcd".toByteArray()))
        val out2 = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.HoldAmbiguous("restore_journal_hmac_invalid"), out2)
        assertTrue(preRestoreFile.exists())
        assertTrue(journalFile.exists())
    }

    @Test
    fun missingRollbackSnapshotOrRollbackFailureHoldsWithoutDeletingJournal() {
        val (meta, _) = runCrashAt(RestoreState.RESTORE_REPLACED)
        preRestoreFile.delete()
        val missing = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.HoldAmbiguous("prerestore_missing"), missing)
        assertTrue(journalFile.exists())

        // Rollback failure (metadata restore fails)
        stagedFile.writeBytes(newDbBytes)
        val (metaFail, _) = runCrashAt(RestoreState.RESTORE_REPLACED)
        metaFail.failRestore = true
        val rbFail = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, metaFail)
        assertEquals(RecoveryOutcome.HoldAmbiguous("rollback_failed"), rbFail)
        assertTrue(preRestoreFile.exists())
        assertTrue(journalFile.exists())
    }

    @Test
    fun crashAfterRestoreCompletedVerifiesForwardWithoutRollback() {
        val (meta, _) = runCrashAt(RestoreState.RESTORE_COMPLETED)
        assertTrue(preRestoreFile.exists())
        assertTrue(journalFile.exists())

        val out = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.CompletedForward, out)
        assertTrue(dbFile.readBytes().contentEquals(newDbBytes))
        assertEquals("newSalt", meta.snap.salt)
        assertFalse(preRestoreFile.exists())
        assertFalse(stagedFile.exists())
        assertFalse(journalFile.exists())
    }

    @Test
    fun restoreCompletedWithMissingOrCorruptedRollbackStillCompletesForwardIfDbAndMetaValid() {
        val (meta, _) = runCrashAt(RestoreState.RESTORE_COMPLETED)
        // Missing preRestoreFile after RESTORE_COMPLETED (simulates crash mid-cleanup)
        preRestoreFile.delete()
        stagedFile.delete()
        val outMissing = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.CompletedForward, outMissing)
        assertTrue(dbFile.readBytes().contentEquals(newDbBytes))
        assertFalse(journalFile.exists())

        // Corrupted preRestoreFile after RESTORE_COMPLETED
        stagedFile.writeBytes(newDbBytes)
        dbFile.writeBytes(oldDbBytes)
        val (meta2, _) = runCrashAt(RestoreState.RESTORE_COMPLETED)
        preRestoreFile.writeBytes("CORRUPT_ROLLBACK".toByteArray())
        val outCorrupt = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta2)
        assertEquals(RecoveryOutcome.CompletedForward, outCorrupt)
        assertTrue(dbFile.readBytes().contentEquals(newDbBytes))
        assertFalse(preRestoreFile.exists())
        assertFalse(journalFile.exists())
    }

    @Test
    fun restoreCompletedWithDbOrMetadataMismatchHoldsAndPreservesArtifacts() {
        // DB mismatch while journal says RESTORE_COMPLETED
        val (metaDbBad, _) = runCrashAt(RestoreState.RESTORE_COMPLETED)
        dbFile.writeBytes(oldDbBytes)
        val heldDb = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, metaDbBad)
        assertEquals(RecoveryOutcome.HoldAmbiguous("restored_db_mismatch"), heldDb)
        assertTrue(preRestoreFile.exists())
        assertTrue(journalFile.exists())

        // Metadata mismatch while journal says RESTORE_COMPLETED
        stagedFile.writeBytes(newDbBytes)
        dbFile.writeBytes(oldDbBytes)
        val (metaBad, _) = runCrashAt(RestoreState.RESTORE_COMPLETED)
        metaBad.snap = preMeta
        val heldMeta = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, metaBad)
        assertEquals(RecoveryOutcome.HoldAmbiguous("restored_metadata_mismatch"), heldMeta)
        assertTrue(preRestoreFile.exists())
        assertTrue(journalFile.exists())
    }

    @Test
    fun journalHmacCoversMetadataSnapshotsAndContainsNoSecrets() {
        val (meta, _) = runCrashAt(RestoreState.RESTORE_COMPLETED)
        val raw = journalFile.readText(Charsets.UTF_8)
        assertFalse(raw.contains("dek"))
        assertFalse(raw.contains("kek"))
        assertFalse(raw.contains("password"))

        // Tamper with a metadata snapshot field (targetSalt) without re-signing
        val tampered = raw.replace("\"targetSalt\":\"newSalt\"", "\"targetSalt\":\"evilSalt\"")
        journalFile.writeText(tampered)
        val out = RestoreCoordinator.recoverPendingRestore(dbFile, stagedFile, preRestoreFile, journalFile, signer, meta)
        assertEquals(RecoveryOutcome.HoldAmbiguous("restore_journal_hmac_invalid"), out)
        assertTrue(preRestoreFile.exists())
        assertTrue(journalFile.exists())
    }
}
