package com.strongbox.vault

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Android SQLCipher instrumentation tests (membutuhkan emulator/perangkat fisik).
 * Memverifikasi perilaku enkripsi, checkpoint WAL, integrity_check, rekey,
 * dan pemulihan pada database SQLCipher nyata.
 */
@RunWith(AndroidJUnit4::class)
class SqlCipherBackupAndMigrationAndroidTest {

    @Test
    fun backupOpensWithCorrectKeyAndFailsWithWrongKey() {
        System.loadLibrary("sqlcipher")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "sqlcipher-test-${System.currentTimeMillis()}").apply { mkdirs() }
        val dbFile = File(dir, "app.db")
        val snapFile = File(dir, "app.db.snap")
        val keyHex = "x'0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20'"
        val wrongKey = "x'ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff'"

        try {
            val db = SQLiteDatabase.openOrCreateDatabase(dbFile, keyHex, null, null, null)
            VaultSchema.ensureSchema(db)
            db.execSQL("INSERT INTO groups(id,title,icon,created_at,updated_at) VALUES('g1','Test',NULL,1,1)")
            val cp = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { c ->
                c.moveToFirst()
                BackupVerifier.CheckpointResult(c.getInt(0), c.getInt(1), c.getInt(2))
            }
            assertTrue(cp.isComplete)
            db.close()

            BackupVerifier.copyFileAtomicWithSync(dbFile, snapFile)

            // Correct key reads data and passes integrity_check
            val verify = SQLiteDatabase.openOrCreateDatabase(snapFile, keyHex, null, null, null)
            val integrity = verify.rawQuery("PRAGMA integrity_check", null).use { c ->
                c.moveToFirst(); c.getString(0)
            }
            assertEquals("ok", integrity)
            val count = verify.rawQuery("SELECT COUNT(*) FROM groups", null).use { c ->
                c.moveToFirst(); c.getInt(0)
            }
            assertEquals(1, count)
            verify.close()

            // Wrong key must fail
            try {
                val bad = SQLiteDatabase.openOrCreateDatabase(snapFile, wrongKey, null, null, null)
                bad.rawQuery("SELECT count(*) FROM sqlite_master", null).use { }
                bad.close()
                fail("Expected SQLCipher failure with wrong key")
            } catch (_: Exception) {
                // expected
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rekeyPreservesDataAndReopensWithNewKey() {
        System.loadLibrary("sqlcipher")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "sqlcipher-rekey-${System.currentTimeMillis()}").apply { mkdirs() }
        val dbFile = File(dir, "app.db")
        val oldPw = "legacy-v2-password"
        val newKey = "x'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'"

        try {
            val db = SQLiteDatabase.openOrCreateDatabase(dbFile, oldPw, null, null, null)
            VaultSchema.ensureSchema(db)
            db.execSQL("INSERT INTO groups(id,title,icon,created_at,updated_at) VALUES('g2','Keep',NULL,1,1)")
            db.rawExecSQL("PRAGMA rekey = \"$newKey\";")
            db.close()

            val reopened = SQLiteDatabase.openOrCreateDatabase(dbFile, newKey, null, null, null)
            val title = reopened.rawQuery("SELECT title FROM groups WHERE id='g2'", null).use { c ->
                c.moveToFirst(); c.getString(0)
            }
            assertEquals("Keep", title)
            reopened.close()
        } finally {
            dir.deleteRecursively()
        }
    }
}
