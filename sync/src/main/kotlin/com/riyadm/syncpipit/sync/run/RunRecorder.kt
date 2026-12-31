package com.riyadm.syncpipit.sync.run

import com.riyadm.syncpipit.core.contract.ActivityRepository
import com.riyadm.syncpipit.core.contract.BaselineRepository
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.plan.BaseEntry
import com.riyadm.syncpipit.core.plan.Skipped
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Counts, events and baseline rows of one run, written in small batches so a killed run loses little and resumes. */
internal class RunRecorder(
    private val pair: FolderPair,
    private val activity: ActivityRepository,
    private val baseline: BaselineRepository,
    private val now: () -> Long,
) {
    private val lock = Mutex()
    private val events = ArrayList<SyncEvent>()
    private val rows = LinkedHashMap<String, BaseEntry?>()
    private var flushedAt = now()

    lateinit var run: SyncRun
        private set

    suspend fun start(run: SyncRun) {
        this.run = run.copy(id = activity.startRun(run))
    }

    /** Whether anything happened that the user would want to see in the activity list. */
    val quiet get() = events.isEmpty() && !wroteEvents
    private var wroteEvents = false

    /** Records a finished step. [row] and [forget] go to the baseline in the same batch, never before the step is done. */
    suspend fun done(
        type: EventType?, path: String, size: Long = 0, trashPath: String? = null, row: BaseEntry? = null, forget: String? = null,
        count: SyncRun.() -> SyncRun = { this },
    ) = lock.withLock {
        run = run.count()
        if (type != null) events += SyncEvent(runId = run.id, pairId = pair.id, time = now(), type = type, path = path, size = size, trashPath = trashPath)
        if (forget != null) rows[forget] = null
        if (row != null) rows[row.path] = row
        if (events.size + rows.size >= BATCH || now() - flushedAt >= INTERVAL_MS) flush()
    }

    suspend fun failed(path: String, error: SyncError, size: Long = 0) = lock.withLock {
        run = run.copy(failed = run.failed + 1)
        events += SyncEvent(runId = run.id, pairId = pair.id, time = now(), type = EventType.ERROR, path = path, size = size, error = error)
    }

    suspend fun skipped(path: String, reason: SkipReason, size: Long = 0) = skipped(1, listOf(Skipped(path, reason, size)))

    /** [count] files were left alone; only [listed] of them get a line of their own. */
    suspend fun skipped(count: Int, listed: List<Skipped>) = lock.withLock {
        run = run.copy(skipped = run.skipped + count)
        listed.forEach {
            events += SyncEvent(runId = run.id, pairId = pair.id, time = now(), type = EventType.SKIPPED, path = it.path, size = it.size, skip = it.reason)
        }
    }

    suspend fun note(type: EventType, path: String = "", error: SyncError? = null) = lock.withLock {
        events += SyncEvent(runId = run.id, pairId = pair.id, time = now(), type = type, path = path, error = error)
        Unit
    }

    /** Writes what is pending. Rows first: an event without its row is only a repeated line, the reverse is a lost record. */
    suspend fun save() = lock.withLock { flush() }

    suspend fun finish(result: RunResult, error: SyncError?): SyncRun = lock.withLock {
        run = run.copy(result = result, error = error, endedAt = now())
        writeEvents()
        activity.updateRun(run)
        run
    }

    private suspend fun flush() {
        if (rows.isNotEmpty()) {
            baseline.put(pair, rows.values.filterNotNull())
            baseline.remove(pair, rows.filterValues { it == null }.keys.toList())
            rows.clear()
        }
        writeEvents()
        activity.updateRun(run)
        flushedAt = now()
    }

    private suspend fun writeEvents() {
        if (events.isEmpty()) return
        activity.log(events.toList())
        events.clear()
        wroteEvents = true
    }

    private companion object {
        const val BATCH = 40
        const val INTERVAL_MS = 2_000L
    }
}
