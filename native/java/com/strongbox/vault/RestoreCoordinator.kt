package com.strongbox.vault

import com.strongbox.vault.RestoreJournal.JournalData
import com.strongbox.vault.RestoreJournal.LoadResult
import com.strongbox.vault.RestoreJournal.RestoreState
import java.io.File

/**
 * RestoreCoordinator — protokol restore tahan-crash dengan sinkronisasi atomik
 * antara database dan metadata (CP-041.3 Remediasi).
 *
 * TIDAK PERNAH mengizinkan database lama dipasangkan dengan metadata baru,
 * dan TIDAK PERNAH menghapus `app.db.prerestore` sebelum verifikasi selesai.
 */
object RestoreCoordinator {

    data class VaultMetadataSnapshot(
        val salt: String,
        val wrapPw: String,
        val kdf: String,
        val wrapBio: String,
        val setupDone: String,
        val migratedV2: String,
    )

    interface MetadataStore {
        fun readSnapshot(): VaultMetadataSnapshot
        fun commitTargetMetadata(salt: String, wrapPw: String, kdf: String): Boolean
        fun restoreMetadataSnapshot(snapshot: VaultMetadataSnapshot): Boolean
    }

    sealed class RecoveryOutcome {
        object NoRestorePending : RecoveryOutcome()
        object RolledBackToOriginal : RecoveryOutcome()
        object CompletedForward : RecoveryOutcome()
        data class HoldAmbiguous(val reason: String) : RecoveryOutcome()
    }

    fun executeRestore(
        dbFile: File,
        stagedImportFile: File,
        preRestoreFile: File,
        journalFile: File,
        stagedSha256: String,
        targetSalt: String?,
        targetWrapPw: String?,
        targetKdf: String?,
        signer: RestoreJournal.HmacSigner,
        metadata: MetadataStore,
        nowMs: Long = System.currentTimeMillis(),
        afterStatePersisted: ((RestoreState) -> Unit)? = null,
        beforeDbReplace: (() -> Unit)? = null,
        beforeMetadataCommit: (() -> Unit)? = null,
    ): Long {
        if (!stagedImportFile.exists() || stagedImportFile.length() < BackupVerifier.MIN_SQLITE_BYTES) {
            throw IllegalStateException("invalid_backup")
        }
        if (BackupVerifier.sha256File(stagedImportFile) != stagedSha256.lowercase()) {
            throw IllegalStateException("integrity_check_failed")
        }

        val preMeta = metadata.readSnapshot()
        val preExists = dbFile.exists()
        val preSha = if (preExists) BackupVerifier.sha256File(dbFile) else ""

        // 1. RESTORE_STAGED
        var journal = JournalData(
            state = RestoreState.RESTORE_STAGED,
            startedAt = nowMs,
            stagedSha256 = stagedSha256.lowercase(),
            preRestoreExists = preExists,
            preRestoreSha256 = preSha,
            preSalt = preMeta.salt,
            preWrapPw = preMeta.wrapPw,
            preKdf = preMeta.kdf,
            preWrapBio = preMeta.wrapBio,
            preSetupDone = preMeta.setupDone,
            preMigratedV2 = preMeta.migratedV2,
            targetSalt = targetSalt.orEmpty(),
            targetWrapPw = targetWrapPw.orEmpty(),
            targetKdf = targetKdf.orEmpty(),
        )
        RestoreJournal.writeAtomic(journalFile, journal, signer)
        afterStatePersisted?.invoke(RestoreState.RESTORE_STAGED)

        // 2. PRE_RESTORE_BACKUP_VERIFIED
        if (preExists) {
            BackupVerifier.copyFileAtomicWithSync(dbFile, preRestoreFile)
            if (BackupVerifier.sha256File(preRestoreFile) != preSha) {
                throw IllegalStateException("prerestore_verify_failed")
            }
        }
        check(RestoreJournal.canTransition(journal.state, RestoreState.PRE_RESTORE_BACKUP_VERIFIED))
        journal = journal.copy(state = RestoreState.PRE_RESTORE_BACKUP_VERIFIED)
        RestoreJournal.writeAtomic(journalFile, journal, signer)
        afterStatePersisted?.invoke(RestoreState.PRE_RESTORE_BACKUP_VERIFIED)

        // 3. RESTORE_REPLACEMENT_STARTED
        check(RestoreJournal.canTransition(journal.state, RestoreState.RESTORE_REPLACEMENT_STARTED))
        journal = journal.copy(state = RestoreState.RESTORE_REPLACEMENT_STARTED)
        RestoreJournal.writeAtomic(journalFile, journal, signer)
        afterStatePersisted?.invoke(RestoreState.RESTORE_REPLACEMENT_STARTED)

        try {
            beforeDbReplace?.invoke()
            BackupVerifier.removeSidecars(dbFile)
            if (!stagedImportFile.renameTo(dbFile)) {
                BackupVerifier.copyFileAtomicWithSync(stagedImportFile, dbFile)
                stagedImportFile.delete()
            }
            if (BackupVerifier.sha256File(dbFile) != journal.stagedSha256) {
                throw IllegalStateException("restored_db_verify_failed")
            }

            // 4. RESTORE_REPLACED
            check(RestoreJournal.canTransition(journal.state, RestoreState.RESTORE_REPLACED))
            journal = journal.copy(state = RestoreState.RESTORE_REPLACED)
            RestoreJournal.writeAtomic(journalFile, journal, signer)
        } catch (e: Exception) {
            if (rollbackInternal(dbFile, preRestoreFile, journal, metadata)) {
                if (stagedImportFile.exists()) stagedImportFile.delete()
                journalFile.delete()
            }
            throw e
        }
        afterStatePersisted?.invoke(RestoreState.RESTORE_REPLACED)

        try {
            // 5. Commit target metadata synchronously & verify read-back
            beforeMetadataCommit?.invoke()
            if (journal.targetSalt.isNotEmpty() && journal.targetWrapPw.isNotEmpty() && journal.targetKdf.isNotEmpty()) {
                if (!metadata.commitTargetMetadata(journal.targetSalt, journal.targetWrapPw, journal.targetKdf)) {
                    throw IllegalStateException("metadata_commit_failed")
                }
                val verifiedMeta = metadata.readSnapshot()
                if (!matchesTargetMetadata(verifiedMeta, journal)) {
                    throw IllegalStateException("metadata_verify_failed")
                }
            }

            // 6. RESTORE_VERIFICATION_PASSED
            check(RestoreJournal.canTransition(journal.state, RestoreState.RESTORE_VERIFICATION_PASSED))
            journal = journal.copy(state = RestoreState.RESTORE_VERIFICATION_PASSED)
            RestoreJournal.writeAtomic(journalFile, journal, signer)
        } catch (e: Exception) {
            if (rollbackInternal(dbFile, preRestoreFile, journal, metadata)) {
                if (stagedImportFile.exists()) stagedImportFile.delete()
                journalFile.delete()
            }
            throw e
        }
        afterStatePersisted?.invoke(RestoreState.RESTORE_VERIFICATION_PASSED)

        // 7. RESTORE_COMPLETED + cleanup
        check(RestoreJournal.canTransition(journal.state, RestoreState.RESTORE_COMPLETED))
        journal = journal.copy(state = RestoreState.RESTORE_COMPLETED)
        RestoreJournal.writeAtomic(journalFile, journal, signer)
        afterStatePersisted?.invoke(RestoreState.RESTORE_COMPLETED)

        val finalSize = dbFile.length()
        if (preRestoreFile.exists()) preRestoreFile.delete()
        if (stagedImportFile.exists()) stagedImportFile.delete()
        journalFile.delete()
        return finalSize
    }

    private fun rollbackInternal(
        dbFile: File,
        preRestoreFile: File,
        journal: JournalData,
        metadata: MetadataStore,
    ): Boolean {
        return try {
            if (journal.preRestoreExists) {
                if (!preRestoreFile.exists()) return false
                if (BackupVerifier.sha256File(preRestoreFile) != journal.preRestoreSha256) return false
                BackupVerifier.removeSidecars(dbFile)
                BackupVerifier.copyFileAtomicWithSync(preRestoreFile, dbFile)
                if (BackupVerifier.sha256File(dbFile) != journal.preRestoreSha256) return false
            }
            val restoredMeta = metadata.restoreMetadataSnapshot(preMetadataFromJournal(journal))
            if (!restoredMeta) return false
            if (preRestoreFile.exists()) preRestoreFile.delete()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun recoverPendingRestore(
        dbFile: File,
        stagedImportFile: File,
        preRestoreFile: File,
        journalFile: File,
        signer: RestoreJournal.HmacSigner,
        metadata: MetadataStore,
    ): RecoveryOutcome {
        val loaded = when (val r = RestoreJournal.loadVerified(journalFile, signer)) {
            is LoadResult.Absent -> return RecoveryOutcome.NoRestorePending
            is LoadResult.Ambiguous -> return RecoveryOutcome.HoldAmbiguous(r.reason)
            is LoadResult.Valid -> r.data
        }

        return when (loaded.state) {
            RestoreState.RESTORE_STAGED,
            RestoreState.PRE_RESTORE_BACKUP_VERIFIED -> {
                if (loaded.preRestoreExists && (!dbFile.exists() || BackupVerifier.sha256File(dbFile) != loaded.preRestoreSha256)) {
                    return RecoveryOutcome.HoldAmbiguous("original_db_mismatch")
                }
                if (stagedImportFile.exists()) stagedImportFile.delete()
                if (preRestoreFile.exists()) preRestoreFile.delete()
                journalFile.delete()
                RecoveryOutcome.RolledBackToOriginal
            }

            RestoreState.RESTORE_REPLACEMENT_STARTED,
            RestoreState.RESTORE_REPLACED -> {
                if (loaded.preRestoreExists) {
                    if (!preRestoreFile.exists()) {
                        return RecoveryOutcome.HoldAmbiguous("prerestore_missing")
                    }
                    if (BackupVerifier.sha256File(preRestoreFile) != loaded.preRestoreSha256) {
                        return RecoveryOutcome.HoldAmbiguous("prerestore_sha_mismatch")
                    }
                }
                if (!rollbackInternal(dbFile, preRestoreFile, loaded, metadata)) {
                    return RecoveryOutcome.HoldAmbiguous("rollback_failed")
                }
                if (stagedImportFile.exists()) stagedImportFile.delete()
                journalFile.delete()
                RecoveryOutcome.RolledBackToOriginal
            }

            RestoreState.RESTORE_VERIFICATION_PASSED -> {
                if (!dbFile.exists() || BackupVerifier.sha256File(dbFile) != loaded.stagedSha256) {
                    return RecoveryOutcome.HoldAmbiguous("restored_db_mismatch")
                }
                if (loaded.targetSalt.isNotEmpty() && loaded.targetWrapPw.isNotEmpty() && loaded.targetKdf.isNotEmpty()) {
                    if (!matchesTargetMetadata(metadata.readSnapshot(), loaded)) {
                        return RecoveryOutcome.HoldAmbiguous("restored_metadata_mismatch")
                    }
                }
                if (preRestoreFile.exists()) preRestoreFile.delete()
                if (stagedImportFile.exists()) stagedImportFile.delete()
                journalFile.delete()
                RecoveryOutcome.CompletedForward
            }

            RestoreState.RESTORE_COMPLETED -> {
                if (preRestoreFile.exists()) preRestoreFile.delete()
                if (stagedImportFile.exists()) stagedImportFile.delete()
                journalFile.delete()
                RecoveryOutcome.CompletedForward
            }
        }
    }

    private fun preMetadataFromJournal(j: JournalData): VaultMetadataSnapshot = VaultMetadataSnapshot(
        salt = j.preSalt,
        wrapPw = j.preWrapPw,
        kdf = j.preKdf,
        wrapBio = j.preWrapBio,
        setupDone = j.preSetupDone,
        migratedV2 = j.preMigratedV2,
    )

    private fun matchesTargetMetadata(meta: VaultMetadataSnapshot, j: JournalData): Boolean =
        meta.salt == j.targetSalt &&
            meta.wrapPw == j.targetWrapPw &&
            meta.kdf == j.targetKdf &&
            meta.setupDone == "1" &&
            meta.migratedV2 == "1"
}
