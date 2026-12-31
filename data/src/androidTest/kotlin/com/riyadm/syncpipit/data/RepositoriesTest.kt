package com.riyadm.syncpipit.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.riyadm.syncpipit.core.contract.EventFilter
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.*
import com.riyadm.syncpipit.core.plan.BaseEntry
import com.riyadm.syncpipit.data.db.SyncDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoriesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: SyncDatabase
    private val secrets = MemorySecrets()
    private lateinit var pairs: RoomPairRepository
    private lateinit var accounts: RoomAccountRepository
    private lateinit var baseline: RoomBaselineRepository
    private lateinit var activity: RoomActivityRepository

    private val account = Account("a", "smb", "NAS")
    private val pair = FolderPair("p", "Docs", localRoot = "/sdcard/Docs", accountId = "a", remoteRoot = "Docs", reviewed = true)

    @Before fun open() = runBlocking {
        context.deleteDatabase(NAME)
        db = Room.databaseBuilder(context, SyncDatabase::class.java, NAME).build()
        pairs = RoomPairRepository(db, secrets)
        accounts = RoomAccountRepository(db, pairs)
        baseline = RoomBaselineRepository(db)
        activity = RoomActivityRepository(db) { 5_000 }
        accounts.save(account)
        pairs.save(pair)
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(NAME)
    }

    @Test fun baselineKeepsEveryField() = runBlocking {
        val rows = listOf(
            BaseEntry("a/b.txt", false, 1, 2, 3, 4, "2026/b.txt", 5, true),
            BaseEntry("a", true),
            BaseEntry("ü/😀.jpg", false, 9, remoteTime = null),
        )
        baseline.put(pair, rows)
        assertEquals(rows.associateBy { it.path }, baseline.load("p"))
        baseline.put(pair, listOf(rows[0].copy(localSize = 77)))
        assertEquals(77, baseline.load("p").getValue("a/b.txt").localSize)
        baseline.remove(pair, listOf("a", "not there"))
        assertEquals(setOf("a/b.txt", "ü/😀.jpg"), baseline.load("p").keys)
    }

    @Test fun baselineIsFastEnoughForLargePairs() = runBlocking {
        val rows = List(100_000) { BaseEntry("Folder ${it % 500}/Some photo with a name $it.jpg", false, it.toLong(), it.toLong(), it.toLong(), it.toLong(), syncedAt = 1) }
        baseline.put(pair, rows)
        val start = System.nanoTime()
        assertEquals(rows.size, baseline.load("p").size)
        val ms = (System.nanoTime() - start) / 1_000_000
        android.util.Log.i("RepositoriesTest", "100000 rows loaded in $ms ms")
        assertTrue("took $ms ms", ms < 4_000)
        baseline.remove(pair, rows.map { it.path })
        assertTrue(baseline.load("p").isEmpty())
    }

    @Test fun changingWhatAPairPointsAtClearsWhatWasKnown() = runBlocking {
        val changes = listOf<(FolderPair) -> FolderPair>(
            { it.copy(localRoot = "/sdcard/Other") }, { it.copy(remoteRoot = "Other") }, { it.copy(encryption = PairEncryption()) },
            { it.copy(dateFolderTemplate = "{yyyy}") }, { it.copy(method = SyncMethod.UPLOAD_ONLY) },
        )
        for (change in changes) {
            pairs.delete("p")
            pairs.save(pair.copy(hold = PairHold(HoldReason.MASS_DELETE)))
            baseline.put(pair, listOf(BaseEntry("x", false)))
            baseline.setCursor(pair, "c")
            pairs.save(change(pair))
            assertTrue(baseline.load("p").isEmpty())
            assertNull(baseline.cursor("p"))
            assertFalse(pairs.get("p")!!.reviewed)
            assertNull(pairs.get("p")!!.hold)
        }
    }

    @Test fun harmlessChangesKeepTheBaseline() = runBlocking {
        baseline.put(pair, listOf(BaseEntry("x", false)))
        pairs.save(pair.copy(name = "New name", enabled = false, excludePatterns = listOf("*.tmp")))
        pairs.update("p") { it.copy(hold = PairHold(HoldReason.MASS_DELETE, 3)) }
        assertEquals(1, baseline.load("p").size)
        assertTrue(pairs.get("p")!!.reviewed)
        assertEquals(3, pairs.get("p")!!.hold!!.deletes)
    }

    @Test fun switchingToAMethodThatRemovesFilesNeedsANewReview() = runBlocking {
        pairs.save(pair.copy(method = SyncMethod.UPLOAD_ONLY))
        pairs.update("p") { it.copy(reviewed = true) }
        baseline.put(pairs.get("p")!!, listOf(BaseEntry("x", false)))
        pairs.update("p") { it.copy(method = SyncMethod.UPLOAD_MIRROR) }
        assertFalse(pairs.get("p")!!.reviewed)
        assertEquals("same direction", 1, baseline.load("p").size)
    }

    @Test fun aRunCannotWriteForAPairThatWasChangedOrDeleted() = runBlocking {
        val asTheRunSawIt = pair
        pairs.save(pair.copy(remoteRoot = "Other"))
        expectCancelled { baseline.put(asTheRunSawIt, listOf(BaseEntry("x", false))) }
        expectCancelled { baseline.setCursor(asTheRunSawIt, "c") }
        pairs.delete("p")
        expectCancelled { baseline.put(pair, listOf(BaseEntry("x", false))) }
        assertTrue(baseline.load("p").isEmpty())
    }

    @Test fun startingOverForgetsEverythingButTheFolders() = runBlocking {
        pairs.update("p") { it.copy(hold = PairHold(HoldReason.MASS_DELETE)) }
        baseline.put(pair, listOf(BaseEntry("x", false)))
        baseline.setCursor(pair, "c")
        pairs.startOver("p")
        val after = pairs.get("p")!!
        assertEquals(pair.copy(reviewed = false, generation = 1), after)
        assertTrue(baseline.load("p").isEmpty())
        assertNull(baseline.cursor("p"))
        // A run that is still busy with the old server must not claim that anything is on the new one.
        expectCancelled { baseline.put(pair, listOf(BaseEntry("x", false))) }
        baseline.put(after, listOf(BaseEntry("x", false)))
        pairs.startOver("p")
        assertTrue(baseline.load("p").isEmpty())
    }

    @Test fun deletingAnAccountRemovesItsPairsAndTheirSecrets() = runBlocking {
        secrets.put(SecretStore.pairPassword("p"), "pw")
        baseline.put(pair, listOf(BaseEntry("x", false)))
        RoomConflictRepository(db).put(Conflict(pairId = "p", path = "x", localSize = 1, localTime = 1, remoteSize = 1, remoteTime = 1, detectedAt = 1))
        accounts.delete("a")
        assertNull(pairs.get("p"))
        assertTrue(baseline.load("p").isEmpty())
        assertTrue(RoomConflictRepository(db).conflicts.first().isEmpty())
        assertNull(secrets.get(SecretStore.pairPassword("p")))
    }

    @Test fun orderSurvivesSavingAnOlderCopy() = runBlocking {
        pairs.save(pair.copy(id = "q", name = "Second"))
        assertEquals(listOf("p", "q"), pairs.all().map { it.id })
        pairs.reorder(listOf("q", "p"))
        pairs.save(pair.copy(name = "Edited"))
        assertEquals(listOf("q", "p"), pairs.pairs.first().map { it.id })
    }

    @Test fun eventFilters() = runBlocking {
        activity.log(
            listOf(
                SyncEvent(runId = 1, pairId = "p", time = 1, type = EventType.UPLOAD, path = "100%_done.txt", size = 4),
                SyncEvent(runId = 1, pairId = "p", time = 2, type = EventType.SKIPPED, path = "big.zip", skip = SkipReason.TOO_LARGE),
                SyncEvent(runId = 2, pairId = "q", time = 3, type = EventType.ERROR, path = "1000 done.txt", error = SyncError(ErrorKind.TIMEOUT, "slow")),
            ),
        )
        suspend fun paths(filter: EventFilter) = activity.events(filter, 10).first().map { it.path }
        assertEquals(listOf("1000 done.txt", "big.zip", "100%_done.txt"), paths(EventFilter()))
        assertEquals(listOf("big.zip", "100%_done.txt"), paths(EventFilter(pairId = "p")))
        assertEquals(listOf("1000 done.txt"), paths(EventFilter(runId = 2)))
        assertEquals(listOf("100%_done.txt"), paths(EventFilter(types = setOf(EventType.UPLOAD))))
        assertEquals(listOf("1000 done.txt", "100%_done.txt"), paths(EventFilter(hideSkipped = true)))
        assertEquals("wildcards are literal", listOf("100%_done.txt"), paths(EventFilter(query = "0%_d")))
        assertEquals(SyncError(ErrorKind.TIMEOUT, "slow"), activity.events(EventFilter(pairId = "q"), 1).first().single().error)
    }

    @Test fun statusSurvivesClearingTheHistory() = runBlocking {
        fun run(result: RunResult, at: Long) = SyncRun(0, "p", "Docs", Trigger.SCHEDULE, at, at + 1, result)
        activity.startRun(run(RunResult.SUCCESS, 10))
        activity.startRun(run(RunResult.SUCCESS, 20))
        activity.startRun(run(RunResult.FAILED, 30))
        activity.startRun(run(RunResult.FAILED, 40))
        activity.log(listOf(SyncEvent(runId = 1, pairId = "p", time = 10, type = EventType.INFO)))
        activity.prune(1_000)
        assertEquals(listOf(40L, 20L), activity.runs().first().map { it.startedAt })
        activity.clear()
        assertEquals(21L, activity.lastSuccessPerPair().first()["p"])
        assertEquals(RunResult.FAILED, activity.lastRunPerPair().first()["p"]!!.result)
        assertTrue(activity.events(EventFilter(), 10).first().isEmpty())
    }

    @Test fun abandonedRunsAreClosed() = runBlocking {
        val id = activity.startRun(SyncRun(0, "p", "Docs", Trigger.MANUAL, 10))
        activity.closeAbandonedRuns()
        val run = activity.runs("p").first().single { it.id == id }
        assertEquals(RunResult.FAILED, run.result)
        assertEquals(5_000L, run.endedAt)
        assertNotNull(run.error)
    }

    @Test fun conflictsAreUniquePerPath() = runBlocking {
        val repo = RoomConflictRepository(db)
        val conflict = Conflict(pairId = "p", path = "x", localSize = 1, localTime = 1, remoteSize = 1, remoteTime = 1, detectedAt = 1)
        repo.put(conflict)
        repo.put(conflict.copy(localSize = 2))
        assertEquals(2L, repo.conflicts.first().single().localSize)
        repo.remove("p", "x")
        assertTrue(repo.conflicts.first().isEmpty())
    }

    @Test fun trashExpiry() = runBlocking {
        val repo = RoomTrashRepository(db)
        listOf(10L, 20L, 30L).forEach { repo.add(TrashItem(pairId = "p", onDevice = true, originalPath = "$it", trashPath = "t/$it", size = 1, removedAt = it, replaced = false)) }
        assertEquals(listOf("10", "20"), repo.olderThan(30).map { it.originalPath })
        repo.remove(repo.olderThan(30).map { it.id })
        assertEquals(listOf("30"), repo.items.first().map { it.originalPath })
    }

    private suspend fun expectCancelled(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: SyncException) {
            assertEquals(ErrorKind.CANCELLED, e.error.kind)
            return
        }
        fail("The write was accepted")
    }

    private companion object {
        const val NAME = "repositories-test.db"
    }
}

class MemorySecrets : SecretStore {
    private val map = mutableMapOf<String, String>()
    override suspend fun get(key: String) = map[key]
    override suspend fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    override suspend fun setPin(pin: String?) = Unit
    override suspend fun checkPin(pin: String) = false
    override suspend fun hasPin() = false
}
