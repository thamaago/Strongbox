package com.strongbox.vault

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.security.KeyStore
import java.util.Arrays
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * NativeVaultSession — pemilik tunggal siklus hidup DEK dan koneksi SQLCipher.
 *
 * KONTRAK KEAMANAN (CP-041.1):
 *  - `unlockedDek` dan `dbHandle` hanya hidup di sini, dijaga oleh `sessionLock`.
 *  - Tidak ada metode yang mengembalikan DEK, hex key, atau handle `SQLiteDatabase`
 *    keluar dari blok `withDatabase` / `withSessionHandle`.
 *  - `authGeneration` mencegah callback BiometricPrompt yang terlambat membuka
 *    vault setelah `lock()` atau pembatalan.
 */
object NativeVaultSession {

    const val DB_NAME = "app.db"
    private const val KS_PROVIDER = "AndroidKeyStore"
    private const val BIO_KEY_ALIAS = "strongbox_dek_bio_v1"

    class VaultLockedException : IllegalStateException("vault_locked")

    interface DbHandle {
        val isOpen: Boolean
        fun close()
        fun flushWal()
        fun attach(path: String, alias: String, keyHex: String)
        fun detach(alias: String)
        fun asSqlCipher(): SQLiteDatabase?
    }

    interface DbOpener {
        fun openWithRawKey(dbFile: File, rawKey: String): DbHandle
        fun openWithPassphraseAndRekey(dbFile: File, oldPassword: String, newRawKey: String): DbHandle
    }

    private class SqlCipherDbHandle(private val db: SQLiteDatabase) : DbHandle {
        override val isOpen: Boolean get() = db.isOpen
        override fun close() {
            try {
                if (db.isOpen) db.close()
            } catch (_: Exception) {
            }
        }

        override fun flushWal() {
            try {
                db.rawExecSQL("PRAGMA wal_checkpoint(TRUNCATE);")
            } catch (_: Exception) {
                // Mode jurnal non-WAL: file sudah konsisten.
            }
        }

        override fun attach(path: String, alias: String, keyHex: String) {
            val safePath = path.replace("'", "''")
            db.rawExecSQL("ATTACH DATABASE '$safePath' AS $alias KEY \"x'$keyHex'\"")
        }

        override fun detach(alias: String) {
            db.rawExecSQL("DETACH DATABASE $alias")
        }

        override fun asSqlCipher(): SQLiteDatabase = db
    }

    private object DefaultSqlCipherOpener : DbOpener {
        @Volatile
        private var libLoaded = false

        private fun ensureLib() {
            if (!libLoaded) {
                System.loadLibrary("sqlcipher")
                libLoaded = true
            }
        }

        override fun openWithRawKey(dbFile: File, rawKey: String): DbHandle {
            ensureLib()
            dbFile.parentFile?.mkdirs()
            val d = SQLiteDatabase.openOrCreateDatabase(dbFile, rawKey, null, null, null)
            try {
                VaultSchema.applyLowMemoryPragmas(d)
                d.rawQuery("SELECT count(*) FROM sqlite_master", null).use { }
                VaultSchema.ensureSchema(d)
                return SqlCipherDbHandle(d)
            } catch (e: Exception) {
                try {
                    d.close()
                } catch (_: Exception) {
                }
                throw e
            }
        }

        override fun openWithPassphraseAndRekey(
            dbFile: File,
            oldPassword: String,
            newRawKey: String
        ): DbHandle {
            ensureLib()
            val tmp = SQLiteDatabase.openOrCreateDatabase(dbFile, oldPassword, null, null, null)
            try {
                tmp.rawExecSQL("PRAGMA rekey = \"$newRawKey\";")
            } finally {
                try {
                    tmp.close()
                } catch (_: Exception) {
                }
            }
            return openWithRawKey(dbFile, newRawKey)
        }
    }

    private val sessionLock = ReentrantLock()
    private var appContext: Context? = null
    private var unlockedDek: ByteArray? = null
    private var dbHandle: DbHandle? = null
    private var sessionEpoch: String = java.util.UUID.randomUUID().toString()
    private var authGeneration: Long = 0L
    private var opener: DbOpener = DefaultSqlCipherOpener

    fun init(context: Context) {
        sessionLock.withLock {
            appContext = context.applicationContext
        }
    }

    internal fun setOpenerForTest(testOpener: DbOpener?) {
        sessionLock.withLock {
            opener = testOpener ?: DefaultSqlCipherOpener
        }
    }

    internal fun rotateSessionEpochForTest(newEpoch: String = java.util.UUID.randomUUID().toString()): String =
        sessionLock.withLock {
            sessionEpoch = newEpoch
            sessionEpoch
        }

    fun currentSessionEpoch(): String = sessionLock.withLock { sessionEpoch }

    fun currentGeneration(): Long = sessionLock.withLock { authGeneration }

    fun isUnlocked(): Boolean = sessionLock.withLock {
        unlockedDek != null && dbHandle?.isOpen == true
    }

    fun isDbOpen(): Boolean = sessionLock.withLock {
        dbHandle?.isOpen == true
    }

    /**
     * Buka sesi vault dengan DEK (mengambil kepemilikan salinan DEK dan menutup
     * koneksi lama jika ada). Jika `expectedGeneration` tidak cocok, DEK dibuang
     * dan fungsi mengembalikan `false` (biometric callback kedaluwarsa).
     */
    fun openWithDek(
        context: Context,
        dek: ByteArray,
        expectedGeneration: Long? = null
    ): Boolean {
        val dbFile = context.getDatabasePath(DB_NAME)
        return openWithDekFile(dbFile, dek, expectedGeneration)
    }

    internal fun openWithDekFile(
        dbFile: File,
        dek: ByteArray,
        expectedGeneration: Long? = null
    ): Boolean {
        val copy = dek.copyOf()
        var opened: DbHandle? = null
        return try {
            sessionLock.withLock {
                if (expectedGeneration != null && expectedGeneration != authGeneration) {
                    return@withLock false
                }
                opened = opener.openWithRawKey(dbFile, rawKey(copy))
                dbHandle?.close()
                zero(unlockedDek)
                unlockedDek = copy
                dbHandle = opened
                opened = null
                authGeneration++
                true
            }
        } catch (e: Exception) {
            opened?.close()
            zero(copy)
            throw e
        }
    }

    private fun checkpointWal(db: SQLiteDatabase, retries: Int = 3): BackupVerifier.CheckpointResult {
        var last = BackupVerifier.CheckpointResult(busy = 1, log = -1, checkpointed = -1)
        for (attempt in 0 until retries) {
            try {
                last = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { c ->
                    if (c.moveToFirst() && c.columnCount >= 3) {
                        BackupVerifier.CheckpointResult(
                            busy = c.getInt(0),
                            log = c.getInt(1),
                            checkpointed = c.getInt(2),
                        )
                    } else {
                        BackupVerifier.CheckpointResult(busy = 0, log = 0, checkpointed = 0)
                    }
                }
                if (last.isComplete) return last
            } catch (_: Exception) {
                return BackupVerifier.CheckpointResult(busy = 0, log = 0, checkpointed = 0)
            }
            try {
                Thread.sleep(50L * (attempt + 1))
            } catch (_: InterruptedException) {
                break
            }
        }
        return last
    }

    private fun verifySnapshotWithKey(dbFile: File, keyOrRaw: String, requireAppSchema: Boolean): BackupVerifier.SnapshotVerification {
        if (!dbFile.exists()) throw IllegalStateException("snapshot_missing")
        val tmp = SQLiteDatabase.openOrCreateDatabase(dbFile, keyOrRaw, null, null, null)
        try {
            val integrity = tmp.rawQuery("PRAGMA integrity_check", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            }
            val userVersion = tmp.rawQuery("PRAGMA user_version", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
            val tables = mutableSetOf<String>()
            tmp.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                while (c.moveToNext()) tables.add(c.getString(0))
            }
            val result = BackupVerifier.SnapshotVerification(
                integrityOk = integrity.equals("ok", ignoreCase = true),
                userVersion = userVersion,
                tables = tables,
            )
            if (!result.integrityOk) {
                throw IllegalStateException("integrity_check_failed")
            }
            if (requireAppSchema && !result.isValid) {
                throw IllegalStateException("schema_verification_failed")
            }
            return result
        } finally {
            try { tmp.close() } catch (_: Exception) {}
        }
    }

    private fun androidMetadataStore(context: Context): MigrationCoordinator.MetadataStore {
        val capPrefs = context.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE)
        val v2Prefs = context.getSharedPreferences("MY_SHARED_PREF", Context.MODE_PRIVATE)
        return object : MigrationCoordinator.MetadataStore {
            override fun commitNewVaultMetadata(salt: String, wrapPw: String, kdf: String): Boolean =
                capPrefs.edit()
                    .putString("vault.salt", salt)
                    .putString("vault.wrapPw", wrapPw)
                    .putString("vault.kdf", kdf)
                    .putString("vault.setupDone", "1")
                    .putString("vault.migratedV2", "1")
                    .commit()

            override fun readCommittedMetadata(): MigrationCoordinator.CommittedMeta? {
                val salt = capPrefs.getString("vault.salt", null) ?: return null
                val wrapPw = capPrefs.getString("vault.wrapPw", null) ?: return null
                val kdf = capPrefs.getString("vault.kdf", null) ?: return null
                val setupDone = capPrefs.getString("vault.setupDone", null) ?: return null
                val migratedV2 = capPrefs.getString("vault.migratedV2", null) ?: return null
                return MigrationCoordinator.CommittedMeta(salt, wrapPw, kdf, setupDone, migratedV2)
            }

            override fun clearLegacyCredentials(): Boolean =
                v2Prefs.edit().clear().commit()
        }
    }

    /**
     * Crash-safe 9-step v2.0 migration under `sessionLock` (CP-041.3).
     * Never executes `PRAGMA rekey` before a verified, integrity-checked backup exists.
     */
    fun migrateFromV2Safe(
        context: Context,
        oldPassword: String,
        newDek: ByteArray,
        targetSalt: String,
        targetWrapPw: String,
        targetKdf: String,
    ) {
        val dbFile = context.getDatabasePath(DB_NAME)
        val backupFile = File(dbFile.parentFile, MigrationJournal.BACKUP_FILE_NAME)
        val journalFile = File(context.filesDir, MigrationJournal.JOURNAL_FILE_NAME)
        val copy = newDek.copyOf()
        val newRawKey = rawKey(copy)

        try {
            sessionLock.withLock {
                // Close any active handle before migration
                dbHandle?.close()
                dbHandle = null
                zero(unlockedDek)
                unlockedDek = null

                val ops = object : MigrationCoordinator.DbOps {
                    override fun checkpointAndVerifyOld(dbFile: File) {
                        if (!dbFile.exists()) throw IllegalStateException("no_local_db")
                        val tmp = SQLiteDatabase.openOrCreateDatabase(dbFile, oldPassword, null, null, null)
                        try {
                            tmp.rawQuery("SELECT count(*) FROM sqlite_master", null).use { }
                            val cp = checkpointWal(tmp)
                            if (!cp.isComplete) {
                                throw IllegalStateException("migration_checkpoint_busy")
                            }
                        } finally {
                            try { tmp.close() } catch (_: Exception) {}
                        }
                    }

                    override fun verifyBackupWithOldKey(backupFile: File) {
                        verifySnapshotWithKey(backupFile, oldPassword, requireAppSchema = false)
                    }

                    override fun rekeyToNewDek(dbFile: File) {
                        if (!dbFile.exists()) throw IllegalStateException("no_local_db")
                        val tmp = SQLiteDatabase.openOrCreateDatabase(dbFile, oldPassword, null, null, null)
                        try {
                            tmp.rawExecSQL("PRAGMA rekey = \"$newRawKey\";")
                        } finally {
                            try { tmp.close() } catch (_: Exception) {}
                        }
                    }

                    override fun verifyDbWithNewKey(dbFile: File) {
                        verifySnapshotWithKey(dbFile, newRawKey, requireAppSchema = false)
                    }
                }

                MigrationCoordinator.runMigration(
                    dbFile = dbFile,
                    backupFile = backupFile,
                    journalFile = journalFile,
                    targetSalt = targetSalt,
                    targetWrapPw = targetWrapPw,
                    targetKdf = targetKdf,
                    signer = MigrationJournal.KeystoreHmacSigner,
                    metadata = androidMetadataStore(context),
                    dbOps = ops,
                )

                val opened = opener.openWithRawKey(dbFile, newRawKey)
                unlockedDek = copy
                dbHandle = opened
                authGeneration++
            }
        } catch (e: Exception) {
            zero(copy)
            throw e
        }
    }

    /** Menjalankan pemulihan migrasi tertunda saat startup tanpa membuka DB. */
    fun recoverPendingMigrationIfNeeded(context: Context): MigrationCoordinator.RecoveryOutcome =
        sessionLock.withLock {
            val dbFile = context.getDatabasePath(DB_NAME)
            val backupFile = File(dbFile.parentFile, MigrationJournal.BACKUP_FILE_NAME)
            val journalFile = File(context.filesDir, MigrationJournal.JOURNAL_FILE_NAME)
            MigrationCoordinator.recoverPendingMigration(
                dbFile = dbFile,
                backupFile = backupFile,
                journalFile = journalFile,
                signer = MigrationJournal.KeystoreHmacSigner,
                metadata = androidMetadataStore(context),
            )
        }

    private fun androidRestoreMetadataStore(context: Context): RestoreCoordinator.MetadataStore {
        val prefs = context.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE)
        return object : RestoreCoordinator.MetadataStore {
            override fun readSnapshot(): RestoreCoordinator.VaultMetadataSnapshot =
                RestoreCoordinator.VaultMetadataSnapshot(
                    salt = prefs.getString("vault.salt", "").orEmpty(),
                    wrapPw = prefs.getString("vault.wrapPw", "").orEmpty(),
                    kdf = prefs.getString("vault.kdf", "").orEmpty(),
                    wrapBio = prefs.getString("vault.wrapBio", "").orEmpty(),
                    setupDone = prefs.getString("vault.setupDone", "").orEmpty(),
                    migratedV2 = prefs.getString("vault.migratedV2", "").orEmpty(),
                )

            override fun commitTargetMetadata(salt: String, wrapPw: String, kdf: String): Boolean =
                prefs.edit()
                    .putString("vault.salt", salt)
                    .putString("vault.wrapPw", wrapPw)
                    .putString("vault.kdf", kdf)
                    .putString("vault.setupDone", "1")
                    .putString("vault.migratedV2", "1")
                    .remove("vault.wrapBio")
                    .commit()

            override fun restoreMetadataSnapshot(snapshot: RestoreCoordinator.VaultMetadataSnapshot): Boolean {
                val ed = prefs.edit()
                if (snapshot.salt.isNotEmpty()) ed.putString("vault.salt", snapshot.salt) else ed.remove("vault.salt")
                if (snapshot.wrapPw.isNotEmpty()) ed.putString("vault.wrapPw", snapshot.wrapPw) else ed.remove("vault.wrapPw")
                if (snapshot.kdf.isNotEmpty()) ed.putString("vault.kdf", snapshot.kdf) else ed.remove("vault.kdf")
                if (snapshot.wrapBio.isNotEmpty()) ed.putString("vault.wrapBio", snapshot.wrapBio) else ed.remove("vault.wrapBio")
                if (snapshot.setupDone.isNotEmpty()) ed.putString("vault.setupDone", snapshot.setupDone) else ed.remove("vault.setupDone")
                if (snapshot.migratedV2.isNotEmpty()) ed.putString("vault.migratedV2", snapshot.migratedV2) else ed.remove("vault.migratedV2")
                return ed.commit()
            }
        }
    }

    /** Menjalankan pemulihan restore tertunda saat startup tanpa membuka DB. */
    fun recoverPendingRestoreIfNeeded(context: Context): RestoreCoordinator.RecoveryOutcome =
        sessionLock.withLock {
            val dbFile = context.getDatabasePath(DB_NAME)
            val preRestore = File(dbFile.parentFile, RestoreJournal.PRE_RESTORE_FILE_NAME)
            val stagedImport = File(dbFile.parentFile, RestoreJournal.IMPORT_FILE_NAME)
            val journalFile = File(context.filesDir, RestoreJournal.JOURNAL_FILE_NAME)
            RestoreCoordinator.recoverPendingRestore(
                dbFile = dbFile,
                stagedImportFile = stagedImport,
                preRestoreFile = preRestore,
                journalFile = journalFile,
                signer = RestoreJournal.KeystoreHmacSigner,
                metadata = androidRestoreMetadataStore(context),
            )
        }

    /**
     * Membuat snapshot terverifikasi untuk backup di bawah `sessionLock`.
     * Wajib dalam keadaan UNLOCKED agar `PRAGMA wal_checkpoint(TRUNCATE)`,
     * `PRAGMA integrity_check == "ok"`, dan validasi skema dapat dijalankan.
     */
    fun createVerifiedSnapshot(context: Context, destFile: File): String = sessionLock.withLock {
        val dbFile = context.getDatabasePath(DB_NAME)
        if (!dbFile.exists()) throw IllegalStateException("no_local_db")

        val activeDb = dbHandle?.takeIf { it.isOpen }?.asSqlCipher()
            ?: throw VaultLockedException()
        val activeDek = unlockedDek ?: throw VaultLockedException()

        val cp = checkpointWal(activeDb)
        if (!cp.isComplete) {
            throw IllegalStateException("backup_checkpoint_busy")
        }
        if (!BackupVerifier.isWalSidecarClean(dbFile)) {
            throw IllegalStateException("backup_wal_not_empty")
        }

        BackupVerifier.copyFileAtomicWithSync(dbFile, destFile)
        try {
            verifySnapshotWithKey(destFile, rawKey(activeDek), requireAppSchema = true)
            if (destFile.length() < BackupVerifier.MIN_SQLITE_BYTES) {
                throw IllegalStateException("invalid_snapshot_size")
            }
            return@withLock BackupVerifier.sha256File(destFile)
        } catch (e: Exception) {
            destFile.delete()
            throw e
        }
    }

    /**
     * Mengganti `app.db` menggunakan protokol `RestoreCoordinator` (jurnal HMAC,
     * snapshot rollback DB + metadata penuh, commit sinkron + read-back).
     */
    fun replaceDatabaseWithAtomicRollback(
        context: Context,
        stagedImportFile: File,
        stagedSha256: String,
        salt: String?,
        wrapPw: String?,
        kdf: String?,
    ): Long = sessionLock.withLock {
        val dbFile = context.getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
        val preRestore = File(dbFile.parentFile, RestoreJournal.PRE_RESTORE_FILE_NAME)
        val journalFile = File(context.filesDir, RestoreJournal.JOURNAL_FILE_NAME)

        // Close active session cleanly before replacing DB
        authGeneration++
        try { dbHandle?.close() } catch (_: Exception) {}
        dbHandle = null
        zero(unlockedDek)
        unlockedDek = null

        RestoreCoordinator.executeRestore(
            dbFile = dbFile,
            stagedImportFile = stagedImportFile,
            preRestoreFile = preRestore,
            journalFile = journalFile,
            stagedSha256 = stagedSha256,
            targetSalt = salt,
            targetWrapPw = wrapPw,
            targetKdf = kdf,
            signer = RestoreJournal.KeystoreHmacSigner,
            metadata = androidRestoreMetadataStore(context),
        )
    }

    /** Jalankan operasi dengan DEK aktif tanpa menyalinnya keluar dari sesi. */
    fun <T> withUnlockedDek(block: (ByteArray) -> T): T = sessionLock.withLock {
        val dek = unlockedDek ?: throw VaultLockedException()
        if (dbHandle?.isOpen != true) throw VaultLockedException()
        block(dek)
    }

    /** Jalankan operasi DB terkoordinasi di bawah `sessionLock`. */
    fun <T> withDatabase(block: (SQLiteDatabase) -> T): T = sessionLock.withLock {
        if (unlockedDek == null) throw VaultLockedException()
        val handle = dbHandle
        if (handle == null || !handle.isOpen) throw VaultLockedException()
        val sqlDb = handle.asSqlCipher() ?: throw VaultLockedException()
        block(sqlDb)
    }

    /**
     * Jalankan validasi akhir & publikasi hasil audit HIBP secara atomik di bawah `sessionLock`.
     *
     * Urutan kunci tunggal (mencegah deadlock / lock-order inversion):
     *   `NativeVaultSession.sessionLock` -> `NativeHibp.AuditCoordinator.publishLock`
     *
     * Tidak ada I/O jaringan yang boleh dilakukan di dalam blok ini.
     * Menjamin mutasi DB (`saveEntry`, `deleteEntry`, `bulkDeleteEntries`, merge) dan
     * transisi sesi (`lock`, `unlock`, `restore`, re-key, `wipe`) tidak dapat menyisip
     * di antara validasi akhir dan publikasi persisten.
     */
    fun <T> withAuditPublication(
        block: (isUnlocked: Boolean, sessionEpoch: String, authGeneration: Long) -> T
    ): T = sessionLock.withLock {
        val unlocked = unlockedDek != null && dbHandle?.isOpen == true
        block(unlocked, sessionEpoch, authGeneration)
    }

    /** Untuk unit test JVM yang memakai `DbHandle` tiruan. */
    internal fun <T> withSessionHandle(block: (DbHandle) -> T): T = sessionLock.withLock {
        if (unlockedDek == null) throw VaultLockedException()
        val handle = dbHandle
        if (handle == null || !handle.isOpen) throw VaultLockedException()
        block(handle)
    }

    /**
     * Koordinasi Autofill native melalui satu pemilik sesi:
     *  - Jika sesi utama sudah terbuka, pakai handle aktif di bawah `sessionLock`.
     *  - Jika sesi utama terkunci, buka sementara dengan `dek`, jalankan blok,
     *    lalu tutup handle sementara dan zeroize `dek`.
     */
    fun <T> withEphemeralAutofillDb(
        context: Context,
        dek: ByteArray,
        expectedGeneration: Long? = null,
        block: (SQLiteDatabase) -> T
    ): T {
        val copy = dek.copyOf()
        return try {
            sessionLock.withLock {
                if (expectedGeneration != null && expectedGeneration != authGeneration) {
                    throw IllegalStateException("biometric_stale")
                }
                val active = dbHandle?.takeIf { it.isOpen }?.asSqlCipher()
                if (active != null && unlockedDek != null) {
                    return@withLock block(active)
                }
                val tmp = opener.openWithRawKey(context.getDatabasePath(DB_NAME), rawKey(copy))
                try {
                    val sqlDb = tmp.asSqlCipher() ?: throw VaultLockedException()
                    block(sqlDb)
                } finally {
                    tmp.close()
                }
            }
        } finally {
            zero(copy)
            zero(dek)
        }
    }

    fun flush() {
        sessionLock.withLock {
            dbHandle?.takeIf { it.isOpen }?.flushWal()
        }
    }

    fun attachRemote(context: Context, path: String, alias: String) {
        if (!alias.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$"))) {
            throw IllegalArgumentException("bad_alias")
        }
        val allowed = File(File(context.filesDir, "merge"), "remote.db").canonicalPath
        val requested = try {
            File(path).canonicalPath
        } catch (_: Exception) {
            null
        }
        if (requested != allowed) throw SecurityException("path_not_allowed")

        sessionLock.withLock {
            val dek = unlockedDek ?: throw VaultLockedException()
            val handle = dbHandle
            if (handle == null || !handle.isOpen) throw VaultLockedException()
            handle.attach(requested, alias, hex(dek))
        }
    }

    fun detachRemote(alias: String) {
        if (!alias.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$"))) {
            throw IllegalArgumentException("bad_alias")
        }
        sessionLock.withLock {
            dbHandle?.takeIf { it.isOpen }?.detach(alias)
        }
    }

    /** Hanya dipanggil saat `sessionLock` sudah dipegang. */
    private fun lockSessionLocked() {
        authGeneration++
        try {
            dbHandle?.close()
        } catch (_: Exception) {
        }
        dbHandle = null
        zero(unlockedDek)
        unlockedDek = null
    }

    /** Hapus file database beserta sidecar journal/WAL/SHM saat `sessionLock` dipegang. */
    private fun deleteDatabaseFilesLocked(db: File) {
        for (suffix in listOf("", "-journal", "-wal", "-shm")) {
            File(db.path + suffix).delete()
        }
    }

    fun lock() {
        sessionLock.withLock {
            lockSessionLocked()
        }
    }

    /**
     * Seluruh siklus wipe berjalan atomik di bawah `sessionLock` tunggal:
     * close handle -> zeroize DEK -> naikkan `authGeneration` -> hapus file DB & sidecar
     * -> hapus kunci biometrik -> bersihkan metadata vault & metadata audit.
     */
    fun wipe(context: Context) {
        sessionLock.withLock {
            lockSessionLocked()
            try {
                deleteDatabaseFilesLocked(context.getDatabasePath(DB_NAME))
            } catch (_: Exception) {
            }
            try {
                KeyStore.getInstance(KS_PROVIDER).apply { load(null) }.deleteEntry(BIO_KEY_ALIAS)
            } catch (_: Exception) {
            }
            try {
                context.getSharedPreferences("MY_SHARED_PREF", Context.MODE_PRIVATE).edit().clear().apply()
            } catch (_: Exception) {
            }
            try {
                context.getSharedPreferences("strongbox_audit_meta", Context.MODE_PRIVATE).edit().clear().apply()
            } catch (_: Exception) {
            }
        }
    }

    /** Hanya untuk pengujian JVM deterministik atas bagian kritis `wipe()` di bawah `sessionLock`. */
    internal fun wipeForTest(dbFile: File, onBeforeDelete: () -> Unit = {}, onClearMetadata: () -> Unit = {}) {
        sessionLock.withLock {
            lockSessionLocked()
            onBeforeDelete()
            deleteDatabaseFilesLocked(dbFile)
            onClearMetadata()
        }
    }

    /** Hanya untuk pengujian JVM deterministik guna memastikan thread pesaing benar-benar mengantre di `sessionLock`. */
    internal fun hasQueuedSessionLockWaiters(): Boolean = sessionLock.hasQueuedThreads()

    private fun rawKey(dek: ByteArray): String = "x'${hex(dek)}'"
    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    private fun zero(b: ByteArray?) {
        b?.let { Arrays.fill(it, 0.toByte()) }
    }
}
