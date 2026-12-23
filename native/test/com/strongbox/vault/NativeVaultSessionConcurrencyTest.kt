package com.strongbox.vault

import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class NativeVaultSessionConcurrencyTest {

    private class FakeDbHandle(
        private val onClose: () -> Unit
    ) : NativeVaultSession.DbHandle {
        @Volatile
        private var open = true

        override val isOpen: Boolean get() = open

        fun readOperation(): String {
            if (!open) throw IllegalStateException("use_after_close")
            return "ok"
        }

        override fun close() {
            if (open) {
                open = false
                onClose()
            }
        }

        override fun flushWal() {
            if (!open) throw IllegalStateException("flush_after_close")
        }

        override fun attach(path: String, alias: String, keyHex: String) {
            if (!open) throw IllegalStateException("attach_after_close")
        }

        override fun detach(alias: String) {
            if (!open) throw IllegalStateException("detach_after_close")
        }

        override fun asSqlCipher(): SQLiteDatabase? = null
    }

    private val openedCount = AtomicInteger(0)
    private val closedCount = AtomicInteger(0)
    private lateinit var tempDbFile: File

    @Before
    fun setUp() {
        openedCount.set(0)
        closedCount.set(0)
        tempDbFile = File.createTempFile("strongbox-session-test", ".db")
        NativeVaultSession.setOpenerForTest(object : NativeVaultSession.DbOpener {
            override fun openWithRawKey(dbFile: File, rawKey: String): NativeVaultSession.DbHandle {
                openedCount.incrementAndGet()
                return FakeDbHandle { closedCount.incrementAndGet() }
            }

            override fun openWithPassphraseAndRekey(
                dbFile: File,
                oldPassword: String,
                newRawKey: String
            ): NativeVaultSession.DbHandle {
                openedCount.incrementAndGet()
                return FakeDbHandle { closedCount.incrementAndGet() }
            }
        })
        NativeVaultSession.lock()
    }

    @After
    fun tearDown() {
        NativeVaultSession.lock()
        NativeVaultSession.setOpenerForTest(null)
        tempDbFile.delete()
    }

    @Test
    fun openAndLockLifecycleClosesHandleAndRejectsSubsequentAccess() {
        val dek = ByteArray(32) { it.toByte() }
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, dek))
        assertTrue(NativeVaultSession.isUnlocked())
        assertTrue(NativeVaultSession.isDbOpen())

        val res = NativeVaultSession.withSessionHandle { h ->
            (h as FakeDbHandle).readOperation()
        }
        assertEquals("ok", res)

        NativeVaultSession.lock()
        assertFalse(NativeVaultSession.isUnlocked())
        assertFalse(NativeVaultSession.isDbOpen())
        assertEquals(1, openedCount.get())
        assertEquals(1, closedCount.get())

        try {
            NativeVaultSession.withSessionHandle { }
            fail("Expected VaultLockedException after lock()")
        } catch (_: NativeVaultSession.VaultLockedException) {
            // expected
        }
    }

    @Test
    fun staleBiometricGenerationIsRejected() {
        val genBeforeLock = NativeVaultSession.currentGeneration()
        NativeVaultSession.lock() // increments generation

        val dek = ByteArray(32) { 0x42 }
        val opened = NativeVaultSession.openWithDekFile(tempDbFile, dek, expectedGeneration = genBeforeLock)
        assertFalse(opened)
        assertFalse(NativeVaultSession.isUnlocked())
        assertEquals(0, openedCount.get())
    }

    @Test
    fun exceptionDuringOpenLeavesSessionLocked() {
        NativeVaultSession.setOpenerForTest(object : NativeVaultSession.DbOpener {
            override fun openWithRawKey(dbFile: File, rawKey: String): NativeVaultSession.DbHandle {
                throw RuntimeException("bad_key")
            }

            override fun openWithPassphraseAndRekey(
                dbFile: File,
                oldPassword: String,
                newRawKey: String
            ): NativeVaultSession.DbHandle {
                throw RuntimeException("bad_key")
            }
        })

        val dek = ByteArray(32) { 1 }
        try {
            NativeVaultSession.openWithDekFile(tempDbFile, dek)
            fail("Expected RuntimeException")
        } catch (_: RuntimeException) {
            // expected
        }
        assertFalse(NativeVaultSession.isUnlocked())
    }

    @Test
    fun concurrentLockUnlockAndSessionReadsNeverUseClosedHandle() {
        val dek = ByteArray(32) { 7 }
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, dek))

        val pool = Executors.newFixedThreadPool(6)
        val errors = AtomicInteger(0)
        val start = CountDownLatch(1)
        val done = CountDownLatch(6)

        // 4 reader threads
        repeat(4) {
            pool.submit {
                try {
                    start.await()
                    repeat(150) {
                        try {
                            NativeVaultSession.withSessionHandle { h ->
                                (h as FakeDbHandle).readOperation()
                            }
                        } catch (_: NativeVaultSession.VaultLockedException) {
                            // acceptable when locked concurrently
                        }
                    }
                } catch (_: Throwable) {
                    errors.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }
        }

        // 2 lock/unlock mutator threads
        repeat(2) {
            pool.submit {
                try {
                    start.await()
                    repeat(40) {
                        NativeVaultSession.lock()
                        NativeVaultSession.openWithDekFile(tempDbFile, dek)
                    }
                } catch (_: Throwable) {
                    errors.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }
        }

        start.countDown()
        assertTrue(done.await(20, TimeUnit.SECONDS))
        pool.shutdownNow()
        NativeVaultSession.lock()

        assertEquals(0, errors.get())
        assertEquals(openedCount.get(), closedCount.get())
    }
}
