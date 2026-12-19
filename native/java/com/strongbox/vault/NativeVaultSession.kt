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

    /**
     * Rekey app.db v2.0 (dari password mentah ke DEK acak baru) lalu langsung
     * membuka sesi aktif dengan DEK tersebut.
     */
    fun rekeyFromV2(context: Context, oldPassword: String, newDek: ByteArray) {
        val dbFile = context.getDatabasePath(DB_NAME)
        val copy = newDek.copyOf()
        var opened: DbHandle? = null
        try {
            sessionLock.withLock {
                opened = opener.openWithPassphraseAndRekey(dbFile, oldPassword, rawKey(copy))
                dbHandle?.close()
                zero(unlockedDek)
                unlockedDek = copy
                dbHandle = opened
                opened = null
                authGeneration++
            }
        } catch (e: Exception) {
            opened?.close()
            zero(copy)
            throw e
        }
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

    fun lock() {
        sessionLock.withLock {
            authGeneration++
            try {
                dbHandle?.close()
            } catch (_: Exception) {
            }
            dbHandle = null
            zero(unlockedDek)
            unlockedDek = null
        }
    }

    fun wipe(context: Context) {
        lock()
        try {
            val db = context.getDatabasePath(DB_NAME)
            for (suffix in listOf("", "-journal", "-wal", "-shm")) {
                File(db.path + suffix).delete()
            }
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
    }

    private fun rawKey(dek: ByteArray): String = "x'${hex(dek)}'"
    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    private fun zero(b: ByteArray?) {
        b?.let { Arrays.fill(it, 0.toByte()) }
    }
}
