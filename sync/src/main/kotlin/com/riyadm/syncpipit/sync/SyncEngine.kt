package com.riyadm.syncpipit.sync

import com.riyadm.syncpipit.core.contract.AccountRepository
import com.riyadm.syncpipit.core.contract.ActivityRepository
import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.contract.ConflictRepository
import com.riyadm.syncpipit.core.contract.PairRepository
import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.contract.RemoteStorage
import com.riyadm.syncpipit.core.contract.SettingsRepository
import com.riyadm.syncpipit.core.contract.SyncController
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.contract.TrashRepository
import com.riyadm.syncpipit.core.contract.baselineKey
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.Conflict
import com.riyadm.syncpipit.core.model.ConflictChoice
import com.riyadm.syncpipit.core.model.ConflictPolicy
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.Schedule
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.core.plan.SyncPlan
import com.riyadm.syncpipit.sync.device.Blockers
import com.riyadm.syncpipit.sync.device.WakeOnLan
import com.riyadm.syncpipit.sync.fs.StorageAccess
import com.riyadm.syncpipit.sync.run.PairRunner
import com.riyadm.syncpipit.sync.run.RunMode
import com.riyadm.syncpipit.sync.run.RunProgress
import com.riyadm.syncpipit.sync.run.RunReport
import com.riyadm.syncpipit.sync.run.RunRequest
import com.riyadm.syncpipit.sync.run.isDelete
import com.riyadm.syncpipit.sync.schedule.Ledger
import com.riyadm.syncpipit.sync.schedule.RunPlanner
import com.riyadm.syncpipit.sync.schedule.Waiting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Decides which pair syncs when, runs them one after the other, and carries out what the user decides. */
internal class SyncEngine(
    private val accounts: AccountRepository,
    private val pairs: PairRepository,
    private val activity: ActivityRepository,
    private val conflicts: ConflictRepository,
    private val trash: TrashRepository,
    private val settings: SettingsRepository,
    private val remote: RemoteStorage,
    private val runner: PairRunner,
    private val ledger: Ledger,
    private val planner: RunPlanner,
    private val platform: Platform,
    private val logs: LogExporter,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    /** Networks come and go in several steps; wait for the last one. */
    private val conditionSettleMs: Long = 2_000,
    /** How long a run may go on after its conditions stopped being met. */
    private val blockedGraceMs: Long = 15_000,
) : SyncController, AutomationTarget {
    private class Config(val settings: AppSettings, val pairs: List<FolderPair>, val accounts: Map<String, Account>)
    private class Task(val pairId: String, val run: Waiting, val mode: RunMode = RunMode.Normal, val paths: Set<String>? = null)
    private enum class Stop { BY_USER, BY_CONDITIONS, BY_SYSTEM }

    private val _state = MutableStateFlow(SyncState())
    override val state: StateFlow<SyncState> = _state.asStateFlow()
    override val conditions = platform.conditions
    private val _nextRuns = MutableStateFlow(emptyMap<String, Long>())
    override val nextRuns: StateFlow<Map<String, Long>> = _nextRuns.asStateFlow()

    /** How many things need the process right now: queued and running pairs, restores, commands that are just arriving. */
    private val _busy = MutableStateFlow(0)
    val busy: StateFlow<Int> = _busy.asStateFlow()

    /** Folders are being watched, or a pair is due and waits for a network or a charger. */
    private val _watching = MutableStateFlow(false)
    val watching: StateFlow<Boolean> = _watching.asStateFlow()

    /** How many pairs have their folder watched. */
    @Volatile
    var watchedFolders = 0
        private set

    fun pairName(id: String): String? = config?.pairs?.find { it.id == id }?.name

    @Volatile
    private var config: Config? = null
    private val ready = CompletableDeferred<Unit>()
    private val queue = ArrayDeque<Task>()
    private val work = Channel<Unit>(Channel.CONFLATED)
    private val ticks = Channel<Unit>(Channel.CONFLATED)
    private val tickLock = Mutex()
    private val pairLocks = ConcurrentHashMap<String, Mutex>()
    private val automation = Automation(settings, pairs, this)

    @Volatile
    private var running: Task? = null

    @Volatile
    private var runningPair: FolderPair? = null

    @Volatile
    private var runningJob: Job? = null

    @Volatile
    private var stop: Stop? = null
    private val shownDeletes = ConcurrentHashMap<String, Int>()
    private var bandwidth: Int? = null

    fun start() {
        scope.launch {
            guarded("Old runs not closed") { activity.closeAbandonedRuns() }
            planner.recover(settings.current())
            combine(settings.settings, pairs.pairs, accounts.accounts) { s, p, a -> Config(s, p, a.associateBy { it.id }) }.collect { new ->
                val old = config
                config = new
                if (old?.settings?.automation?.enabled != new.settings.automation.enabled) platform.automationChanged(new.settings.automation.enabled)
                stopIfEdited(new)
                ready.complete(Unit)
                ticks.trySend(Unit)
            }
        }
        scope.launch { for (tick in ticks) tick() }
        scope.launch {
            platform.conditions.collectLatest {
                delay(conditionSettleMs)
                guarded("Bandwidth limit not set") { applyBandwidth() }
                ticks.trySend(Unit)
            }
        }
        scope.launch {
            ready.await()
            for (item in work) {
                while (true) {
                    val task = next() ?: break
                    guarded("Run failed") { runTask(task) }
                }
                guarded("Upkeep failed") { upkeep() }
                ticks.trySend(Unit)
            }
        }
    }

    /** A full disk makes even the database fail. That must cost one step, not the loop that would try again later. */
    private suspend fun guarded(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            platform.warn(what, e)
        }
    }

    // --- Deciding what is due -------------------------------------------------------------------------------------

    override fun reschedule() {
        platform.refreshConditions()
        ticks.trySend(Unit)
    }

    /** Starts everything that is due and arranges to be woken for the rest. */
    suspend fun tick() = guarded("Planning failed") {
        ready.await()
        tickLock.withLock {
            val config = config ?: return@guarded
            planner.drop(config.pairs.mapTo(HashSet()) { it.id })
            val next = HashMap<String, Long>()
            val waitingFor = HashSet<Blocker>()
            for (pair in config.pairs) {
                if (isTaken(pair.id)) continue
                // Nothing to plan for where only the user can remove what is in the way.
                val possible = planner.due(pair, config.settings).map { it to blockers(pair, it.run.requested) }.filter { (_, blockers) -> blockers.all { it in Blockers.passing } }
                next[pair.id] = possible.minOfOrNull { (due, _) -> due.at } ?: continue
                val overdue = possible.filter { (due, _) -> due.at <= now() }
                if (overdue.isEmpty()) continue
                val free = overdue.firstOrNull { (_, blockers) -> blockers.isEmpty() }
                if (free != null) enqueue(Task(pair.id, free.first.run)) else {
                    overdue.forEach { (_, blockers) -> waitingFor += blockers }
                    noteMissed(pair)
                }
            }
            _nextRuns.value = next
            platform.armAlarm(next.values.filter { it > now() }.minOrNull())
            platform.waitFor(waitingFor)
            val instant = config.pairs.filter { it.instantUpload && it.method.uploads && blockers(it, false).all { b -> b in Blockers.passing } }
            platform.watch(instant, config.settings)
            watchedFolders = instant.size
            _watching.value = instant.isNotEmpty() || waitingFor.isNotEmpty()
            if (_watching.value) platform.keepAlive()
            warnAboutStalePairs(config)
        }
    }

    private suspend fun noteMissed(pair: FolderPair) {
        if (ledger.pair(pair.id).missNoted) return
        ledger.changePair(pair.id) { it.copy(missNoted = true) }
        activity.log(listOf(SyncEvent(runId = 0, pairId = pair.id, time = now(), type = EventType.RUN_SKIPPED)))
    }

    override fun blockers(pair: FolderPair): List<Blocker> = blockers(pair, requested = false)

    private fun blockers(pair: FolderPair, requested: Boolean): List<Blocker> {
        val config = config ?: return emptyList()
        val all = Blockers.of(pair, config.accounts[pair.accountId], config.settings, conditions.value, StorageAccess.isPicked(pair))
        return if (requested) all.filter { it in Blockers.forRequested } else all
    }

    /** Files of a pair with instant upload were written and are complete. */
    fun filesChanged(pairId: String, paths: Set<String>) {
        if (paths.isEmpty()) return
        keepBusy {
            val pair = pairs.get(pairId) ?: return@keepBusy
            val blockers = blockers(pair, requested = false)
            when {
                blockers.isEmpty() -> enqueue(Task(pairId, Waiting(Trigger.INSTANT, now()), paths = paths))
                blockers.all { it in Blockers.passing } -> {
                    // Later there may be more of them, so the whole pair runs then.
                    if (ledger.pair(pairId).waiting == null) planner.waitFor(pairId, Waiting(Trigger.INSTANT, now()))
                    ticks.trySend(Unit)
                }
            }
        }
    }

    /** Finds files that no watcher reported: written while the app was not running, or by a program that bypasses it. */
    suspend fun reconcile() = guarded("Comparing failed") {
        ready.await()
        val config = config ?: return@guarded
        for (pair in config.pairs.filter { it.instantUpload && it.method.uploads }) {
            if (isTaken(pair.id) || blockers(pair, requested = false).any { it !in Blockers.passing }) continue
            val changed = try {
                runner.localChanges(pair, config.settings)
            } catch (_: SyncException) {
                continue // the next scheduled run reports what is wrong with the folder
            }
            filesChanged(pair.id, changed)
        }
    }

    // --- The queue ------------------------------------------------------------------------------------------------

    private fun isTaken(pairId: String) = running?.pairId == pairId || synchronized(queue) { queue.any { it.pairId == pairId } }

    private fun enqueue(task: Task) {
        synchronized(queue) {
            val index = queue.indexOfFirst { it.pairId == task.pairId }
            if (index >= 0) {
                queue[index] = merge(queue[index], task)
            } else {
                // The running pass covers another plain request, but not files that changed since it looked.
                val covered = running?.pairId == task.pairId && running?.paths == null && stop == null && task.mode == RunMode.Normal && task.paths == null
                if (covered && task.run.trigger != Trigger.INSTANT) return
                queue += task
                _busy.update { it + 1 }
            }
            publishQueue()
        }
        platform.keepAlive()
        work.trySend(Unit)
    }

    private fun merge(a: Task, b: Task): Task {
        val run = if (a.run.requested || !b.run.requested) a.run else b.run
        val paths = if (a.paths != null && b.paths != null) a.paths + b.paths else null
        return Task(a.pairId, run, if (b.mode != RunMode.Normal) b.mode else a.mode, paths)
    }

    private fun next(): Task? = synchronized(queue) {
        queue.removeFirstOrNull()?.also {
            running = it
            stop = null
            publishQueue()
        }
    }

    private fun publishQueue() {
        val ids = queue.map { it.pairId }
        _state.update { it.copy(queued = ids) }
    }

    /** Runs [block] while the process is kept, for work that is not a queued pair. */
    private fun keepBusy(block: suspend () -> Unit) {
        _busy.update { it + 1 }
        platform.keepAlive()
        scope.launch {
            try {
                ready.await()
                guarded("Command failed", block)
            } finally {
                _busy.update { it - 1 }
            }
        }
    }

    private suspend fun <T> whileBusy(block: suspend () -> T): T {
        _busy.update { it + 1 }
        platform.keepAlive()
        try {
            ready.await()
            return block()
        } finally {
            _busy.update { it - 1 }
        }
    }

    private fun lockOf(pairId: String) = pairLocks.getOrPut(pairId) { Mutex() }

    // --- Running --------------------------------------------------------------------------------------------------

    private suspend fun runTask(asked: Task) {
        try {
            val pair = pairs.get(asked.pairId) ?: return
            val account = accounts.get(pair.accountId)
            val changed = asked.paths?.let { runner.unsynced(pair, it) }
            // The watcher also reports what sync itself has just downloaded.
            if (changed?.isEmpty() == true) return
            val task = Task(asked.pairId, asked.run, asked.mode, changed?.takeIf { it.size <= MAX_INSTANT_FILES })
            platform.refreshConditions()
            val blockers = blockers(pair, requested = false)
            if (account == null) return
            if (!task.run.requested && blockers.isNotEmpty()) {
                if (blockers.all { it in Blockers.passing }) planner.waitFor(pair.id, task.run.copy(notBefore = now()))
                return
            }
            planner.started(pair.id, task.run, full = task.paths == null)
            _state.update { SyncState(SyncPhase.SCANNING_DEVICE, pair.id, task.run.trigger, it.queued, startedAt = now()) }
            platform.awaitNetworkAccess()
            applyBandwidth()
            val request = RunRequest(pair, account, settings.current(), task.run.trigger, !conditions.value.wifi, task.mode, task.paths)
            val job = scope.launch {
                lockOf(pair.id).withLock {
                    try {
                        runner.run(request, RunProgress(_state)) { finished(task, pair, it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Not even the result could be written. Without this the pair would count as still running.
                        platform.warn("${pair.id} could not be recorded", e)
                        planner.finished(pair.id, task.run, full = task.paths == null, tryAgain = true, request.settings)
                    }
                }
            }
            runningPair = pair
            runningJob = job
            if (stop != null) job.cancel() // cancelled while it was being set up
            val guard = if (task.run.requested) null else scope.launch { stopWhenBlocked(pair, job) }
            job.join()
            guard?.cancel()
        } finally {
            runningJob = null
            runningPair = null
            synchronized(queue) {
                running = null
                _state.value = SyncState(queued = queue.map { it.pairId })
            }
            _busy.update { it - 1 }
        }
    }

    /** A run that started on Wi-Fi must not go on over mobile data. Short interruptions are left to the transfer itself. */
    private suspend fun stopWhenBlocked(pair: FolderPair, job: Job) {
        conditions.map { blockers(pair, requested = false).any { it in Blockers.passing } }.distinctUntilChanged().collectLatest { blocked ->
            if (!blocked) return@collectLatest
            delay(blockedGraceMs)
            stop = Stop.BY_CONDITIONS
            job.cancel()
        }
    }

    private fun stopIfEdited(config: Config) {
        val before = runningPair ?: return
        val after = config.pairs.find { it.id == before.id }
        if (after?.baselineKey == before.baselineKey) return
        stop = Stop.BY_USER
        runningJob?.cancel()
    }

    private suspend fun finished(task: Task, pair: FolderPair, report: RunReport) {
        val settings = settings.current()
        val full = task.paths == null
        val retry = if (stop == Stop.BY_CONDITIONS || stop == Stop.BY_SYSTEM) {
            planner.finished(pair.id, task.run, full = false, tryAgain = false, settings)
            // When the system wants the process to rest, an alarm brings it back; going on at once would only be stopped again.
            val pause = if (stop == Stop.BY_SYSTEM) SYSTEM_PAUSE_MS else 0
            task.run.copy(notBefore = now() + pause).also { planner.waitFor(pair.id, it) }
        } else {
            planner.finished(pair.id, task.run, full, report.retry && stop == null, settings)
        }
        updateAccount(pair.accountId, report)
        if (settings.automation.enabled) platform.announce(report.run)
        if (settings.loggingEnabled) logs.collect(remote)
        notify(pair, report, retry != null, settings)
    }

    private fun notify(pair: FolderPair, report: RunReport, willRetry: Boolean, settings: AppSettings) = with(platform.notifier) {
        report.newHold?.let { held(pair, it) }
        val run = report.run
        when (run.result) {
            RunResult.FAILED, RunResult.PARTIAL -> if (settings.notifications.onErrors && !willRetry) failed(run, report.problem)
            RunResult.SUCCESS -> solved(pair.id)
            else -> Unit
        }
        if (report.newConflicts > 0 && settings.notifications.onErrors) conflicts(pair, report.newConflicts)
        val changes = run.uploaded + run.downloaded + run.deletedLocal + run.deletedRemote
        if (settings.notifications.onChanges && changes > 0 && run.result != RunResult.FAILED) changed(run)
    }

    private suspend fun updateAccount(id: String, report: RunReport) {
        val account = accounts.get(id) ?: return
        val status = when (report.run.error?.kind) {
            ErrorKind.SIGN_IN_EXPIRED -> AccountStatus.SIGN_IN_REQUIRED
            ErrorKind.HOST_NOT_FOUND, ErrorKind.TIMEOUT -> AccountStatus.UNREACHABLE
            null -> if (report.run.result == RunResult.CANCELLED) account.status else AccountStatus.CONNECTED
            else -> account.status
        }
        if (status != account.status) accounts.save(account.copy(status = status))
    }

    private suspend fun applyBandwidth() {
        if (_state.value.phase == SyncPhase.IDLE) return
        val settings = config?.settings ?: return
        val limit = if (conditions.value.wifi) settings.bandwidthWifiKib else settings.bandwidthMobileKib
        if (limit == bandwidth) return
        try {
            remote.setBandwidthLimit(limit)
            bandwidth = limit
        } catch (_: SyncException) {
            bandwidth = null // tried again before the next run
        }
    }

    // --- Commands -------------------------------------------------------------------------------------------------

    override fun syncNow(pairIds: List<String>, trigger: Trigger) {
        val requested = trigger == Trigger.MANUAL || trigger == Trigger.AUTOMATION
        keepBusy {
            val ids = pairIds.ifEmpty { pairs.all().filter { it.enabled }.map { it.id } }
            ids.forEach { enqueue(Task(it, Waiting(trigger, now(), requested = requested))) }
        }
    }

    override fun cancel() {
        val dropped = synchronized(queue) {
            val all = queue.toList()
            queue.clear()
            _busy.update { it - all.size }
            publishQueue()
            if (running != null) stop = Stop.BY_USER
            all
        }
        // Otherwise the scheduler would start the same pairs again right away.
        dropped.forEach { planner.forgetRequest(it.pairId) }
        _state.update { if (it.running) it.copy(phase = SyncPhase.CANCELLING) else it }
        runningJob?.cancel()
    }

    /** Ends the current run because the system wants the process to stop; it goes on a little later. */
    fun suspendRun() {
        if (stop != null) return
        stop = Stop.BY_SYSTEM
        runningJob?.cancel()
    }

    private suspend fun accountOf(pair: FolderPair) =
        accounts.get(pair.accountId) ?: throw SyncException(ErrorKind.SIGN_IN_EXPIRED, "The account of this folder pair no longer exists")

    override suspend fun preview(pair: FolderPair): SyncPlan {
        ready.await()
        val account = accountOf(pair)
        platform.refreshConditions()
        val plan = lockOf(pair.id).withLock { runner.preview(pair, account, settings.current(), !conditions.value.wifi) }
        shownDeletes[pair.id] = plan.withheld.count { it.isDelete }
        return plan
    }

    override suspend fun approve(pairId: String) {
        val limit = shownDeletes.remove(pairId) ?: pairs.get(pairId)?.hold?.deletes
        pairs.update(pairId) { it.copy(reviewed = true, hold = null) }
        enqueue(Task(pairId, Waiting(Trigger.MANUAL, now(), requested = true), RunMode.Approved(limit)))
    }

    override suspend fun restoreMissing(pairId: String) {
        val hold = pairs.get(pairId)?.hold ?: return
        // Nothing went missing here: the other side simply has files of its own, and they stay as they are.
        if (hold.reason == HoldReason.NOT_REVIEWED) pairs.update(pairId) { it.copy(hold = null) }
        else enqueue(Task(pairId, Waiting(Trigger.MANUAL, now(), requested = true), RunMode.RestoreMissing))
    }

    override suspend fun resolve(conflict: Conflict, choice: ConflictChoice) {
        val pair = pairs.get(conflict.pairId) ?: return conflicts.remove(conflict.pairId, conflict.path)
        val request = RunRequest(
            pair.copy(conflictPolicy = ConflictPolicy.ASK), accountOf(pair), settings.current(), Trigger.MANUAL, mode = RunMode.Resolve(choice), paths = setOf(conflict.path),
        )
        var result: RunReport? = null
        whileBusy {
            lockOf(pair.id).withLock { runner.run(request, RunProgress(MutableStateFlow(SyncState()))) { result = it } }
        }
        result?.problem?.let { throw SyncException(it) }
        if (result?.retry == true) throw SyncException(ErrorKind.FILE_CHANGED, "${conflict.path} is still changing")
    }

    override suspend fun restoreFromTrash(items: List<TrashItem>) = whileBusy {
        for ((pair, group) in items.groupBy { homeOf(it) }) {
            val account = trashAccount(pair, group) ?: throw SyncException(ErrorKind.SIGN_IN_EXPIRED, "The account of these files no longer exists")
            lockOf(pair.id).withLock { runner.restore(pair, account, settings.current(), group) }
        }
        ticks.trySend(Unit)
        Unit
    }

    override suspend fun emptyTrash(items: List<TrashItem>) = whileBusy {
        for ((pair, group) in items.groupBy { homeOf(it) }) {
            val account = trashAccount(pair, group)
            // Without the account nobody can reach the files any more.
            if (account == null) trash.remove(group.map { it.id })
            else lockOf(pair.id).withLock { runner.purge(pair, account, settings.current(), group) }
        }
    }

    /** The pair as it was when [item] was put away: a changed or deleted pair must not send files to the wrong folder. */
    private suspend fun homeOf(item: TrashItem): FolderPair {
        val pair = pairs.get(item.pairId)
        if (pair != null && item.localRoot.isEmpty()) return pair
        if (pair != null && pair.localRoot == item.localRoot && pair.accountId == item.accountId && pair.remoteRoot == item.remoteRoot) return pair
        return FolderPair(item.pairId, pair?.name.orEmpty(), localRoot = item.localRoot, accountId = item.accountId, remoteRoot = item.remoteRoot)
    }

    /** Files on the device can be brought back without the account they once synced with. */
    private suspend fun trashAccount(pair: FolderPair, items: List<TrashItem>): Account? =
        accounts.get(pair.accountId) ?: Account(pair.accountId, "", "").takeIf { items.all { it.onDevice } }

    override suspend fun remotePath(pairId: String, path: String): String = runner.remotePath(pairId, path)

    override suspend fun createTestPair(accountId: String): FolderPair = whileBusy {
        val account = accounts.get(accountId) ?: throw SyncException(ErrorKind.SIGN_IN_EXPIRED, "The account no longer exists")
        val folder = File(platform.sharedStorage(), TEST_FOLDER)
        val sample = File(folder, "Hello from this device.txt")
        if (!folder.isDirectory && !folder.mkdirs()) throw SyncException(ErrorKind.LOCAL_NOT_WRITABLE, folder.path)
        if (!sample.exists()) sample.writeText("Edit or delete this file, sync, and see the change on the other side.\n")
        remote.makeDir(RemoteRoot(account, TEST_FOLDER), "")
        pairs.all().find { it.accountId == accountId && it.localRoot == folder.path && it.remoteRoot == TEST_FOLDER } ?: run {
            val id = UUID.randomUUID().toString()
            pairs.save(FolderPair(id, TEST_FOLDER, localRoot = folder.path, accountId = accountId, remoteRoot = TEST_FOLDER, createdAt = now()))
            pairs.get(id)!!
        }
    }

    override suspend fun sendWakeOnLan(macAddress: String, broadcastAddress: String, port: Int) = WakeOnLan.send(macAddress, broadcastAddress, port)

    override suspend fun exportLog(redactPaths: Boolean): File = logs.export(redactPaths, settings.current(), pairs.all(), accounts.accounts.first(), conditions.value, activity, remote)

    override suspend fun automate(command: AutomationCommand): String {
        ready.await()
        return automation.handle(command)
    }

    // --- Upkeep ---------------------------------------------------------------------------------------------------

    /** Once a day, after a run: old history and expired trash. */
    private suspend fun upkeep() {
        if (now() - ledger.state.lastUpkeep in 0 until UPKEEP_EVERY_MS) return
        val settings = settings.current()
        ledger.change { it.copy(lastUpkeep = now()) }
        if (settings.historyDays > 0) activity.prune(now() - settings.historyDays * DAY_MS)
        if (settings.safety.trashDays <= 0) return // kept until the user empties it
        try {
            emptyTrash(trash.olderThan(now() - settings.safety.trashDays * DAY_MS))
        } catch (e: CancellationException) {
            throw e
        } catch (_: SyncException) {
            // Offline, perhaps. The items stay listed and are tried again tomorrow.
        }
    }

    /** The failure nobody notices is the one where nothing happens at all. */
    private suspend fun warnAboutStalePairs(config: Config) {
        val days = config.settings.notifications.staleDays
        if (days <= 0 || !config.settings.autosync) return
        val limit = days * DAY_MS
        val successes = activity.lastSuccessPerPair().first()
        for (pair in config.pairs) {
            val options = pair.options ?: config.settings.syncOptions
            val automatic = (pair.schedule ?: config.settings.schedule) != Schedule.Manual || pair.instantUpload
            if (!pair.enabled || !options.autosync || !automatic || pair.hold != null) continue
            val since = successes[pair.id] ?: pair.createdAt
            val told = ledger.pair(pair.id).staleNotified
            if (since <= 0 || now() - since < limit || now() - told < limit) continue
            ledger.changePair(pair.id) { it.copy(staleNotified = now()) }
            platform.notifier.stale(pair, ((now() - since) / DAY_MS).toInt())
        }
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val UPKEEP_EVERY_MS = 20 * 3_600_000L
        const val SYSTEM_PAUSE_MS = 60_000L
        const val MAX_INSTANT_FILES = 300
        const val TEST_FOLDER = "SyncPipit test"
    }
}
