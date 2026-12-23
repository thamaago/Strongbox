package com.strongbox.vault

import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class NativeHibpTest {

    // SHA-1("password") = 5BAA61E4C9B93F3F0682250B6CF8331B7EE68FD8
    private val pwHash = "5BAA61E4C9B93F3F0682250B6CF8331B7EE68FD8"
    private val pwPrefix = pwHash.substring(0, 5)
    private val pwSuffix = pwHash.substring(5)

    private class FakeDbHandle : NativeVaultSession.DbHandle {
        @Volatile
        private var open = true
        override val isOpen: Boolean get() = open
        override fun close() { open = false }
        override fun flushWal() {}
        override fun attach(path: String, alias: String, keyHex: String) {}
        override fun detach(alias: String) {}
        override fun asSqlCipher(): SQLiteDatabase? = null
    }

    private lateinit var tempDbFile: File
    private lateinit var originalEpoch: String

    @Before
    fun setUp() {
        originalEpoch = NativeVaultSession.currentSessionEpoch()
        tempDbFile = File.createTempFile("strongbox-hibp-sync-test", ".db")
        NativeVaultSession.setOpenerForTest(object : NativeVaultSession.DbOpener {
            override fun openWithRawKey(dbFile: File, rawKey: String): NativeVaultSession.DbHandle = FakeDbHandle()
            override fun openWithPassphraseAndRekey(
                dbFile: File,
                oldPassword: String,
                newRawKey: String
            ): NativeVaultSession.DbHandle = FakeDbHandle()
        })
        NativeVaultSession.lock()
    }

    @After
    fun tearDown() {
        NativeVaultSession.lock()
        NativeVaultSession.setOpenerForTest(null)
        NativeVaultSession.rotateSessionEpochForTest(originalEpoch)
        tempDbFile.delete()
    }

    @Test
    fun sha1PrefixAndSuffixMatchesKnownVector() {
        val (prefix, suffix) = NativeHibp.sha1PrefixAndSuffix("password")
        assertEquals(pwPrefix, prefix)
        assertEquals(pwSuffix, suffix)
        assertEquals(5, prefix.length)
        assertEquals(35, suffix.length)
    }

    @Test
    fun candidateDigestDoesNotRetainPlaintextReferenceOrExposeHashes() {
        val secret = "SuperSecret!9xQ2#mZ"
        val digests = NativeHibp.prepareDigests(
            listOf(NativeSecurityAudit.AuditCandidate("e1", "Bank", "Password", secret))
        )
        assertEquals(1, digests.size)
        val d = digests[0]

        val fields = d.javaClass.declaredFields.map { it.type to it.name }
        assertFalse(fields.any { it.first == NativeSecurityAudit.AuditCandidate::class.java })
        assertFalse(fields.any { it.second == "value" || it.second == "candidate" })

        val s = d.toString()
        assertFalse(s.contains(secret))
        assertFalse(s.contains(d.prefix))
        assertFalse(s.contains(d.suffix))
    }

    @Test
    fun sendsOnlyFiveCharPrefixDeduplicatesAndDetectsBreach() {
        val sentPrefixes = mutableListOf<String>()
        val result = NativeHibp.checkCandidates(
            candidates = listOf(
                NativeSecurityAudit.AuditCandidate("e1", "Old", "Password", "password"),
                NativeSecurityAudit.AuditCandidate("e2", "Dup", "Password", "password"),
            ),
            fetcher = { prefix ->
                sentPrefixes.add(prefix)
                "00000000000000000000000000000000000:0\n$pwSuffix:42\n"
            },
            nowProvider = { 123456L },
        )

        assertEquals(listOf(pwPrefix), sentPrefixes)
        assertTrue(sentPrefixes.all { it.length == 5 })
        assertEquals(NativeHibp.STATUS_BREACHED, result.status)
        assertEquals(2, result.checkedCount)
        assertEquals(1, result.uniquePrefixCount)
        assertEquals(2, result.breachedCount)
        assertEquals(0, result.unavailableCount)
        assertEquals(42, result.breached[0].count)
        assertEquals(123456L, result.checkedAt)

        val serialized = result.toString()
        assertFalse(serialized.contains("password"))
        assertFalse(serialized.contains(pwHash))
        assertFalse(serialized.contains(pwSuffix))
        assertFalse(serialized.contains(pwPrefix))
    }

    @Test
    fun paddingCountZeroIsNotTreatedAsBreached() {
        val result = NativeHibp.checkCandidates(
            candidates = listOf(
                NativeSecurityAudit.AuditCandidate("e1", "Safe", "Password", "password"),
            ),
            fetcher = { "$pwSuffix:0\n" },
        )
        assertEquals(NativeHibp.STATUS_CLEAN, result.status)
        assertEquals(0, result.breachedCount)
        assertEquals(0, result.unavailableCount)
    }

    @Test
    fun networkFailureReturnsUnavailableNeverClean() {
        val result = NativeHibp.checkCandidates(
            candidates = listOf(
                NativeSecurityAudit.AuditCandidate("e1", "Bank", "Password", "X9!kL2#mQ8@zP4\$vR7"),
            ),
            fetcher = { null },
        )
        assertEquals(NativeHibp.STATUS_UNAVAILABLE, result.status)
        assertEquals(0, result.breachedCount)
        assertEquals(1, result.unavailableCount)
    }

    @Test
    fun mixedSuccessAndFailureWithNoBreachReturnsUnavailableNeverClean() {
        val (prefixA, _) = NativeHibp.sha1PrefixAndSuffix("Alpha!9xQ2#mZ")
        val result = NativeHibp.checkCandidates(
            candidates = listOf(
                NativeSecurityAudit.AuditCandidate("e1", "A", "Password", "Alpha!9xQ2#mZ"),
                NativeSecurityAudit.AuditCandidate("e2", "B", "Password", "Beta!4kL8@wN"),
            ),
            fetcher = { prefix ->
                if (prefix == prefixA) "00000000000000000000000000000000000:0\n" else null
            },
        )
        assertEquals(NativeHibp.STATUS_UNAVAILABLE, result.status)
        assertEquals(1, result.unavailableCount)
        assertEquals(0, result.breachedCount)
    }

    @Test
    fun passwordEditedDuringHibpDiscardsStaleResult() {
        val startRev = VaultDao.currentAuditDataRevision()
        val digests = NativeHibp.prepareDigests(
            listOf(NativeSecurityAudit.AuditCandidate("e1", "Bank", "Password", "Alpha!9xQ2#mZ"))
        )
        try {
            NativeHibp.checkPreparedDigests(
                digests = digests,
                fetcher = {
                    VaultDao.bumpAuditDataRevision()
                    "00000000000000000000000000000000000:0\n"
                },
                isDataCurrent = { VaultDao.currentAuditDataRevision() == startRev },
            )
            assertTrue("Expected StaleAuditException after password edit", false)
        } catch (_: NativeHibp.StaleAuditException) {
            // Expected.
        }
    }

    @Test
    fun entryDeletedDuringHibpDiscardsStaleResult() {
        val coord = NativeHibp.AuditCoordinator()
        val epoch = "epoch-1"
        val revBefore = VaultDao.currentAuditDataRevision()
        val token = coord.tryBeginRun(startEpoch = epoch, startGen = 1L, startDataRevision = revBefore)
        assertNotNull(token)
        try {
            VaultDao.bumpAuditDataRevision()
            var published = false
            val outcome = coord.tryPublish(
                token = token!!,
                isUnlocked = true,
                currentEpoch = epoch,
                currentGen = 1L,
                currentDataRevision = VaultDao.currentAuditDataRevision(),
                onPublish = { published = true },
            )
            assertEquals(NativeHibp.PublishOutcome.STALE_DATA, outcome)
            assertFalse(published)
        } finally {
            coord.finishRun(token!!)
        }
    }

    @Test
    fun databaseMutationBlocksDuringAtomicAuditPublication() {
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 1 }))
        val coord = NativeHibp.AuditCoordinator()
        val startEpoch = NativeVaultSession.currentSessionEpoch()
        val startGen = NativeVaultSession.currentGeneration()
        val startRev = VaultDao.currentAuditDataRevision()
        val token = coord.tryBeginRun(startEpoch, startGen, startRev)!!

        val enteredPublish = CountDownLatch(1)
        val allowPublishFinish = CountDownLatch(1)
        val mutationStarted = CountDownLatch(1)
        val mutationFinished = CountDownLatch(1)
        val published = AtomicBoolean(false)
        val outcomeRef = AtomicReference<NativeHibp.PublishOutcome>()

        val pool = Executors.newFixedThreadPool(2)
        try {
            val publishFuture = pool.submit {
                val outcome = NativeVaultSession.withAuditPublication { unlocked, epoch, gen ->
                    enteredPublish.countDown()
                    assertTrue(allowPublishFinish.await(5, TimeUnit.SECONDS))
                    coord.tryPublish(
                        token = token,
                        isUnlocked = unlocked,
                        currentEpoch = epoch,
                        currentGen = gen,
                        currentDataRevision = VaultDao.currentAuditDataRevision(),
                        onPublish = { published.set(true) },
                    )
                }
                outcomeRef.set(outcome)
                coord.finishRun(token)
            }

            assertTrue(enteredPublish.await(5, TimeUnit.SECONDS))

            val mutationFuture = pool.submit {
                mutationStarted.countDown()
                // Simulasi jalur mutasi DB yang berjalan di bawah NativeVaultSession.sessionLock.
                NativeVaultSession.withSessionHandle {
                    VaultDao.bumpAuditDataRevision()
                }
                mutationFinished.countDown()
            }

            assertTrue(mutationStarted.await(5, TimeUnit.SECONDS))
            // Selama publikasi masih memegang sessionLock, mutasi DB harus terblokir.
            assertFalse(
                "DB mutation must block while atomic audit publication holds sessionLock",
                mutationFinished.await(150, TimeUnit.MILLISECONDS),
            )

            allowPublishFinish.countDown()
            publishFuture.get(5, TimeUnit.SECONDS)
            mutationFuture.get(5, TimeUnit.SECONDS)

            assertTrue(published.get())
            assertEquals(NativeHibp.PublishOutcome.PUBLISHED, outcomeRef.get())
            assertEquals(startRev + 1, VaultDao.currentAuditDataRevision())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun lockAttemptBlocksDuringAtomicAuditPublication() {
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 2 }))
        val coord = NativeHibp.AuditCoordinator()
        val startEpoch = NativeVaultSession.currentSessionEpoch()
        val startGen = NativeVaultSession.currentGeneration()
        val startRev = VaultDao.currentAuditDataRevision()
        val token = coord.tryBeginRun(startEpoch, startGen, startRev)!!

        val enteredPublish = CountDownLatch(1)
        val allowPublishFinish = CountDownLatch(1)
        val lockStarted = CountDownLatch(1)
        val lockFinished = CountDownLatch(1)
        val published = AtomicBoolean(false)
        val outcomeRef = AtomicReference<NativeHibp.PublishOutcome>()

        val pool = Executors.newFixedThreadPool(2)
        try {
            val publishFuture = pool.submit {
                val outcome = NativeVaultSession.withAuditPublication { unlocked, epoch, gen ->
                    enteredPublish.countDown()
                    assertTrue(allowPublishFinish.await(5, TimeUnit.SECONDS))
                    coord.tryPublish(
                        token = token,
                        isUnlocked = unlocked,
                        currentEpoch = epoch,
                        currentGen = gen,
                        currentDataRevision = VaultDao.currentAuditDataRevision(),
                        onPublish = { published.set(true) },
                    )
                }
                outcomeRef.set(outcome)
                coord.finishRun(token)
            }

            assertTrue(enteredPublish.await(5, TimeUnit.SECONDS))

            val lockFuture = pool.submit {
                lockStarted.countDown()
                NativeVaultSession.lock()
                lockFinished.countDown()
            }

            assertTrue(lockStarted.await(5, TimeUnit.SECONDS))
            assertFalse(
                "lock() must block while atomic audit publication holds sessionLock",
                lockFinished.await(150, TimeUnit.MILLISECONDS),
            )

            allowPublishFinish.countDown()
            publishFuture.get(5, TimeUnit.SECONDS)
            lockFuture.get(5, TimeUnit.SECONDS)

            assertTrue(published.get())
            assertEquals(NativeHibp.PublishOutcome.PUBLISHED, outcomeRef.get())
            assertFalse(NativeVaultSession.isUnlocked())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun mutationImmediatelyBeforePublicationRejectsAtomically() {
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 3 }))
        val coord = NativeHibp.AuditCoordinator()
        val token = coord.tryBeginRun(
            NativeVaultSession.currentSessionEpoch(),
            NativeVaultSession.currentGeneration(),
            VaultDao.currentAuditDataRevision(),
        )!!
        try {
            // Mutasi commit sebelum withAuditPublication mengambil sessionLock.
            NativeVaultSession.withSessionHandle {
                VaultDao.bumpAuditDataRevision()
            }
            var published = false
            val outcome = NativeVaultSession.withAuditPublication { unlocked, epoch, gen ->
                coord.tryPublish(
                    token = token,
                    isUnlocked = unlocked,
                    currentEpoch = epoch,
                    currentGen = gen,
                    currentDataRevision = VaultDao.currentAuditDataRevision(),
                    onPublish = { published = true },
                )
            }
            assertEquals(NativeHibp.PublishOutcome.STALE_DATA, outcome)
            assertFalse(published)
        } finally {
            coord.finishRun(token)
        }
    }

    @Test
    fun sessionGenerationChangeBeforePublicationRejectsAtomically() {
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 4 }))
        val coord = NativeHibp.AuditCoordinator()
        val token = coord.tryBeginRun(
            NativeVaultSession.currentSessionEpoch(),
            NativeVaultSession.currentGeneration(),
            VaultDao.currentAuditDataRevision(),
        )!!
        try {
            NativeVaultSession.lock()
            assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 4 }))
            var published = false
            val outcome = NativeVaultSession.withAuditPublication { unlocked, epoch, gen ->
                coord.tryPublish(
                    token = token,
                    isUnlocked = unlocked,
                    currentEpoch = epoch,
                    currentGen = gen,
                    currentDataRevision = VaultDao.currentAuditDataRevision(),
                    onPublish = { published = true },
                )
            }
            assertEquals(NativeHibp.PublishOutcome.STALE_SESSION, outcome)
            assertFalse(published)
        } finally {
            coord.finishRun(token)
        }
    }

    @Test
    fun processSessionEpochChangeInvalidatesPersistedMetadataAndInFlightRun() {
        // Simulasi restart proses: authGeneration & dataRevision kembali ke 0.
        assertFalse(
            NativeHibp.isPersistedMetadataFresh(
                savedEpoch = "old-process-epoch",
                savedGen = 0L,
                savedRev = 0L,
                currentEpoch = "new-process-epoch",
                currentGen = 0L,
                currentRev = 0L,
            )
        )
        assertTrue(
            NativeHibp.isPersistedMetadataFresh(
                savedEpoch = "same-process-epoch",
                savedGen = 2L,
                savedRev = 5L,
                currentEpoch = "same-process-epoch",
                currentGen = 2L,
                currentRev = 5L,
            )
        )

        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 5 }))
        val coord = NativeHibp.AuditCoordinator()
        val token = coord.tryBeginRun(
            NativeVaultSession.currentSessionEpoch(),
            NativeVaultSession.currentGeneration(),
            VaultDao.currentAuditDataRevision(),
        )!!
        try {
            NativeVaultSession.rotateSessionEpochForTest("restarted-epoch")
            var published = false
            val outcome = NativeVaultSession.withAuditPublication { unlocked, epoch, gen ->
                coord.tryPublish(
                    token = token,
                    isUnlocked = unlocked,
                    currentEpoch = epoch,
                    currentGen = gen,
                    currentDataRevision = VaultDao.currentAuditDataRevision(),
                    onPublish = { published = true },
                )
            }
            assertEquals(NativeHibp.PublishOutcome.STALE_SESSION, outcome)
            assertFalse(published)
        } finally {
            coord.finishRun(token)
        }
    }

    @Test
    fun vaultLockedDuringHibpAbortsCleanly() {
        var unlocked = true
        try {
            NativeHibp.checkCandidates(
                candidates = listOf(
                    NativeSecurityAudit.AuditCandidate("e1", "A", "Password", "Alpha!9xQ2#mZ"),
                ),
                fetcher = {
                    unlocked = false
                    "00000000000000000000000000000000000:0\n"
                },
                isSessionValid = { unlocked },
            )
            assertTrue("Expected SessionInvalidatedException on lock", false)
        } catch (_: NativeHibp.SessionInvalidatedException) {
            // Expected.
        }
    }

    @Test
    fun twoConcurrentHibpRequestsEnforceSingleFlight() {
        val coord = NativeHibp.AuditCoordinator()
        val first = coord.tryBeginRun(startEpoch = "ep", startGen = 1L, startDataRevision = 0L)
        assertNotNull(first)
        assertTrue(coord.isRunning())

        val second = coord.tryBeginRun(startEpoch = "ep", startGen = 1L, startDataRevision = 0L)
        assertNull(second)

        coord.finishRun(first!!)
        assertFalse(coord.isRunning())

        val third = coord.tryBeginRun(startEpoch = "ep", startGen = 1L, startDataRevision = 0L)
        assertNotNull(third)
        coord.finishRun(third!!)
    }

    @Test
    fun staleRunCannotOverwriteNewerPublishedResult() {
        val coord = NativeHibp.AuditCoordinator()
        val older = coord.beginRunForTest(startEpoch = "ep", startGen = 1L, startDataRevision = 5L)
        val newer = coord.beginRunForTest(startEpoch = "ep", startGen = 1L, startDataRevision = 5L)

        var publishedTag = "none"
        val newerOutcome = coord.tryPublish(
            token = newer,
            isUnlocked = true,
            currentEpoch = "ep",
            currentGen = 1L,
            currentDataRevision = 5L,
            onPublish = { publishedTag = "newer" },
        )
        assertEquals(NativeHibp.PublishOutcome.PUBLISHED, newerOutcome)
        assertEquals("newer", publishedTag)

        val olderOutcome = coord.tryPublish(
            token = older,
            isUnlocked = true,
            currentEpoch = "ep",
            currentGen = 1L,
            currentDataRevision = 5L,
            onPublish = { publishedTag = "older" },
        )
        assertEquals(NativeHibp.PublishOutcome.STALE_RUN, olderOutcome)
        assertEquals("newer", publishedTag)
    }

    @Test
    fun emptyCandidatesReturnsCleanWithZeroRequests() {
        var calls = 0
        val result = NativeHibp.checkCandidates(
            candidates = emptyList(),
            fetcher = { calls++; null },
        )
        assertEquals(0, calls)
        assertEquals(NativeHibp.STATUS_CLEAN, result.status)
        assertEquals(0, result.checkedCount)
    }

    private fun awaitQueuedWaiter(timeoutMs: Long = 2_000L): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (NativeVaultSession.hasQueuedSessionLockWaiters()) return true
            Thread.yield()
        }
        return false
    }

    @Test
    fun wipeBlocksWhileAuditPublicationHoldsSessionLock() {
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 6 }))
        val coord = NativeHibp.AuditCoordinator()
        val token = coord.tryBeginRun(
            NativeVaultSession.currentSessionEpoch(),
            NativeVaultSession.currentGeneration(),
            VaultDao.currentAuditDataRevision(),
        )!!

        val enteredPublish = CountDownLatch(1)
        val allowPublishFinish = CountDownLatch(1)
        val wipeFinished = CountDownLatch(1)
        val published = AtomicBoolean(false)
        val outcomeRef = AtomicReference<NativeHibp.PublishOutcome>()

        val pool = Executors.newFixedThreadPool(2)
        try {
            val publishFuture = pool.submit {
                val outcome = NativeVaultSession.withAuditPublication { unlocked, epoch, gen ->
                    enteredPublish.countDown()
                    assertTrue(allowPublishFinish.await(5, TimeUnit.SECONDS))
                    coord.tryPublish(
                        token = token,
                        isUnlocked = unlocked,
                        currentEpoch = epoch,
                        currentGen = gen,
                        currentDataRevision = VaultDao.currentAuditDataRevision(),
                        onPublish = { published.set(true) },
                    )
                }
                outcomeRef.set(outcome)
                coord.finishRun(token)
            }

            assertTrue(enteredPublish.await(5, TimeUnit.SECONDS))

            val wipeFuture = pool.submit {
                NativeVaultSession.wipeForTest(tempDbFile)
                wipeFinished.countDown()
            }

            assertTrue("wipe thread must enter sessionLock wait queue", awaitQueuedWaiter())
            assertFalse(
                "wipe must remain blocked while audit publication holds sessionLock",
                wipeFinished.await(150, TimeUnit.MILLISECONDS),
            )

            allowPublishFinish.countDown()
            publishFuture.get(5, TimeUnit.SECONDS)
            wipeFuture.get(5, TimeUnit.SECONDS)

            assertTrue(published.get())
            assertEquals(NativeHibp.PublishOutcome.PUBLISHED, outcomeRef.get())
            assertFalse(tempDbFile.exists())
            assertFalse(NativeVaultSession.isUnlocked())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun auditPublicationBlocksWhileWipeHoldsSessionLock() {
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 7 }))
        val coord = NativeHibp.AuditCoordinator()
        val token = coord.tryBeginRun(
            NativeVaultSession.currentSessionEpoch(),
            NativeVaultSession.currentGeneration(),
            VaultDao.currentAuditDataRevision(),
        )!!

        val enteredWipe = CountDownLatch(1)
        val allowWipeDelete = CountDownLatch(1)
        val publishFinished = CountDownLatch(1)
        val published = AtomicBoolean(false)
        val outcomeRef = AtomicReference<NativeHibp.PublishOutcome>()

        val pool = Executors.newFixedThreadPool(2)
        try {
            val wipeFuture = pool.submit {
                NativeVaultSession.wipeForTest(
                    dbFile = tempDbFile,
                    onBeforeDelete = {
                        enteredWipe.countDown()
                        assertTrue(allowWipeDelete.await(5, TimeUnit.SECONDS))
                    },
                )
            }

            assertTrue(enteredWipe.await(5, TimeUnit.SECONDS))

            val publishFuture = pool.submit {
                val outcome = NativeVaultSession.withAuditPublication { unlocked, epoch, gen ->
                    coord.tryPublish(
                        token = token,
                        isUnlocked = unlocked,
                        currentEpoch = epoch,
                        currentGen = gen,
                        currentDataRevision = VaultDao.currentAuditDataRevision(),
                        onPublish = { published.set(true) },
                    )
                }
                outcomeRef.set(outcome)
                publishFinished.countDown()
            }

            assertTrue("publish thread must enter sessionLock wait queue", awaitQueuedWaiter())
            assertFalse(
                "audit publication must remain blocked while wipe holds sessionLock",
                publishFinished.await(150, TimeUnit.MILLISECONDS),
            )

            allowWipeDelete.countDown()
            wipeFuture.get(5, TimeUnit.SECONDS)
            publishFuture.get(5, TimeUnit.SECONDS)

            assertFalse(published.get())
            assertEquals(NativeHibp.PublishOutcome.STALE_SESSION, outcomeRef.get())
            assertFalse(tempDbFile.exists())
        } finally {
            coord.finishRun(token)
            pool.shutdownNow()
        }
    }

    @Test
    fun openCannotInterleaveBetweenWipeCloseAndFileDeletion() {
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 8 }))
        val walFile = File(tempDbFile.path + "-wal").apply { writeText("wal") }
        val shmFile = File(tempDbFile.path + "-shm").apply { writeText("shm") }
        val journalFile = File(tempDbFile.path + "-journal").apply { writeText("journal") }

        val enteredWipe = CountDownLatch(1)
        val allowWipeDelete = CountDownLatch(1)
        val openFinished = CountDownLatch(1)
        val fileExistedDuringOpen = AtomicBoolean(false)

        val pool = Executors.newFixedThreadPool(2)
        try {
            val wipeFuture = pool.submit {
                NativeVaultSession.wipeForTest(
                    dbFile = tempDbFile,
                    onBeforeDelete = {
                        enteredWipe.countDown()
                        assertTrue(allowWipeDelete.await(5, TimeUnit.SECONDS))
                    },
                )
            }

            assertTrue(enteredWipe.await(5, TimeUnit.SECONDS))

            val openFuture = pool.submit {
                NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 8 })
                fileExistedDuringOpen.set(tempDbFile.exists())
                openFinished.countDown()
            }

            assertTrue("open thread must enter sessionLock wait queue", awaitQueuedWaiter())
            assertFalse(
                "openWithDekFile must not interleave before wipe finishes deleting DB files",
                openFinished.await(150, TimeUnit.MILLISECONDS),
            )

            allowWipeDelete.countDown()
            wipeFuture.get(5, TimeUnit.SECONDS)
            openFuture.get(5, TimeUnit.SECONDS)

            assertFalse("open must only observe DB file after wipe deleted it", fileExistedDuringOpen.get())
            assertFalse(walFile.exists())
            assertFalse(shmFile.exists())
            assertFalse(journalFile.exists())
        } finally {
            walFile.delete()
            shmFile.delete()
            journalFile.delete()
            pool.shutdownNow()
        }
    }

    @Test
    fun completedWipeInvalidatesOldHibpSessionAndDeletesSidecars() {
        assertTrue(NativeVaultSession.openWithDekFile(tempDbFile, ByteArray(32) { 9 }))
        val walFile = File(tempDbFile.path + "-wal").apply { writeText("wal") }
        val shmFile = File(tempDbFile.path + "-shm").apply { writeText("shm") }
        val journalFile = File(tempDbFile.path + "-journal").apply { writeText("journal") }

        val coord = NativeHibp.AuditCoordinator()
        val token = coord.tryBeginRun(
            NativeVaultSession.currentSessionEpoch(),
            NativeVaultSession.currentGeneration(),
            VaultDao.currentAuditDataRevision(),
        )!!
        val metadataCleared = AtomicBoolean(false)

        try {
            NativeVaultSession.wipeForTest(
                dbFile = tempDbFile,
                onClearMetadata = { metadataCleared.set(true) },
            )
            assertTrue(metadataCleared.get())
            assertFalse(tempDbFile.exists())
            assertFalse(walFile.exists())
            assertFalse(shmFile.exists())
            assertFalse(journalFile.exists())
            assertFalse(NativeVaultSession.isUnlocked())

            var published = false
            val outcome = NativeVaultSession.withAuditPublication { unlocked, epoch, gen ->
                coord.tryPublish(
                    token = token,
                    isUnlocked = unlocked,
                    currentEpoch = epoch,
                    currentGen = gen,
                    currentDataRevision = VaultDao.currentAuditDataRevision(),
                    onPublish = { published = true },
                )
            }
            assertEquals(NativeHibp.PublishOutcome.STALE_SESSION, outcome)
            assertFalse(published)
        } finally {
            walFile.delete()
            shmFile.delete()
            journalFile.delete()
            coord.finishRun(token)
        }
    }
}
