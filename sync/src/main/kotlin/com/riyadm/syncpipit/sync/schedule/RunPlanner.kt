package com.riyadm.syncpipit.sync.schedule

import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.RetryMode
import com.riyadm.syncpipit.core.model.Schedule
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.core.util.ScheduleCalculator
import java.time.ZoneId

/** A reason to run a pair, and when. A time at or before now means it is due. */
internal class Due(val at: Long, val run: Waiting)

/** When each pair runs next. Reads and writes only the [Ledger]. */
internal class RunPlanner(private val ledger: Ledger, private val now: () -> Long, private val zone: () -> ZoneId) {

    /** An open request first, then the schedule. They are kept apart because different conditions apply to them. */
    fun due(pair: FolderPair, settings: AppSettings): List<Due> {
        val schedule = pair.schedule ?: settings.schedule
        val now = now()
        var known = ledger.pair(pair.id)
        if (known.schedule != schedule) {
            ledger.changePair(pair.id) { it.copy(schedule = schedule, scheduleSince = now, missNoted = false) }
            known = ledger.pair(pair.id)
        }
        // A weekly time that was already over when it was entered has not been missed.
        val last = if (schedule is Schedule.Weekly) maxOf(known.lastRun ?: 0, minOf(known.scheduleSince, now)) else known.lastRun
        val planned = ScheduleCalculator.next(schedule, last, now, zone())
        return listOfNotNull(known.waiting?.let { Due(it.notBefore, it) }, planned?.let { Due(it, Waiting(Trigger.SCHEDULE, it)) })
    }

    /** [full] is false for instant runs. They say nothing about the rest of the pair, so an open request stays open. */
    fun started(pairId: String, run: Waiting, full: Boolean) = ledger.change {
        val pair = it.pairs[pairId] ?: PairLedger()
        it.copy(active = pairId, activeRun = run, pairs = it.pairs + (pairId to if (full) pair.copy(waiting = null, missNoted = false) else pair))
    }

    /** Returns the retry that was arranged, if any. */
    fun finished(pairId: String, run: Waiting, full: Boolean, tryAgain: Boolean, settings: AppSettings): Waiting? {
        val again = if (tryAgain && mayRetry(run, settings)) {
            Waiting(Trigger.RETRY, now() + settings.retryWaitMinutes.coerceAtLeast(1) * 60_000L, run.attempt + 1, run.requested)
        } else null
        ledger.change {
            val pair = it.pairs[pairId] ?: PairLedger()
            // Something may have asked for another run while this one was busy.
            it.copy(active = null, activeRun = null, pairs = it.pairs + (pairId to pair.copy(lastRun = if (full) now() else pair.lastRun, waiting = again ?: pair.waiting)))
        }
        return again
    }

    fun mayRetry(run: Waiting, settings: AppSettings): Boolean = when {
        run.trigger == Trigger.AUTOMATION -> false
        run.attempt >= settings.retryMax -> false
        settings.retry == RetryMode.NEVER -> false
        settings.retry == RetryMode.AUTOSYNC_ONLY -> !run.requested
        else -> true
    }

    fun waitFor(pairId: String, run: Waiting) = ledger.changePair(pairId) { it.copy(waiting = run) }

    fun forgetRequest(pairId: String) = ledger.changePair(pairId) { it.copy(waiting = null, lastRun = now()) }

    /**
     * After a restart: a run that was cut off is picked up again, but only as often as failures are retried. If the run
     * itself brings the process down, this is what ends the loop.
     */
    fun recover(settings: AppSettings) {
        val state = ledger.state
        val pairId = state.active ?: return
        val run = state.activeRun ?: return
        ledger.change { it.copy(active = null, activeRun = null) }
        if (run.trigger == Trigger.AUTOMATION) return
        if (run.attempt < settings.retryMax.coerceAtLeast(1)) waitFor(pairId, run.copy(trigger = Trigger.RETRY, notBefore = now(), attempt = run.attempt + 1))
        else ledger.changePair(pairId) { it.copy(lastRun = now()) }
    }

    fun drop(existing: Set<String>) = ledger.change { it.copy(pairs = it.pairs.filterKeys { id -> id in existing }) }
}
