package com.strongbox.vault

import com.strongbox.vault.MigrationJournal.JournalData
import com.strongbox.vault.MigrationJournal.LoadResult
import com.strongbox.vault.MigrationJournal.MigrationState
import java.io.File

/**
 * MigrationCoordinator — orkestrasi state machine migrasi v2.0 tahan-crash (CP-041.3).
 *
 * Urutan 9 langkah yang ditegakkan:
 *   1. Verifikasi DB lama, checkpoint WAL, salin & verifikasi `app.db.v2bak`,
 *      tulis jurnal `PRE_BACKUP_VERIFIED` (+ HMAC Keystore).
 *   2. Tulis jurnal `REKEY_IN_PROGRESS`.
 *   3. Eksekusi `PRAGMA rekey` ke DEK baru.
 *   4. Buka & verifikasi DB dengan DEK baru (`integrity_check == "ok"`).
 *   5. Tulis jurnal `DB_REKEYED_UNCOMMITTED`.
 *   6. Commit metadata baru secara sinkron ke `CapacitorStorage`.
 *   7. Verifikasi read-back metadata; tulis jurnal `METADATA_PERSISTED`.
 *   8. Tulis jurnal `CLEANUP_PENDING`.
 *   9. Hapus kredensial lama `MY_SHARED_PREF`, hapus `app.db.v2bak`, hapus jurnal.
 */
object MigrationCoordinator {

    interface MetadataStore {
        fun commitNewVaultMetadata(salt: String, wrapPw: String, kdf: String): Boolean
        fun readCommittedMetadata(): CommittedMeta?
        fun clearLegacyCredentials(): Boolean
    }

    data class CommittedMeta(
        val salt: String,
        val wrapPw: String,
        val kdf: String,
        val setupDone: String,
        val migratedV2: String,
    )

    interface DbOps {
        /** Checkpoint WAL & verifikasi DB lama dapat dibuka dan dibaca. */
        fun checkpointAndVerifyOld(dbFile: File)
        /** Verifikasi backup pra-migrasi dapat dibuka dengan kunci lama dan integrity_check == ok. */
        fun verifyBackupWithOldKey(backupFile: File)
        /** Rekey DB dari kunci lama ke DEK baru. */
        fun rekeyToNewDek(dbFile: File)
        /** Verifikasi DB setelah rekey dengan DEK baru dan integrity_check == ok. */
        fun verifyDbWithNewKey(dbFile: File)
    }

    sealed class RecoveryOutcome {
        object NoMigrationPending : RecoveryOutcome()
        object RecoveredToV2 : RecoveryOutcome()
        object CompletedForward : RecoveryOutcome()
        data class HoldAmbiguous(val reason: String) : RecoveryOutcome()
    }

    /** Hook opsional khusus pengujian untuk menyuntikkan simulasi crash antar-step. */
    fun runMigration(
        dbFile: File,
        backupFile: File,
        journalFile: File,
        targetSalt: String,
        targetWrapPw: String,
        targetKdf: String,
        signer: MigrationJournal.HmacSigner,
        metadata: MetadataStore,
        dbOps: DbOps,
        nowMs: Long = System.currentTimeMillis(),
        afterStatePersisted: ((MigrationState) -> Unit)? = null,
    ) {
        // 1. Pre-migration consistent backup & verification BEFORE any rekey
        dbOps.checkpointAndVerifyOld(dbFile)
        if (!BackupVerifier.isWalSidecarClean(dbFile)) {
            throw IllegalStateException("migration_wal_not_empty")
        }
        BackupVerifier.copyFileAtomicWithSync(dbFile, backupFile)
        try {
            dbOps.verifyBackupWithOldKey(backupFile)
        } catch (e: Exception) {
            backupFile.delete()
            throw e
        }
        val backupSha = BackupVerifier.sha256File(backupFile)

        var journal = JournalData(
            state = MigrationState.PRE_BACKUP_VERIFIED,
            startedAt = nowMs,
            backupPath = MigrationJournal.BACKUP_FILE_NAME,
            backupSha256 = backupSha,
            targetSalt = targetSalt,
            targetWrapPw = targetWrapPw,
            targetKdf = targetKdf,
        )
        MigrationJournal.writeAtomic(journalFile, journal, signer)
        afterStatePersisted?.invoke(MigrationState.PRE_BACKUP_VERIFIED)

        // 2. Persist REKEY_IN_PROGRESS
        check(MigrationJournal.canTransition(journal.state, MigrationState.REKEY_IN_PROGRESS))
        journal = journal.copy(state = MigrationState.REKEY_IN_PROGRESS)
        MigrationJournal.writeAtomic(journalFile, journal, signer)
        afterStatePersisted?.invoke(MigrationState.REKEY_IN_PROGRESS)

        // 3. Execute SQLCipher rekey
        dbOps.rekeyToNewDek(dbFile)

        // 4. Open & verify DB using new DEK
        dbOps.verifyDbWithNewKey(dbFile)

        // 5. Persist DB_REKEYED_UNCOMMITTED
        check(MigrationJournal.canTransition(journal.state, MigrationState.DB_REKEYED_UNCOMMITTED))
        journal = journal.copy(state = MigrationState.DB_REKEYED_UNCOMMITTED)
        MigrationJournal.writeAtomic(journalFile, journal, signer)
        afterStatePersisted?.invoke(MigrationState.DB_REKEYED_UNCOMMITTED)

        // 6. Commit new metadata synchronously
        if (!metadata.commitNewVaultMetadata(targetSalt, targetWrapPw, targetKdf)) {
            throw IllegalStateException("metadata_commit_failed")
        }

        // 7. Read-back verify committed metadata
        val committed = metadata.readCommittedMetadata()
        if (!matchesJournal(committed, journal)) {
            throw IllegalStateException("metadata_verify_failed")
        }
        check(MigrationJournal.canTransition(journal.state, MigrationState.METADATA_PERSISTED))
        journal = journal.copy(state = MigrationState.METADATA_PERSISTED)
        MigrationJournal.writeAtomic(journalFile, journal, signer)
        afterStatePersisted?.invoke(MigrationState.METADATA_PERSISTED)

        // 8. Persist CLEANUP_PENDING
        check(MigrationJournal.canTransition(journal.state, MigrationState.CLEANUP_PENDING))
        journal = journal.copy(state = MigrationState.CLEANUP_PENDING)
        MigrationJournal.writeAtomic(journalFile, journal, signer)
        afterStatePersisted?.invoke(MigrationState.CLEANUP_PENDING)

        // 9. Remove legacy credentials & backup only after safety established
        if (!metadata.clearLegacyCredentials()) {
            throw IllegalStateException("legacy_cleanup_failed")
        }
        backupFile.delete()
        journalFile.delete()
    }

    /**
     * Pemulihan deterministik saat startup.
     * TIDAK PERNAH menghapus jurnal atau `app.db.v2bak` bila state ambigu / HMAC gagal / hash tidak cocok.
     */
    fun recoverPendingMigration(
        dbFile: File,
        backupFile: File,
        journalFile: File,
        signer: MigrationJournal.HmacSigner,
        metadata: MetadataStore,
    ): RecoveryOutcome {
        val loaded = when (val r = MigrationJournal.loadVerified(journalFile, signer)) {
            is LoadResult.Absent -> return RecoveryOutcome.NoMigrationPending
            is LoadResult.Ambiguous -> return RecoveryOutcome.HoldAmbiguous(r.reason)
            is LoadResult.Valid -> r.data
        }

        return when (loaded.state) {
            MigrationState.PRE_BACKUP_VERIFIED -> {
                if (backupFile.exists()) {
                    val actualSha = BackupVerifier.sha256File(backupFile)
                    if (actualSha != loaded.backupSha256) {
                        return RecoveryOutcome.HoldAmbiguous("backup_sha_mismatch")
                    }
                }
                backupFile.delete()
                journalFile.delete()
                RecoveryOutcome.RecoveredToV2
            }

            MigrationState.REKEY_IN_PROGRESS -> {
                if (!backupFile.exists()) {
                    return RecoveryOutcome.HoldAmbiguous("backup_missing")
                }
                val actualSha = BackupVerifier.sha256File(backupFile)
                if (actualSha != loaded.backupSha256) {
                    return RecoveryOutcome.HoldAmbiguous("backup_sha_mismatch")
                }
                BackupVerifier.removeSidecars(dbFile)
                BackupVerifier.copyFileAtomicWithSync(backupFile, dbFile)
                if (BackupVerifier.sha256File(dbFile) != loaded.backupSha256) {
                    return RecoveryOutcome.HoldAmbiguous("restore_verify_failed")
                }
                backupFile.delete()
                journalFile.delete()
                RecoveryOutcome.RecoveredToV2
            }

            MigrationState.DB_REKEYED_UNCOMMITTED -> {
                val existing = metadata.readCommittedMetadata()
                if (existing != null && !matchesJournal(existing, loaded)) {
                    return RecoveryOutcome.HoldAmbiguous("metadata_conflict")
                }
                if (existing == null) {
                    if (!metadata.commitNewVaultMetadata(loaded.targetSalt, loaded.targetWrapPw, loaded.targetKdf)) {
                        return RecoveryOutcome.HoldAmbiguous("metadata_commit_failed")
                    }
                    val verified = metadata.readCommittedMetadata()
                    if (!matchesJournal(verified, loaded)) {
                        return RecoveryOutcome.HoldAmbiguous("metadata_verify_failed")
                    }
                }
                val next = loaded.copy(state = MigrationState.CLEANUP_PENDING)
                MigrationJournal.writeAtomic(journalFile, next, signer)
                if (!metadata.clearLegacyCredentials()) {
                    return RecoveryOutcome.HoldAmbiguous("legacy_cleanup_failed")
                }
                backupFile.delete()
                journalFile.delete()
                RecoveryOutcome.CompletedForward
            }

            MigrationState.METADATA_PERSISTED,
            MigrationState.CLEANUP_PENDING -> {
                val committed = metadata.readCommittedMetadata()
                if (!matchesJournal(committed, loaded)) {
                    return RecoveryOutcome.HoldAmbiguous("metadata_mismatch")
                }
                if (!metadata.clearLegacyCredentials()) {
                    return RecoveryOutcome.HoldAmbiguous("legacy_cleanup_failed")
                }
                backupFile.delete()
                journalFile.delete()
                RecoveryOutcome.CompletedForward
            }

            MigrationState.COMPLETED -> {
                backupFile.delete()
                journalFile.delete()
                RecoveryOutcome.CompletedForward
            }
        }
    }

    private fun matchesJournal(meta: CommittedMeta?, j: JournalData): Boolean =
        meta != null &&
            meta.salt == j.targetSalt &&
            meta.wrapPw == j.targetWrapPw &&
            meta.kdf == j.targetKdf &&
            meta.setupDone == "1" &&
            meta.migratedV2 == "1"
}
