package com.riyadm.syncpipit.sync.run

import com.riyadm.syncpipit.core.contract.RemoteTraits
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.contract.baselineKey
import com.riyadm.syncpipit.core.contract.remote
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.Conflict
import com.riyadm.syncpipit.core.model.ConflictChoice
import com.riyadm.syncpipit.core.model.ConflictPolicy
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.PairHold
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.model.SyncMethod
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.core.model.WakeOnLan
import com.riyadm.syncpipit.core.plan.Action
import com.riyadm.syncpipit.core.plan.BaseEntry
import com.riyadm.syncpipit.core.plan.Entry
import com.riyadm.syncpipit.core.plan.PlanRequest
import com.riyadm.syncpipit.core.plan.Skipped
import com.riyadm.syncpipit.core.plan.SyncFilter
import com.riyadm.syncpipit.core.plan.SyncPlan
import com.riyadm.syncpipit.core.plan.SyncPlanner
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.sync.fs.LocalFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Runs one pair at a time. Callers make sure that nothing else touches the same pair meanwhile. */
internal class PairRunner(private val deps: RunnerDeps) {

    /** [finished] is called exactly once, also when the run is cancelled; the cancellation is rethrown after it. */
    suspend fun run(request: RunRequest, progress: RunProgress, finished: suspend (RunReport) -> Unit) = withContext(Dispatchers.IO) {
        val recorder = RunRecorder(request.pair, deps.activity, deps.baseline, deps.now)
        recorder.start(SyncRun(0, request.pair.id, request.pair.name, request.trigger, deps.now()))
        val run = PairRun(deps, request, recorder, progress)
        try {
            var problem: SyncError? = null
            try {
                run.execute()
                recorder.save()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Also what nobody expected: trouble with one pair must not take the app and the other pairs down.
                problem = explain(e)
                saveWhatIsDone(recorder)
            }
            withContext(NonCancellable) { finished(run.finish(problem)) }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                saveWhatIsDone(recorder)
                finished(run.finish(SyncError(ErrorKind.CANCELLED)))
            }
            throw e
        }
    }

    private suspend fun saveWhatIsDone(recorder: RunRecorder) = withContext(NonCancellable) {
        try {
            recorder.save()
        } catch (_: SyncException) {
            // The pair was edited during the run, so its old rows must not be written.
        }
    }

    private fun explain(e: Exception): SyncError = when {
        e is SyncException -> e.error
        generateSequence<Throwable>(e) { it.cause }.any { it.javaClass.simpleName == "SQLiteFullException" } -> SyncError(ErrorKind.DEVICE_FULL, e.toString())
        else -> SyncError(ErrorKind.UNKNOWN, e.stackTraceToString().take(MAX_TRACE))
    }

    suspend fun remotePath(pairId: String, path: String): String = deps.baseline.load(pairId)[path]?.remotePath ?: path

    /** Those of [paths] that differ from the last sync. When the folder cannot be read all of them count, and the run reports why. */
    suspend fun unsynced(pair: FolderPair, paths: Set<String>): Set<String> = withContext(Dispatchers.IO) {
        val base = deps.baseline.load(pair.id)
        val fs = deps.openFs(pair)
        try {
            paths.filterTo(HashSet()) { path -> fs.stat(path)?.let { !it.isDir && isUnsynced(it, base[path]) } == true }
        } catch (_: SyncException) {
            paths
        }
    }

    private fun isUnsynced(e: Entry, row: BaseEntry?) = row == null || row.localSize != e.size || abs(row.localTime - e.time) > SyncPlanner.LOCAL_TIME_TOLERANCE_MS

    /** What a run would do now, and in [SyncPlan.withheld] what it would only do once the user accepts it. Changes nothing. */
    suspend fun preview(pair: FolderPair, account: Account, settings: AppSettings, onMobile: Boolean): SyncPlan = withContext(Dispatchers.IO) {
        val known = deps.pairs.get(pair.id)
        val base = if (known != null && known.baselineKey == pair.baselineKey) deps.baseline.load(pair.id) else emptyMap()
        val scan = PairScan(deps, pair, account, settings, onMobile, deps.openFs(pair))
        val traits = deps.remote.traits(scan.root)
        val (local, remote) = coroutineScope {
            val device = async { scan.device() }
            val service = async { scan.service(base, create = false) }
            device.await() to service.await()
        }
        scan.decision(local, remote, base, traits).plan(attended = false)
    }

    /** Device files that are new or changed since the last sync, without asking the service. Empty before the first full run. */
    suspend fun localChanges(pair: FolderPair, settings: AppSettings): Set<String> = withContext(Dispatchers.IO) {
        val base = deps.baseline.load(pair.id)
        if (base.isEmpty()) return@withContext emptySet()
        val filter = SyncFilter(pair, settings)
        deps.openFs(pair).scan(!pair.excludeSubfolders).filter { e ->
            !e.isDir && e.blocked == null && isUnsynced(e, base[e.path]) && !filter.isReserved(e.path) && filter.check(e.path, false) == null
        }.mapTo(HashSet()) { it.path }
    }

    suspend fun restore(pair: FolderPair, account: Account, settings: AppSettings, items: List<TrashItem>) = eachTrashItem(pair, account, settings, items) { restore(it) }
    suspend fun purge(pair: FolderPair, account: Account, settings: AppSettings, items: List<TrashItem>) = eachTrashItem(pair, account, settings, items) { purge(it) }

    /** One item that fails does not keep the others from being handled; the first problem is reported at the end. */
    private suspend fun eachTrashItem(pair: FolderPair, account: Account, settings: AppSettings, items: List<TrashItem>, block: suspend Trash.(TrashItem) -> Unit) =
        withContext(Dispatchers.IO) {
            val fs = deps.openFs(pair)
            val trash = Trash(pair, fs, deps.remote, pair.remote(account), deps.trash, settings.safety, deps.provider(account.providerId), deps.now, deps.zone())
            var problem: SyncException? = null
            for (item in items) {
                try {
                    trash.block(item)
                    fs.fileFor(item.originalPath)?.takeIf { item.onDevice }?.let { deps.mediaChanged(listOf(it)) }
                } catch (e: SyncException) {
                    if (problem == null) problem = e
                    if (e.error.kind.stopsRun) break
                }
            }
            trash.tidy(items)
            problem?.let { throw it }
        }

    private companion object {
        const val MAX_TRACE = 2_000
    }
}

/** Reads both sides of a pair. */
internal class PairScan(
    private val deps: RunnerDeps,
    private val pair: FolderPair,
    account: Account,
    private val settings: AppSettings,
    private val onMobile: Boolean,
    private val fs: LocalFs,
) {
    val root = pair.remote(account)

    suspend fun device(): List<Entry> = settle(fs.scan(!pair.excludeSubfolders))

    /** Gives files that were written a moment ago the chance to be finished, instead of leaving them for the next run. */
    private suspend fun settle(entries: List<Entry>): List<Entry> {
        val fresh = entries.filter { it.blocked == SkipReason.CHANGING }
        if (fresh.isEmpty() || fresh.size > MAX_TO_WAIT_FOR) return entries
        delay(LocalFs.SETTLE_MS)
        val settled = fresh.filter { e -> fs.stat(e.path)?.let { it.size == e.size && it.time == e.time } == true }.mapTo(HashSet()) { it.path }
        return entries.map { if (it.path in settled) it.copy(blocked = null) else it }
    }

    /** The given files as the scan would report them. */
    suspend fun device(paths: Set<String>): List<Entry> {
        val now = deps.now()
        return settle(paths.mapNotNull { fs.stat(it) }.map { if (!it.isDir && it.blocked == null && LocalFs.isSettling(it.time, now)) it.copy(blocked = SkipReason.CHANGING) else it })
    }

    suspend fun service(base: Map<String, BaseEntry>, create: Boolean): List<Entry> = try {
        deps.remote.list(root, !pair.excludeSubfolders)
    } catch (e: SyncException) {
        // Only before anything was ever synced can a missing remote folder mean "not created yet".
        if (e.error.kind != ErrorKind.REMOTE_FOLDER_MISSING || base.isNotEmpty() || !pair.method.uploads) throw e
        if (create) deps.remote.makeDir(root, "")
        emptyList()
    }

    fun decision(local: List<Entry>, remote: List<Entry>, base: Map<String, BaseEntry>, traits: RemoteTraits) = Decision(
        pair, settings, onMobile, local, remote, base, traits, fs, deps.remote, root, deps.now(), deps.zone(), deps.deviceName(), captureTimes(local, base),
    )

    private fun captureTimes(local: List<Entry>, base: Map<String, BaseEntry>): Map<String, Long> {
        if (pair.dateFolderTemplate == null || !SyncPlanner.supportsDateFolders(pair.method)) return emptyMap()
        val zone = deps.zone()
        return buildMap {
            for (e in local) {
                if (e.isDir || e.blocked != null || base[e.path]?.moved == false || RelPath.name(e.path).substringAfterLast('.').lowercase() !in PHOTO_TYPES) continue
                val time = try {
                    fs.open(e.path).use { deps.captureTime(it, zone) }
                } catch (_: SyncException) {
                    null // the upload will report what is wrong with the file
                } catch (_: IOException) {
                    null
                }
                if (time != null) put(e.path, time)
            }
        }
    }

    private companion object {
        const val MAX_TO_WAIT_FOR = 100
        val PHOTO_TYPES = setOf("jpg", "jpeg", "heic", "heif", "avif", "webp", "png", "dng", "nef", "cr2", "arw", "raf", "orf", "rw2")
    }
}

/** One pass over one pair: conditions were checked by the caller, everything from waking the server to tidying up is here. */
private class PairRun(
    private val deps: RunnerDeps,
    private val request: RunRequest,
    private val recorder: RunRecorder,
    private val progress: RunProgress,
) {
    private val pair = request.pair
    private val account = request.account
    private val settings = request.settings
    private val remote = deps.remote
    private val fs = deps.openFs(pair)
    private val scan = PairScan(deps, pair, account, settings, request.onMobile, fs)
    private val root = scan.root
    private val trash = Trash(pair, fs, remote, root, deps.trash, settings.safety, deps.provider(account.providerId), deps.now, deps.zone())
    private val attended = request.trigger == Trigger.MANUAL || request.trigger == Trigger.AUTOMATION

    private lateinit var known: ConcurrentHashMap<String, BaseEntry>
    private var tolerance = SyncPlanner.LOCAL_TIME_TOLERANCE_MS
    private var ignoresCase = false
    private var scannedAt = 0L

    private val retry = AtomicBoolean()
    private val troubleInARow = AtomicInteger()
    private val firstFailure = AtomicReference<SyncError?>()
    private val remoteFull = AtomicBoolean()
    private var newHold: PairHold? = null
    private var onHold = false
    private var newConflicts = 0
    private var started = false

    /** Paths whose copy on the other side is proven by this run, and those of them that were sent just now. */
    private val copied = ConcurrentHashMap.newKeySet<String>()
    private val uploaded = ConcurrentHashMap.newKeySet<String>()
    private val failedUploadSizes = ConcurrentHashMap.newKeySet<Long>()
    private val failedDownloadSizes = ConcurrentHashMap.newKeySet<Long>()
    private val touchedFiles = Collections.synchronizedList(ArrayList<File>())

    // --- Frame ----------------------------------------------------------------------------------------------------

    suspend fun execute() {
        fs.cleanUp()
        account.wakeOnLan?.let { wake(it) }
        progress.phase(SyncPhase.SCANNING_DEVICE)
        val base = deps.baseline.load(pair.id)
        known = ConcurrentHashMap(base)
        val traits = remote.traits(root)
        ignoresCase = traits.caseInsensitive
        tolerance = maxOf(tolerance, traits.timePrecisionMs ?: UNKNOWN_PRECISION_MS)
        scannedAt = deps.now()
        if (request.paths != null) {
            val plan = planFor(request.paths, base, traits)
            if (request.mode is RunMode.Resolve) resolve(plan, request.mode.choice, traits) else carryOut(plan)
            return
        }

        val cursor = if (account.smartChangeDetection) cursorNow() else null
        val (local, service) = coroutineScope {
            val device = async { scan.device() }
            if (cursor != null && nothingToDo(base, traits) { device.await() }) return@coroutineScope null
            val listing = async { scan.service(base, create = true) }
            launch { device.await(); progress.phase(SyncPhase.SCANNING_REMOTE) }
            device.await() to listing.await()
        } ?: return
        progress.phase(SyncPhase.COMPARING)
        val plan = choose(scan.decision(local, service, base, traits))
        if (request.mode != RunMode.RestoreMissing) updateHold(plan)
        carryOut(plan)
        dropSettledConflicts(plan)
        // Until everything is back, what is missing would count as deleted again.
        if (request.mode == RunMode.RestoreMissing && recorder.run.failed == 0 && !retry.get()) deps.pairs.update(pair.id) { it.copy(hold = null) }
        if (cursor != null && recorder.run.failed == 0 && !retry.get() && !onHold) {
            recorder.save()
            deps.baseline.setCursor(pair, CursorRecord(deps.now(), fingerprint(), cursor).encode())
        }
    }

    suspend fun finish(stoppedBy: SyncError?): RunReport {
        // The downloads went on, but the pair is not in sync until there is room again, and the user has to hear why.
        val problem = stoppedBy ?: SyncError(ErrorKind.QUOTA_FULL).takeIf { remoteFull.get() }
        if (problem == null && !fs.keepsTimes && recorder.run.downloaded > 0 && attended) {
            recorder.note(EventType.WARNING, error = SyncError(ErrorKind.UNKNOWN, "This storage does not keep modification times, so downloaded files show the time of the download"))
        }
        val cancelled = problem?.kind == ErrorKind.CANCELLED
        val result = when {
            cancelled -> RunResult.CANCELLED
            problem != null -> RunResult.FAILED
            recorder.run.failed > 0 -> RunResult.PARTIAL
            onHold -> RunResult.HELD
            else -> RunResult.SUCCESS
        }
        if (problem != null && !cancelled) recorder.note(EventType.ERROR, error = problem)
        // Unattended runs that found nothing to do would bury everything else in the activity list.
        if (cancelled) recorder.note(EventType.RUN_CANCELLED) else if (attended || !recorder.quiet) recorder.note(EventType.RUN_FINISHED)
        val run = recorder.finish(result, problem?.takeUnless { cancelled })
        fs.cleanUp()
        if (touchedFiles.isNotEmpty()) deps.mediaChanged(touchedFiles.toList())
        val again = !cancelled && (problem?.kind?.transient == true || problem == null && retry.get())
        return RunReport(run, again, newHold, newConflicts, problem ?: firstFailure.get())
    }

    private suspend fun wake(target: WakeOnLan) {
        progress.phase(SyncPhase.WAKING_SERVER)
        deps.wake(target)
        // A server that answers at all, even with an error, is awake. If it never does, the listing reports why.
        withTimeoutOrNull(target.waitSeconds.coerceIn(0, 300) * 1000L) {
            while (true) {
                val answered = withTimeoutOrNull(PROBE_MS) {
                    try {
                        remote.stat(root, "")
                        true
                    } catch (e: SyncException) {
                        e.error.kind !in setOf(ErrorKind.NO_NETWORK, ErrorKind.HOST_NOT_FOUND, ErrorKind.TIMEOUT, ErrorKind.SERVER_ERROR)
                    }
                }
                if (answered == true) break
                delay(PROBE_PAUSE_MS)
            }
        }
    }

    // --- Skipping the remote scan ---------------------------------------------------------------------------------

    private suspend fun cursorNow(): String? = try {
        remote.changeCursor(root)
    } catch (_: SyncException) {
        null // only an optimisation; if the service is in trouble the listing will say so
    }

    /** True when the service reports no change and the device side, planned against the last known state, needs nothing. */
    private suspend fun nothingToDo(base: Map<String, BaseEntry>, traits: RemoteTraits, device: suspend () -> List<Entry>): Boolean {
        if (request.mode != RunMode.Normal || pair.hold != null || base.isEmpty()) return false
        val last = CursorRecord.decode(deps.baseline.cursor(pair.id)) ?: return false
        if (last.fingerprint != fingerprint() || deps.now() - last.at !in 0 until FULL_SCAN_EVERY_MS) return false
        val changed = try {
            remote.changedSince(root, last.cursor)
        } catch (_: SyncException) {
            true
        }
        if (changed) return false
        val asBefore = base.values.filterNot { it.moved && pair.method.downloads }
            .map { Entry(it.remotePath ?: it.path, it.isDir, it.remoteSize, it.remoteTime ?: 0) }
        val plan = scan.decision(device(), asBefore, base, traits).quick()
        return plan.actions.isEmpty() && plan.compare.isEmpty() && plan.hold == null
    }

    /** Anything that decides which files count. A change means that files ignored so far may be waiting on the service. */
    private fun fingerprint(): String {
        val options = pair.options ?: settings.syncOptions
        val limits = if (request.onMobile && !options.mobileLimitsSameAsWifi) options.maxUploadMobile to options.maxDownloadMobile else options.maxUploadWifi to options.maxDownloadWifi
        val rules = listOf(pair.method, pair.excludeHidden, pair.excludeSubfolders, pair.deleteEmptyFolders, pair.includePatterns, pair.excludePatterns, pair.conflictPolicy, settings.excludePatterns, limits)
        return rules.toString().hashCode().toString(16)
    }

    // --- Planning -------------------------------------------------------------------------------------------------

    private suspend fun choose(decision: Decision): SyncPlan {
        val cautious = decision.plan(attended = false)
        return when (val mode = request.mode) {
            is RunMode.Approved -> {
                val now = cautious.withheld.count { it.isDelete }
                if (mode.deletes == null || now <= mode.deletes + settings.safety.minDeletes) decision.plan(attended = true) else cautious
            }
            RunMode.RestoreMissing -> copyBack(cautious)
            is RunMode.Resolve, RunMode.Normal -> cautious
        }
    }

    /** Turns every removal around: the file is copied from the side that still has it. Works for mirrors too. */
    private suspend fun copyBack(plan: SyncPlan): SyncPlan {
        val withheld = plan.withheld.toHashSet()
        // The planner checks the names of downloads only, and these were removals until now.
        val (possible, refused) = (plan.actions + plan.withheld).partition {
            it !is Action.DeleteRemote && it !is Action.RemoveRemoteDir || it.path.split('/').all(RelPath::isValidOnDevice)
        }
        val turned = possible.mapNotNull { action ->
            when (action) {
                is Action.DeleteRemote -> if (action.afterMove) action else Action.Download(action.path, action.entry)
                is Action.DeleteLocal -> if (action.afterMove) action else Action.Upload(action.path, action.path, action.entry)
                is Action.RemoveRemoteDir -> Action.MakeLocalDir(action.path)
                is Action.RemoveLocalDir -> Action.MakeRemoteDir(action.path)
                else -> action.takeUnless { it in withheld }
            }
        }
        // Without their rows the files count as new, so the intention survives if this run is interrupted.
        val missing = possible.filter {
            it is Action.DeleteRemote && !it.afterMove || it is Action.DeleteLocal && !it.afterMove || it is Action.RemoveRemoteDir || it is Action.RemoveLocalDir
        }.map { it.path }
        deps.baseline.remove(pair, missing)
        missing.forEach(known::remove)
        return plan.copy(actions = turned, skipped = plan.skipped + refused.map { Skipped(it.path, SkipReason.INVALID_NAME) }, hold = null, withheld = emptyList())
    }

    /** Looks only at [paths]. Same rules as a full run, but nothing that would need the whole picture: no deletes, no folders. */
    private suspend fun planFor(paths: Set<String>, base: Map<String, BaseEntry>, traits: RemoteTraits): SyncPlan {
        val local = scan.device(paths).filterNot { it.isDir }
        // Date folders need every row: another file may already use the same name on the service.
        val rows = if (pair.dateFolderTemplate != null) base else base.filterKeys { it in paths }
        val asked = HashSet<String>()
        val found = Collections.synchronizedList(ArrayList<Entry>())
        var wanted = local.map { rows[it.path]?.remotePath ?: it.path }.toSet()
        var plan: SyncPlan
        do {
            inParallel(wanted.toList(), STAT_WIDTH) { path -> remote.stat(root, path)?.let { found += it } }
            asked += wanted
            plan = scan.decision(local, found.toList(), rows, traits).plan(attended = false)
            // The name in a date folder is known only after planning, and it may be taken.
            wanted = plan.uploads.map { it.remotePath }.toSet() - asked
        } while (wanted.isNotEmpty())
        val actions = plan.actions.filter {
            it.path in paths && when (it) {
                is Action.Adopt, is Action.Upload, is Action.KeepBoth, is Action.ReportConflict -> true
                is Action.DeleteLocal -> it.afterMove
                is Action.Download -> request.mode is RunMode.Resolve
                else -> false
            }
        }
        return plan.copy(actions = actions, hold = null, withheld = emptyList())
    }

    /** Carries out what the user decided about one path. If the two sides agree again by now, the plan has nothing to report. */
    private suspend fun resolve(plan: SyncPlan, choice: ConflictChoice, traits: RemoteTraits) {
        val open = plan.actions.filterIsInstance<Action.ReportConflict>().singleOrNull()
        val path = request.paths!!.single()
        if (open == null) carryOut(plan) else {
            val decided = when (choice) {
                ConflictChoice.KEEP_DEVICE -> Action.Upload(path, open.remote.path, open.local, open.remote)
                ConflictChoice.KEEP_REMOTE -> Action.Download(path, open.remote, open.local)
                ConflictChoice.KEEP_BOTH -> Action.KeepBoth(path, nameForSecondCopy(open, traits), open.local, open.remote)
            }
            carryOut(plan.copy(actions = listOf(decided), skipped = emptyList()))
            // An upload-only pair may put the renamed file into a date folder, so it goes through the planner like any new file.
            if (decided is Action.KeepBoth && !pair.method.downloads) carryOut(planFor(setOf(decided.renamedTo), known, traits))
        }
        if (recorder.run.failed == 0 && !retry.get()) deps.conflicts.remove(pair.id, path)
    }

    /** The planner names second copies; asking it as if this were a two-way pair keeps the names the same everywhere. */
    private fun nameForSecondCopy(open: Action.ReportConflict, traits: RemoteTraits): String {
        val twoWay = pair.copy(method = SyncMethod.TWO_WAY, conflictPolicy = ConflictPolicy.KEEP_BOTH, dateFolderTemplate = null)
        val plan = SyncPlanner.plan(
            PlanRequest(
                twoWay, listOf(open.local), listOf(open.remote.copy(path = open.path)), emptyMap(), traits, settings, false, deps.now(),
                compared = mapOf(open.path to false), deviceName = deps.deviceName(), zone = deps.zone(),
            ),
        )
        return plan.actions.filterIsInstance<Action.KeepBoth>().single().renamedTo
    }

    private suspend fun updateHold(plan: SyncPlan) {
        val old = deps.pairs.get(pair.id)?.hold
        val reason = plan.hold
        if (reason == null) {
            if (old != null) deps.pairs.update(pair.id) { it.copy(hold = null) }
            return
        }
        val hold = PairHold(
            reason, deletes = plan.withheld.count { it.isDelete }, overwrites = plan.withheld.count { it is Action.Upload || it is Action.Download },
            since = old?.since ?: deps.now(),
        )
        deps.pairs.update(pair.id) { it.copy(hold = hold) }
        onHold = true
        if (old?.reason != reason) newHold = hold
    }

    // --- Carrying out the plan ------------------------------------------------------------------------------------

    private suspend fun carryOut(plan: SyncPlan) {
        if (!started && (attended || !plan.isQuiet)) recorder.note(EventType.RUN_STARTED)
        started = true
        reportSkipped(plan)
        val actions = plan.actions
        for (action in actions) when (action) {
            is Action.Adopt -> adopt(action)
            is Action.Forget -> recorder.done(null, action.path, forget = action.path).also { known.remove(action.path) }
            else -> Unit
        }
        val visible = actions.filterNot { it is Action.Adopt || it is Action.Forget || it is Action.ReportConflict }
        val both = actions.filterIsInstance<Action.KeepBoth>()
        progress.total(visible.size + both.size, plan.bytesUp + plan.bytesDown + both.sumOf { it.local.size + it.remote.size.coerceAtLeast(0) })
        progress.phase(SyncPhase.TRANSFERRING)

        val transfers = ArrayList<Action>()
        for (action in actions) when (action) {
            is Action.MakeLocalDir -> attempt(action) {
                fs.makeDir(action.path)
                recorder.done(EventType.MKDIR_LOCAL, action.path, row = remember(BaseEntry(action.path, true, syncedAt = deps.now())))
            }.also { progress.step() }
            is Action.MakeRemoteDir -> attempt(action) {
                remote.makeDir(root, action.path)
                recorder.done(EventType.MKDIR_REMOTE, action.path, row = remember(BaseEntry(action.path, true, syncedAt = deps.now())))
            }.also { progress.step() }
            // Under another case the file is there already, so an upload would gain nothing.
            is Action.MoveRemote -> if (!moveRemote(action) && !(ignoresCase && action.onlyCase)) transfers += Action.Upload(action.path, action.path, action.local) else progress.step()
            is Action.MoveLocal -> if (!moveLocal(action)) transfers += Action.Download(action.path, action.remote) else progress.step()
            is Action.KeepBoth -> transfers += keepBoth(action)
            is Action.ReportConflict -> reportConflict(action)
            is Action.Upload, is Action.Download -> transfers += action
            else -> Unit
        }
        coroutineScope {
            launch { inParallel(transfers.filterIsInstance<Action.Upload>(), if (settings.parallelUploads) WIDTH else 1, ::upload) }
            launch { inParallel(transfers.filterIsInstance<Action.Download>(), if (settings.parallelDownloads) WIDTH else 1, ::download) }
        }

        progress.phase(SyncPhase.CLEANING_UP)
        recorder.save()
        val copying = actions.filter { it is Action.Upload || it is Action.Download || it is Action.Adopt }.mapTo(HashSet()) { it.path }
        for (action in actions) when (action) {
            is Action.DeleteLocal -> if (!action.afterMove || action.path !in copying || action.path in copied) deleteLocal(action).also { progress.step() }
            is Action.DeleteRemote -> if (!action.afterMove || action.path !in copying || action.path in copied) deleteRemote(action).also { progress.step() }
            is Action.RemoveLocalDir -> removeDir(action, EventType.DELETE_LOCAL) { fs.removeEmptyDir(action.path) }
            is Action.RemoveRemoteDir -> removeDir(action, EventType.DELETE_REMOTE) {
                remote.removeDir(root, action.path)
                remote.stat(root, action.path) == null // a folder that is not empty is left alone without an error
            }
            else -> Unit
        }
    }

    /** Runs one step. A problem with one file is recorded and the run goes on; one that every file would have ends it. */
    private suspend fun attempt(action: Action, size: Long = 0, block: suspend () -> Unit): Boolean {
        var othersToo = true
        val error = try {
            block()
            troubleInARow.set(0)
            return true
        } catch (e: SkipFile) {
            retry.set(true)
            recorder.skipped(action.path, e.reason, size)
            return false
        } catch (e: NoRoom) {
            othersToo = false
            SyncError(ErrorKind.DEVICE_FULL, e.detail)
        } catch (e: SyncException) {
            e.error
        }
        if (error.kind == ErrorKind.QUOTA_FULL && action is Action.Upload) {
            // Downloads still make sense, and so do deletes, which even make room.
            othersToo = false
            remoteFull.set(true)
        }
        if (error.kind.stopsRun && othersToo) throw SyncException(error)
        if (error.kind == ErrorKind.FILE_CHANGED) {
            retry.set(true)
            recorder.skipped(action.path, SkipReason.CHANGING, size)
            return false
        }
        firstFailure.compareAndSet(null, error)
        recorder.failed(action.path, error, size)
        if (error.kind.transient) {
            retry.set(true)
            // Ten timeouts in a row are not about ten files.
            if (troubleInARow.incrementAndGet() >= MAX_TROUBLE_IN_A_ROW) throw SyncException(error)
        }
        return false
    }

    private fun remember(row: BaseEntry): BaseEntry = row.also { known[it.path] = it }

    private fun row(path: String, local: Entry, service: Entry, syncedAt: Long = deps.now()) = remember(
        BaseEntry(path, local.isDir, local.size, local.time, service.size, service.time, service.path.takeIf { it != path }, syncedAt),
    )

    private suspend fun adopt(a: Action.Adopt) {
        val old = known[a.path]
        // Only the remote time was missing: the copy is as old as before, which matters for delayed deletes.
        val since = if (old != null && old.localSize == a.local.size && abs(old.localTime - a.local.time) <= SyncPlanner.LOCAL_TIME_TOLERANCE_MS) old.syncedAt else deps.now()
        recorder.done(null, a.path, row = row(a.path, a.local, a.remote, since))
        copied += a.path
    }

    private val Action.MoveRemote.onlyCase get() = path.equals(from, ignoreCase = true)

    private suspend fun moveRemote(a: Action.MoveRemote): Boolean {
        val old = known[a.from] ?: return false
        var moved = false
        attemptMove {
            requireSource(a.path, a.local)
            if (!(ignoresCase && a.onlyCase)) requireRemote(a.path, null)
            // Size and time can agree by chance. Where the service tells more, a wrong guess becomes an ordinary upload.
            if (fs.reading(a.path) { remote.sameContent(root, a.from, it) } == false) throw SkipFile(SkipReason.CHANGING)
            remote.move(root, a.from, a.path)
            moved = true
        }
        if (!moved) return false
        recorder.done(
            EventType.MOVE_REMOTE, a.path, a.local.size, forget = a.from,
            row = remember(old.copy(path = a.path, localSize = a.local.size, localTime = a.local.time, remotePath = null, syncedAt = deps.now())),
        )
        known.remove(a.from)
        return true
    }

    private suspend fun moveLocal(a: Action.MoveLocal): Boolean {
        val old = known[a.from] ?: return false
        var moved = false
        attemptMove {
            val current = fs.stat(a.from)
            if (current == null || current.size != old.localSize || abs(current.time - old.localTime) > SyncPlanner.LOCAL_TIME_TOLERANCE_MS) throw SkipFile(SkipReason.CHANGING)
            if (fs.reading(a.from) { remote.sameContent(root, a.path, it) } == false) throw SkipFile(SkipReason.CHANGING)
            fs.move(a.from, a.path)
            moved = true
        }
        if (!moved) return false
        val now = fs.stat(a.path) ?: Entry(a.path, false, old.localSize, old.localTime)
        recorder.done(EventType.MOVE_LOCAL, a.path, a.remote.size, forget = a.from, row = row(a.path, now, a.remote))
        known.remove(a.from)
        touched(a.from)
        touched(a.path)
        return true
    }

    /** A move is only a shortcut. If it does not work out, the file is copied and the old one is removed by the next run. */
    private suspend fun attemptMove(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: SkipFile) {
        } catch (e: SyncException) {
            if (e.error.kind.stopsRun) throw e
        }
    }

    /** Renames the device copy; the two transfers that complete "keep both" run with the others. */
    private suspend fun keepBoth(a: Action.KeepBoth): List<Action> {
        val done = attempt(a, a.local.size) {
            requireSource(a.path, a.local)
            fs.move(a.path, a.renamedTo)
            newConflicts++
            known.remove(a.path)
            recorder.done(EventType.CONFLICT, a.path, a.local.size, forget = a.path) { copy(conflicts = conflicts + 1) }
            touched(a.path)
            touched(a.renamedTo)
        }
        if (!done) return emptyList()
        val renamed = fs.stat(a.renamedTo) ?: a.local.copy(path = a.renamedTo)
        return buildList {
            if (pair.method.downloads) add(Action.Download(a.path, a.remote))
            if (pair.method.downloads && pair.method.uploads) add(Action.Upload(a.renamedTo, a.renamedTo, renamed))
        }
    }

    private suspend fun reportConflict(a: Action.ReportConflict) {
        val pending = deps.conflicts.conflicts.first().find { it.pairId == pair.id && it.path == a.path }
        val same = pending != null && pending.localSize == a.local.size && pending.localTime == a.local.time && pending.remoteSize == a.remote.size && pending.remoteTime == a.remote.time
        if (same) {
            recorder.done(null, a.path) { copy(conflicts = conflicts + 1) }
            return
        }
        deps.conflicts.put(Conflict(0, pair.id, a.path, a.local.size, a.local.time, a.remote.size, a.remote.time, deps.now()))
        newConflicts++
        recorder.done(EventType.CONFLICT, a.path, a.local.size) { copy(conflicts = conflicts + 1) }
    }

    private suspend fun dropSettledConflicts(plan: SyncPlan) {
        val open = plan.actions.filterIsInstance<Action.ReportConflict>().mapTo(HashSet()) { it.path }
        deps.conflicts.conflicts.first().filter { it.pairId == pair.id && it.path !in open }.forEach { deps.conflicts.remove(pair.id, it.path) }
    }

    // --- Transfers ------------------------------------------------------------------------------------------------

    private suspend fun upload(a: Action.Upload) {
        if (remoteFull.get()) return
        val size = a.source.size
        progress.transferStarted(a.path, true, size)
        val ok = try {
            attempt(a, size) {
                requireSource(a.path, a.source)
                val current = requireRemote(a.remotePath, a.replaces)
                val kept = current?.let { trash.keepRemote(a.remotePath, it, replaced = true) }
                val sent = try {
                    // The engine verifies what arrived. A different size is not a failure in itself: SharePoint adds properties to Office files.
                    fs.reading(a.path) { file -> remote.upload(root, file, a.remotePath, isNew = current == null) { progress.transferring(a.path, true, it) } }
                } catch (e: Exception) {
                    kept?.let { trash.putBack(it) }
                    throw e
                }
                // The row describes the version that was sent. If the file changed since, the next run sees that and sends it again.
                recorder.done(EventType.UPLOAD, a.path, size, kept?.trashPath, row(a.path, a.source, sent.copy(path = a.remotePath))) { copy(uploaded = uploaded + 1, bytesUp = bytesUp + size) }
                copied += a.path
                uploaded += a.path
            }
        } finally {
            progress.transferEnded(a.path, true, size)
        }
        if (!ok && size > 0) failedUploadSizes += size
    }

    private suspend fun download(a: Action.Download) {
        val size = a.source.size
        progress.transferStarted(a.path, false, size)
        val ok = try {
            attempt(a, size) {
                requireSpace(size)
                val staged = fs.stage(a.path)
                try {
                    val got = remote.download(root, a.source.path, staged) { progress.transferring(a.path, false, it) }
                    if (got.size >= 0 && staged.length() != got.size) throw SyncException(ErrorKind.VERIFY_FAILED, "${a.path}: ${staged.length()} of ${got.size} bytes arrived")
                    // Only now, with a complete copy in hand, is the old file looked at again and moved out of the way.
                    val current = requireTarget(a.path, a.replaces)
                    val kept = current?.let { trash.keepLocal(a.path, it, replaced = true) }
                    val placed = try {
                        fs.commit(staged, a.path, a.source.time)
                    } catch (e: SyncException) {
                        kept?.let { trash.putBack(it) }
                        throw e
                    }
                    // The row names the version that was listed. Should the service have a newer one by now, the next run fetches it.
                    recorder.done(EventType.DOWNLOAD, a.path, placed.size, kept?.trashPath, row(a.path, placed, a.source)) { copy(downloaded = downloaded + 1, bytesDown = bytesDown + placed.size) }
                    copied += a.path
                    touched(a.path)
                } finally {
                    fs.discard(staged)
                }
            }
        } finally {
            progress.transferEnded(a.path, false, size)
        }
        if (!ok && size > 0) failedDownloadSizes += size
    }

    private fun requireSpace(size: Long) {
        val free = fs.freeBytes() ?: return
        if (size <= 0 || free >= size + SPACE_RESERVE) return
        val detail = "$free bytes free, $size needed"
        throw if (free < SPACE_RESERVE) SyncException(ErrorKind.DEVICE_FULL, detail) else NoRoom(detail)
    }

    /** The device file about to be read or renamed must be the one the plan was made for. */
    private fun requireSource(path: String, expected: Entry) {
        val current = fs.stat(path)
        if (current == null || current.isDir || current.size != expected.size || current.time != expected.time) throw SkipFile(SkipReason.CHANGING)
    }

    /** What is about to be replaced on the device. Null when nothing is there, also if it went away meanwhile: then nothing can be lost. */
    private fun requireTarget(path: String, expected: Entry?): Entry? {
        val current = fs.stat(path) ?: return null
        if (expected == null || current.isDir || current.size != expected.size || current.time != expected.time) throw SkipFile(SkipReason.CHANGING)
        return current
    }

    /** [requireTarget] for the service. Costs a request, so for a new file it waits until the listing is no longer fresh; the upload checks once more. */
    private suspend fun requireRemote(path: String, expected: Entry?): Entry? {
        if (expected == null && deps.now() - scannedAt < FRESH_MS) return null
        val current = remote.stat(root, path) ?: return null
        if (expected == null || current.isDir || differs(current, expected)) throw SkipFile(SkipReason.CHANGING)
        return current
    }

    private fun differs(now: Entry, planned: Entry) =
        now.size != planned.size || now.time > 0 && planned.time > 0 && abs(now.time - planned.time) > tolerance

    // --- Deletes --------------------------------------------------------------------------------------------------

    private suspend fun deleteLocal(a: Action.DeleteLocal) {
        if (!a.afterMove && a.entry.size in failedDownloadSizes) return postpone(a, a.entry.size)
        attempt(a, a.entry.size) {
            val current = fs.stat(a.path)
            var kept: TrashItem? = null
            if (current != null) {
                if (current.isDir || current.size != a.entry.size || current.time != a.entry.time) throw SkipFile(SkipReason.CHANGING)
                // "Then delete" is meant to free space, so nothing goes to the trash. The copy on the service must be there right now.
                if (a.afterMove && a.path !in uploaded) {
                    val sent = known[a.path] ?: throw SkipFile(SkipReason.CHANGING)
                    val copy = remote.stat(root, sent.remotePath ?: a.path)
                    if (copy == null || differs(copy, Entry(copy.path, false, sent.remoteSize, sent.remoteTime ?: 0))) throw SkipFile(SkipReason.CHANGING)
                }
                if (!a.afterMove) kept = trash.keepLocal(a.path, current, replaced = false)
                if (kept == null) fs.delete(a.path)
                touched(a.path)
            }
            val row = if (a.afterMove) known[a.path]?.copy(moved = true)?.let(::remember) else null
            if (row == null) known.remove(a.path)
            recorder.done(EventType.DELETE_LOCAL, a.path, a.entry.size, kept?.trashPath, row, forget = a.path.takeIf { row == null }) { copy(deletedLocal = deletedLocal + 1) }
        }
    }

    private suspend fun deleteRemote(a: Action.DeleteRemote) {
        if (!a.afterMove && a.entry.size in failedUploadSizes) return postpone(a, a.entry.size)
        attempt(a, a.entry.size) {
            val path = a.entry.path
            val current = remote.stat(root, path)
            var kept: TrashItem? = null
            if (current != null) {
                if (current.isDir || differs(current, a.entry)) throw SkipFile(SkipReason.CHANGING)
                if (a.afterMove && fs.stat(a.path) == null) throw SkipFile(SkipReason.CHANGING)
                if (!a.afterMove) kept = trash.keepRemote(path, current, replaced = false)
                if (kept == null) remote.delete(root, path)
            }
            val row = if (a.afterMove) known[a.path]?.copy(moved = true)?.let(::remember) else null
            if (row == null) known.remove(a.path)
            recorder.done(EventType.DELETE_REMOTE, a.path, a.entry.size, kept?.trashPath, row, forget = a.path.takeIf { row == null }) { copy(deletedRemote = deletedRemote + 1) }
        }
    }

    /** A copy of the same size failed in this run. It may be this very file under its new name, so the old one stays for now. */
    private suspend fun postpone(a: Action, size: Long) {
        retry.set(true)
        recorder.skipped(a.path, SkipReason.HELD, size)
    }

    private suspend fun removeDir(a: Action, type: EventType, remove: suspend () -> Boolean) {
        try {
            if (remove()) {
                known.remove(a.path)
                recorder.done(type, a.path + "/", forget = a.path)
            }
        } catch (e: SyncException) {
            // Something is still in it, for example a file that sync ignores.
            if (e.error.kind.stopsRun) throw e
        }
        progress.step()
    }

    // --- Reporting ------------------------------------------------------------------------------------------------

    private suspend fun reportSkipped(plan: SyncPlan) {
        val listed: List<Skipped> = when {
            attended -> plan.skipped
            plan.isQuiet -> emptyList()
            else -> plan.skipped.filterNot { it.reason in EXPECTED_SKIPS }
        }
        recorder.skipped(plan.skipped.size, listed.take(MAX_SKIPPED_LINES))
    }

    private fun touched(path: String) {
        fs.fileFor(path)?.let { touchedFiles += it }
        if (touchedFiles.size >= MEDIA_BATCH) {
            val batch = synchronized(touchedFiles) { touchedFiles.toList().also { touchedFiles.clear() } }
            deps.mediaChanged(batch)
        }
    }

    private companion object {
        const val WIDTH = 3
        const val STAT_WIDTH = 4
        const val MAX_TROUBLE_IN_A_ROW = 10
        const val MAX_SKIPPED_LINES = 300
        const val MEDIA_BATCH = 200
        const val FRESH_MS = 120_000L
        const val UNKNOWN_PRECISION_MS = 60_000L
        const val SPACE_RESERVE = 50L * 1024 * 1024
        const val PROBE_MS = 5_000L
        const val PROBE_PAUSE_MS = 1_000L

        /** Change reports can miss things, so once a day the service is listed regardless. */
        const val FULL_SCAN_EVERY_MS = 24 * 3_600_000L

        /** What the user asked to leave out does not need repeating after every run. */
        val EXPECTED_SKIPS = setOf(SkipReason.EXCLUDED, SkipReason.HIDDEN, SkipReason.NOT_INCLUDED, SkipReason.WAITING_TO_DELETE)
    }
}

/** What is stored as the pair's cursor: when and under which rules the last clean full run looked at the service. */
internal data class CursorRecord(val at: Long, val fingerprint: String, val cursor: String) {
    fun encode() = "$at $fingerprint $cursor"

    companion object {
        fun decode(text: String?): CursorRecord? {
            val parts = text?.split(' ', limit = 3)?.takeIf { it.size == 3 } ?: return null
            return CursorRecord(parts[0].toLongOrNull() ?: return null, parts[1], parts[2])
        }
    }
}
