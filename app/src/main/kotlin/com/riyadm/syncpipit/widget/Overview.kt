package com.riyadm.syncpipit.widget

import android.content.Context
import android.text.format.DateUtils
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.ui.components.Tone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class OverviewState { NO_PAIRS, SYNCING, HELD, SIGN_IN, FAILED, PAUSED, WAITING_FIRST_RUN, OK }

data class PairLine(val id: String, val name: String, val state: OverviewState, val lastSuccess: Long?)

/** What the tile and the widgets say, most urgent thing first. */
data class Overview(
    val state: OverviewState,
    val phase: SyncPhase,
    /** The pair being synced, or the one that needs attention. */
    val pairName: String?,
    val lastSuccess: Long?,
    val pairs: List<PairLine>,
) {
    val tone: Tone get() = state.tone

    fun headline(context: Context): String = when {
        phase == SyncPhase.CANCELLING -> context.getString(R.string.overview_stopping)
        state == OverviewState.SYNCING && pairName != null -> context.getString(R.string.overview_syncing_pair, pairName)
        else -> context.getString(state.label)
    }
}

val OverviewState.tone: Tone
    get() = when (this) {
        OverviewState.OK -> Tone.SUCCESS
        OverviewState.SYNCING -> Tone.ACCENT
        OverviewState.HELD, OverviewState.SIGN_IN -> Tone.WARNING
        OverviewState.FAILED -> Tone.ERROR
        OverviewState.NO_PAIRS, OverviewState.PAUSED, OverviewState.WAITING_FIRST_RUN -> Tone.NEUTRAL
    }

val OverviewState.label: Int
    get() = when (this) {
        OverviewState.NO_PAIRS -> R.string.overview_no_pairs
        OverviewState.SYNCING -> R.string.overview_syncing
        OverviewState.HELD -> R.string.overview_held
        OverviewState.SIGN_IN -> R.string.overview_sign_in
        OverviewState.FAILED -> R.string.overview_failed
        OverviewState.PAUSED -> R.string.overview_paused
        OverviewState.WAITING_FIRST_RUN -> R.string.overview_never
        OverviewState.OK -> R.string.overview_ok
    }

fun AppContainer.overview(): Flow<Overview> {
    // Progress changes several times a second; only what the surfaces show may pass.
    val running = sync.state.map { it.copy(filesDone = 0, filesTotal = 0, bytesDone = 0, bytesTotal = 0, bytesPerSecond = 0, transfers = emptyList()) }
    val conflicted = conflicts.conflicts.map { all -> all.mapTo(HashSet()) { it.pairId } }.distinctUntilChanged()
    val history = combine(activity.lastRunPerPair(), activity.lastSuccessPerPair(), conflicted, ::Triple)
    return combine(running.distinctUntilChanged(), pairs.pairs, accounts.accounts, history, settings.settings.map { it.autosync }) { state, pairs, accounts, (runs, successes, conflicted), autosync ->
        overviewOf(state, pairs, accounts, runs, successes, autosync, conflicted)
    }.distinctUntilChanged()
}

fun overviewOf(
    sync: SyncState,
    pairs: List<FolderPair>,
    accounts: List<Account>,
    lastRuns: Map<String, SyncRun>,
    lastSuccess: Map<String, Long>,
    autosync: Boolean,
    /** Pairs with files that changed on both sides and wait for the user's choice. */
    conflicted: Set<String> = emptySet(),
): Overview {
    val signedOut = accounts.filter { it.status == AccountStatus.SIGN_IN_REQUIRED }.map { it.id }.toSet()
    val lines = pairs.sortedBy { it.position }.map { pair ->
        val state = when {
            sync.running && sync.pairId == pair.id -> OverviewState.SYNCING
            pair.hold != null -> OverviewState.HELD
            !pair.enabled -> OverviewState.PAUSED
            pair.accountId in signedOut -> OverviewState.SIGN_IN
            lastRuns[pair.id]?.result.let { it == RunResult.FAILED || it == RunResult.PARTIAL } -> OverviewState.FAILED
            pair.id in conflicted -> OverviewState.HELD
            lastSuccess[pair.id] == null -> OverviewState.WAITING_FIRST_RUN
            else -> OverviewState.OK
        }
        PairLine(pair.id, pair.name, state, lastSuccess[pair.id])
    }
    val active = lines.filter { it.state != OverviewState.PAUSED }
    val urgent = listOf(OverviewState.HELD, OverviewState.SIGN_IN, OverviewState.FAILED).firstNotNullOfOrNull { state -> active.find { it.state == state } }
    val state = when {
        pairs.isEmpty() -> OverviewState.NO_PAIRS
        sync.running -> OverviewState.SYNCING
        urgent != null -> urgent.state
        active.isEmpty() || !autosync -> OverviewState.PAUSED
        active.all { it.state == OverviewState.WAITING_FIRST_RUN } -> OverviewState.WAITING_FIRST_RUN
        else -> OverviewState.OK
    }
    val named = if (sync.running) lines.find { it.id == sync.pairId } else urgent
    return Overview(state, sync.phase, named?.name, active.mapNotNull { it.lastSuccess }.maxOrNull(), lines)
}

/** A clock time today, a date otherwise. Widgets are redrawn too rarely for "5 minutes ago". */
fun shortTime(context: Context, time: Long): String =
    DateUtils.formatDateTime(context, time, if (DateUtils.isToday(time)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
