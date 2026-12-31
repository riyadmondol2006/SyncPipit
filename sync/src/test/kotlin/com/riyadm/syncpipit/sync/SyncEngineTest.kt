package com.riyadm.syncpipit.sync

import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.contract.DeviceConditions
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.model.*
import com.riyadm.syncpipit.sync.fs.PathFs
import com.riyadm.syncpipit.sync.run.PairRunner
import com.riyadm.syncpipit.sync.run.RunnerDeps
import com.riyadm.syncpipit.sync.schedule.Ledger
import com.riyadm.syncpipit.sync.schedule.RunPlanner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

class SyncEngineTest {
    @get:Rule val temp = TemporaryFolder()

    private inner class FakePlatform : Platform {
        override val conditions = MutableStateFlow(DeviceConditions(online = true, wifi = true, metered = false, charging = true, storageAccess = true))
        @Volatile var alarm: Long? = null
        @Volatile var waiting = emptySet<Blocker>()
        @Volatile var watched = emptyList<String>()
        @Volatile var automation = false
        val announced = CopyOnWriteArrayList<SyncRun>()
        val told = CopyOnWriteArrayList<String>()
        val warned = CopyOnWriteArrayList<String>()
        override fun refreshConditions() = Unit
        override suspend fun awaitNetworkAccess() = Unit
        override fun keepAlive() = Unit
        override fun armAlarm(at: Long?) { alarm = at }
        override fun waitFor(blockers: Set<Blocker>) { waiting = blockers.toSet() }
        override fun watch(pairs: List<FolderPair>, settings: AppSettings) { watched = pairs.map { it.id } }
        override fun automationChanged(enabled: Boolean) { automation = enabled }
        override fun announce(run: SyncRun) { announced += run }
        override fun warn(what: String, error: Exception) { warned += what }
        override fun sharedStorage(): File = temp.root
        override val notifier = object : Notifier {
            override fun held(pair: FolderPair, hold: PairHold) { told += "held ${pair.id} ${hold.deletes}" }
            override fun conflicts(pair: FolderPair, count: Int) { told += "conflicts $count" }
            override fun changed(run: SyncRun) { told += "changed ${run.uploaded}" }
            override fun failed(run: SyncRun, problem: SyncError?) { told += "failed ${problem?.kind}" }
            override fun solved(pairId: String) = Unit
            override fun stale(pair: FolderPair, days: Int) { told += "stale ${pair.id} $days" }
        }
    }

    private lateinit var remote: FakeRemote
    private lateinit var device: File
    private lateinit var pairs: FakePairs
    private lateinit var baseline: FakeBaseline
    private lateinit var platform: FakePlatform
    private lateinit var engine: SyncEngine
    private val accounts = FakeAccounts(Account("a", "nas", "NAS"))
    private val activity = FakeActivity()
    private val conflicts = FakeConflicts()
    private val trash = FakeTrash()
    private val settings = FakeSettings(AppSettings(schedule = Schedule.Every(60), retryWaitMinutes = 5, retryMax = 2))
    @Volatile private var saved: String? = null
    @Volatile private var life = 0
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var now = 1_800_000_000_000L

    @Before fun setUp() {
        device = temp.newFolder("device")
        remote = FakeRemote(temp.newFolder("remote"))
        pairs = FakePairs(FolderPair("p", "Docs", localRoot = device.path, accountId = "a", remoteRoot = "r", createdAt = now))
        baseline = FakeBaseline(pairs)
        platform = FakePlatform()
    }

    @After fun tearDown() = scope.cancel()

    private fun startEngine() {
        val runner = PairRunner(RunnerDeps(remote, pairs, baseline, activity, conflicts, trash, { PathFs(File(it.localRoot)) { now } }, now = { now }, zone = { ZoneOffset.UTC }))
        val process = life
        val ledger = Ledger({ saved }, { if (life == process) saved = it })
        engine = SyncEngine(
            accounts, pairs, activity, conflicts, trash, settings, remote, runner, ledger, RunPlanner(ledger, { now }, { ZoneOffset.UTC }), platform,
            LogExporter(temp.newFolder(), temp.newFolder(), { "test" }) { now }, scope, { now }, conditionSettleMs = 20, blockedGraceMs = 50,
        )
        engine.start()
    }

    /** The process dies: everything in memory is gone, and nothing it was about to write reaches the disk. */
    private fun restart() {
        life++
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        startEngine()
    }

    private fun write(path: String, text: String = path) = File(device, path).apply { parentFile!!.mkdirs(); writeText(text); setLastModified(1_700_000_000_000L) }

    private fun until(what: String, check: () -> Boolean) = runBlocking {
        try {
            withTimeout(10_000) { while (!check()) delay(5) }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Never happened: $what. Runs: ${activity.runs.value}, told: ${platform.told}, alarm in ${platform.alarm?.minus(now)}")
        }
    }

    private fun runs(count: Int) = until("$count runs") { activity.runs.value.count { it.result != RunResult.RUNNING } == count && engine.busy.value == 0 && platform.alarm != null }

    /** Long enough for a tick that would wrongly start something. */
    private fun nothingHappens(runs: Int) {
        Thread.sleep(150)
        assertEquals(runs, activity.runs.value.size)
    }

    // --- Schedule -------------------------------------------------------------------------------------------------

    @Test fun `a new pair runs at once and then by schedule`() {
        startEngine()
        runs(1)
        assertEquals(now + HOUR, platform.alarm)
        assertEquals(mapOf("p" to now + HOUR), engine.nextRuns.value)
        now += HOUR - 1
        engine.reschedule()
        nothingHappens(1)
        now += 1
        engine.reschedule()
        runs(2)
        assertEquals(Trigger.SCHEDULE, activity.runs.value.last().trigger)
    }

    @Test fun `a missed run starts when the conditions are met, not before`() {
        platform.conditions.update { it.copy(wifi = false) }
        startEngine()
        until("waiting") { platform.waiting == setOf(Blocker.WAITING_FOR_WIFI) }
        nothingHappens(0)
        assertTrue(engine.watching.value)
        assertEquals("noted once", 1, activity.events.count { it.type == EventType.RUN_SKIPPED })
        platform.conditions.update { it.copy(batteryPercent = 71) }
        platform.conditions.update { it.copy(wifi = true) }
        runs(1)
        until("no longer waiting") { platform.waiting.isEmpty() && !engine.watching.value }
        assertEquals(1, activity.events.count { it.type == EventType.RUN_SKIPPED })
    }

    @Test fun `a weekly time entered late is not overdue`() {
        // 2027-01-15 08:00 UTC, a Friday
        pairs.pairs.value = listOf(pairs.pairs.value.single().copy(schedule = Schedule.Weekly((1..7).toSet(), listOf(6 * 60, 20 * 60))))
        startEngine()
        until("alarm") { platform.alarm == now + 12 * HOUR }
        nothingHappens(0)
        now += 12 * HOUR + 1
        engine.reschedule()
        runs(1)
        assertEquals("tomorrow at six", 10 * HOUR - 1, platform.alarm!! - now)
    }

    @Test fun `switched off means off`() {
        settings.settings.update { it.copy(autosync = false) }
        startEngine()
        nothingHappens(0)
        assertTrue(engine.nextRuns.value.isEmpty())
        engine.syncNow()
        until("the manual run") { activity.runs.value.singleOrNull()?.result == RunResult.SUCCESS }
    }

    // --- Retry ----------------------------------------------------------------------------------------------------

    @Test fun `temporary failures are retried a limited number of times and reported once`() {
        remote.before = { op, _ -> if (op == "list") throw SyncException(ErrorKind.TIMEOUT, "slow") }
        startEngine()
        runs(1)
        assertEquals(5 * MINUTE, platform.alarm!! - now)
        assertTrue(platform.told.isEmpty())
        repeat(2) {
            now = platform.alarm!!
            engine.reschedule()
            runs(2 + it)
            assertEquals(Trigger.RETRY, activity.runs.value.last().trigger)
        }
        assertEquals("back to the schedule", HOUR, platform.alarm!! - now)
        assertEquals(listOf("failed TIMEOUT"), platform.told)
        assertEquals(AccountStatus.UNREACHABLE, accounts.accounts.value.single().status)
        remote.before = { _, _ -> }
        now = platform.alarm!!
        engine.reschedule()
        runs(4)
        until("connected again") { accounts.accounts.value.single().status == AccountStatus.CONNECTED }
    }

    @Test fun `an expired sign-in stops the pair until the user reconnects`() {
        remote.before = { _, _ -> throw SyncException(ErrorKind.SIGN_IN_EXPIRED, "401") }
        startEngine()
        until("failed") { platform.told == listOf("failed SIGN_IN_EXPIRED") }
        until("status") { accounts.accounts.value.single().status == AccountStatus.SIGN_IN_REQUIRED }
        now += DAY
        engine.reschedule()
        nothingHappens(1)
        assertEquals(listOf(Blocker.SIGN_IN_REQUIRED), engine.blockers(pairs.pairs.value.single()))
    }

    @Test fun `automation and never mean no retry`() {
        settings.settings.update { it.copy(autosync = false) }
        remote.before = { op, _ -> if (op == "list") throw SyncException(ErrorKind.TIMEOUT, "slow") }
        startEngine()
        engine.syncNow(listOf("p"), Trigger.AUTOMATION)
        until("run") { platform.told.size == 1 }
        nothingHappens(1)
        assertNull(platform.alarm)
        settings.settings.update { it.copy(retry = RetryMode.AUTOSYNC_ONLY) }
        engine.syncNow(listOf("p"))
        until("run") { platform.told.size == 2 }
        nothingHappens(2)
        assertNull(platform.alarm)
        settings.settings.update { it.copy(retry = RetryMode.ALWAYS) }
        engine.syncNow(listOf("p"))
        until("a retry for the manual run, even with autosync off") { platform.alarm == now + 5 * MINUTE }
    }

    @Test fun `a full disk costs one run, not the engine`() {
        write("a.txt")
        activity.broken = true
        startEngine()
        until("tried") { platform.warned.isNotEmpty() && engine.busy.value == 0 && platform.alarm == now + 5 * MINUTE }
        activity.broken = false
        now = platform.alarm!!
        engine.reschedule()
        until("uploaded") { remote.file("a.txt").exists() && engine.busy.value == 0 }
        assertEquals(RunResult.SUCCESS, activity.runs.value.last().result)
    }

    @Test fun `a disk that is full when the app starts does not end the app`() {
        write("a.txt")
        val crashes = CopyOnWriteArrayList<Throwable>()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> crashes += e })
        activity.broken = true
        startEngine()
        until("tried") { crashes.isNotEmpty() || platform.alarm == now + 5 * MINUTE }
        assertTrue(crashes.toString(), crashes.isEmpty())
        // Alarms and jobs call in directly.
        platform.conditions.update { it.copy(wifi = false, metered = true) }
        now = platform.alarm!!
        runBlocking { engine.tick(); engine.reconcile() }
        activity.broken = false
        platform.conditions.update { it.copy(wifi = true, metered = false) }
        until("uploaded") { remote.file("a.txt").exists() && engine.busy.value == 0 }
        assertTrue(crashes.isEmpty())
    }

    // --- Stopping -------------------------------------------------------------------------------------------------

    private fun block(op: String): CompletableDeferred<Unit> {
        val reached = CompletableDeferred<Unit>()
        remote.before = { o, _ -> if (o == op) { reached.complete(Unit); awaitCancellation() } }
        return reached
    }

    @Test fun `cancel stops the run and does not start it again`() {
        write("a.txt")
        val reached = block("upload")
        startEngine()
        runBlocking { withTimeout(10_000) { reached.await() } }
        assertEquals("p", engine.state.value.pairId)
        engine.cancel()
        runs(1)
        assertEquals(RunResult.CANCELLED, activity.runs.value.single().result)
        assertEquals(SyncPhase.IDLE, engine.state.value.phase)
        assertEquals(HOUR, platform.alarm!! - now)
        nothingHappens(1)
    }

    @Test fun `losing Wi-Fi pauses an automatic run and Wi-Fi resumes it`() {
        write("a.txt")
        val reached = block("upload")
        startEngine()
        runBlocking { withTimeout(10_000) { reached.await() } }
        platform.conditions.update { it.copy(wifi = false) }
        until("paused") { activity.runs.value.single().result == RunResult.CANCELLED && platform.waiting.isNotEmpty() }
        remote.before = { _, _ -> }
        platform.conditions.update { it.copy(wifi = true) }
        runs(2)
        assertTrue(remote.file("a.txt").exists())
    }

    @Test fun `a run the system interrupts goes on a minute later`() {
        settings.settings.update { it.copy(autosync = false) }
        write("a.txt")
        val reached = block("upload")
        startEngine()
        engine.syncNow(listOf("p"))
        runBlocking { withTimeout(10_000) { reached.await() } }
        engine.suspendRun()
        until("alarm") { platform.alarm == now + MINUTE }
        nothingHappens(1)
        remote.before = { _, _ -> }
        now += MINUTE
        engine.reschedule()
        until("uploaded") { remote.file("a.txt").exists() }
    }

    @Test fun `a manual run ignores the network rules`() {
        settings.settings.update { it.copy(autosync = false) }
        platform.conditions.update { it.copy(wifi = false, charging = false, batteryPercent = 5) }
        write("a.txt")
        startEngine()
        engine.syncNow(listOf("p"))
        until("uploaded") { remote.file("a.txt").exists() }
    }

    @Test fun `deleting the pair ends its run`() {
        write("a.txt")
        val reached = block("upload")
        startEngine()
        runBlocking { withTimeout(10_000) { reached.await(); pairs.delete("p") } }
        until("stopped") { engine.busy.value == 0 && !engine.state.value.running }
        assertTrue(baseline.rows.isEmpty())
    }

    // --- Restarts -------------------------------------------------------------------------------------------------

    @Test fun `a killed run is picked up again, but not for ever`() {
        write("a.txt")
        block("upload")
        startEngine()
        repeat(3) { round ->
            until("run ${round + 1} is transferring") { activity.runs.value.size == round + 1 && engine.state.value.phase == SyncPhase.TRANSFERRING }
            restart()
        }
        nothingHappens(3)
        until("back to the schedule") { platform.alarm == now + HOUR }
    }

    @Test fun `an open retry survives a restart`() {
        remote.before = { op, _ -> if (op == "list") throw SyncException(ErrorKind.TIMEOUT, "slow") }
        startEngine()
        runs(1)
        platform.alarm = null
        restart()
        until("armed again") { platform.alarm == now + 5 * MINUTE }
        nothingHappens(1)
    }

    // --- Instant upload -------------------------------------------------------------------------------------------

    @Test fun `written files are uploaded without a full run and do not delay it`() {
        pairs.pairs.value = listOf(pairs.pairs.value.single().copy(instantUpload = true))
        write("old.txt")
        startEngine()
        runs(1)
        until("watched") { platform.watched == listOf("p") && engine.watching.value }
        now += 10 * MINUTE
        write("new.txt")
        remote.calls.clear()
        engine.filesChanged("p", setOf("new.txt"))
        runs(2)
        assertTrue(remote.file("new.txt").exists())
        assertFalse(remote.calls.any { it.startsWith("list") })
        assertEquals(50 * MINUTE, platform.alarm!! - now)
    }

    @Test fun `files that sync downloaded itself are not new`() {
        pairs.pairs.value = listOf(pairs.pairs.value.single().copy(instantUpload = true))
        File(remote.dir, "theirs.txt").writeText("x")
        startEngine()
        runs(1)
        assertTrue(File(device, "theirs.txt").exists())
        remote.calls.clear()
        engine.filesChanged("p", setOf("theirs.txt", "gone.txt"))
        nothingHappens(1)
        assertTrue(remote.calls.isEmpty())
    }

    @Test fun `files written on mobile data go out on Wi-Fi`() {
        pairs.pairs.value = listOf(pairs.pairs.value.single().copy(instantUpload = true))
        startEngine()
        runs(1)
        platform.conditions.update { it.copy(wifi = false) }
        write("new.txt")
        engine.filesChanged("p", setOf("new.txt"))
        until("waiting") { platform.waiting.isNotEmpty() }
        nothingHappens(1)
        platform.conditions.update { it.copy(wifi = true) }
        until("uploaded") { remote.file("new.txt").exists() }
    }

    @Test fun `files nobody reported are found by comparing`() {
        pairs.pairs.value = listOf(pairs.pairs.value.single().copy(instantUpload = true))
        write("old.txt")
        startEngine()
        runs(1)
        write("new.txt")
        runBlocking { engine.reconcile() }
        until("uploaded") { remote.file("new.txt").exists() }
    }

    // --- Decisions ------------------------------------------------------------------------------------------------

    private fun hold() {
        repeat(20) { write("f$it.txt") }
        startEngine()
        runs(1)
        repeat(20) { File(device, "f$it.txt").delete() }
        write("left.txt")
        now += HOUR
        engine.reschedule()
        until("held") { platform.told == listOf("held p 20") && engine.busy.value == 0 }
    }

    @Test fun `a held pair waits for the user, who can approve`() {
        hold()
        now += HOUR
        engine.reschedule()
        nothingHappens(2)
        assertEquals(listOf(Blocker.NEEDS_REVIEW), engine.blockers(pairs.pairs.value.single()))
        runBlocking { engine.approve("p") }
        until("deleted") { remote.names().toList() == listOf("left.txt") && pairs.pairs.value.single().hold == null }
    }

    @Test fun `a held pair can be restored instead`() {
        hold()
        runBlocking { engine.restoreMissing("p") }
        until("restored") { device.list()!!.count { it.endsWith(".txt") } == 21 && pairs.pairs.value.single().hold == null }
        assertEquals(21, remote.names().size)
    }

    @Test fun `conflicts are resolved while the caller waits`() {
        pairs.pairs.value = listOf(pairs.pairs.value.single().copy(conflictPolicy = ConflictPolicy.ASK))
        write("a.txt", "device")
        File(remote.dir, "a.txt").writeText("remote")
        startEngine()
        until("reported") { platform.told == listOf("conflicts 1") }
        runBlocking { engine.resolve(conflicts.conflicts.value.single(), ConflictChoice.KEEP_REMOTE) }
        assertEquals("remote", File(device, "a.txt").readText())
        assertTrue(conflicts.conflicts.value.isEmpty())
    }

    @Test fun `the test pair is created once`() = runBlocking {
        settings.settings.update { it.copy(autosync = false) }
        startEngine()
        val pair = engine.createTestPair("a")
        assertEquals(pair, engine.createTestPair("a"))
        assertTrue(File(pair.localRoot).list()!!.isNotEmpty())
    }

    // --- Upkeep and automation ------------------------------------------------------------------------------------

    @Test fun `expired trash is emptied`() {
        write("a.txt")
        startEngine()
        runs(1)
        remote.file("a.txt").delete()
        now += HOUR
        engine.reschedule()
        runs(2)
        assertEquals(1, trash.items.value.size)
        now += 31 * DAY
        engine.reschedule()
        until("emptied") { trash.items.value.isEmpty() && !File(device, ".syncpipit-trash").exists() }
    }

    @Test fun `a pair that silently stopped is mentioned once per period`() {
        startEngine()
        runs(1)
        remote.before = { _, _ -> throw SyncException(ErrorKind.ACCESS_DENIED, "no") }
        now += 4 * DAY
        engine.reschedule()
        until("told") { "stale p 4" in platform.told }
        engine.reschedule()
        now += DAY
        engine.reschedule()
        nothingHappens(3)
        assertEquals(1, platform.told.count { it.startsWith("stale") })
    }

    @Test fun `automation needs the secret and announces results`() = runBlocking {
        settings.settings.update { it.copy(autosync = false, automation = AutomationSettings(true, "s3cret")) }
        pairs.pairs.value = listOf(pairs.pairs.value.single().copy(enabled = false))
        startEngine()
        assertEquals("refused", engine.automate(AutomationCommand("syncNow", "wrong", "Docs")))
        assertEquals("refused", engine.automate(AutomationCommand("syncNow", "", "")))
        assertEquals("ok", engine.automate(AutomationCommand("syncNow", "s3cret", "do*")))
        until("announced") { platform.announced.singleOrNull()?.result == RunResult.SUCCESS }
        assertTrue(platform.automation)

        assertEquals("folderPairs is required", engine.automate(AutomationCommand("enableFolderPair", "s3cret", " , ")))
        assertEquals("ok", engine.automate(AutomationCommand("enableFolderPair", "s3cret", "Doc?")))
        assertTrue(pairs.pairs.value.single().enabled)
        assertEquals("ok", engine.automate(AutomationCommand("disableAutosync", "s3cret", "docs")))
        assertFalse(pairs.pairs.value.single().options!!.autosync)
        assertEquals("ok", engine.automate(AutomationCommand("enableAutosync", "s3cret", "")))
        assertTrue(settings.settings.value.autosync)
        assertEquals("no folder pair with this name", engine.automate(AutomationCommand("syncNow", "s3cret", "Music")))
        assertEquals("unknown action", engine.automate(AutomationCommand("format", "s3cret", "")))

        settings.settings.update { it.copy(automation = AutomationSettings(true, "")) }
        assertEquals("an empty secret opens nothing", "refused", engine.automate(AutomationCommand("syncNow", "", "")))
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}
