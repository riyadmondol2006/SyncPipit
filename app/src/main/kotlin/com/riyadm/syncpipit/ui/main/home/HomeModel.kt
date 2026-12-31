package com.riyadm.syncpipit.ui.main.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.contract.DeviceConditions
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.ui.main.common.PairFacts
import com.riyadm.syncpipit.ui.main.common.PairStatus
import com.riyadm.syncpipit.ui.main.common.pairFacts
import com.riyadm.syncpipit.ui.main.common.status
import com.riyadm.syncpipit.ui.main.common.waitingFor
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private const val DAY = 86_400_000L

/** A card on Home with one fix. [urgent] ones also change the headline. */
sealed interface Attention {
    val urgent: Boolean get() = true

    data object StoragePermission : Attention
    data class SignIn(val account: Account) : Attention
    data class Held(val pair: FolderPair) : Attention
    data class NeedsReview(val pair: FolderPair) : Attention
    data class Conflicts(val count: Int) : Attention
    data class Failed(val pair: FolderPair, val run: SyncRun) : Attention

    /** No successful sync for longer than the user's limit. */
    data class Stale(val pair: FolderPair, val lastSuccess: Long) : Attention
    data object Battery : Attention { override val urgent get() = false }
    data object Notifications : Attention { override val urgent get() = false }
}

sealed interface Headline {
    data object NothingSetUp : Headline
    data object Syncing : Headline
    data object NeedsAttention : Headline
    data class Paused(val by: Blocker) : Headline

    /** Everything is ready but at least one pair has never finished a sync. */
    data object FirstSync : Headline
    data object UpToDate : Headline
}

data class HomeState(
    val headline: Headline,
    val attention: List<Attention>,
    /** Some, but not all, pairs wait for this. */
    val partlyWaiting: Pair<Int, Blocker>?,
    val lastSuccess: Long?,
    val nextRun: Long?,
    val lastRun: SyncRun?,
    val accounts: List<Account>,
    val pairNames: Map<String, FolderPair>,
    val sync: SyncState,
    val conditions: DeviceConditions,
    val warnOnMobile: Boolean,
)

fun attentionFor(facts: List<PairFacts>, accounts: List<Account>, settings: AppSettings, conditions: DeviceConditions, now: Long): List<Attention> = buildList {
    val active = facts.filter { it.pair.enabled }
    // Folders from the system picker carry their own permission.
    if (!conditions.storageAccess && active.any { it.pair.localRoot.startsWith("/") }) add(Attention.StoragePermission)
    accounts.filter { it.status == AccountStatus.SIGN_IN_REQUIRED }.forEach { add(Attention.SignIn(it)) }
    active.forEach { fact ->
        // A status of its own, not of a sync that happens to be running.
        when (val status = fact.status(SyncState())) {
            PairStatus.Held -> add(Attention.Held(fact.pair))
            PairStatus.NeedsReview -> add(Attention.NeedsReview(fact.pair))
            is PairStatus.Failed -> add(Attention.Failed(fact.pair, status.run))
            else -> {
                val limit = settings.notifications.staleDays * DAY
                val signedOut = fact.account?.status == AccountStatus.SIGN_IN_REQUIRED
                val last = fact.lastSuccess
                if (limit > 0 && last != null && now - last > limit && !signedOut) add(Attention.Stale(fact.pair, last))
            }
        }
    }
    val conflicts = facts.sumOf { it.conflicts }
    if (conflicts > 0) add(Attention.Conflicts(conflicts))
    if (active.isNotEmpty() && conditions.batteryOptimised) add(Attention.Battery)
}

fun headlineFor(facts: List<PairFacts>, attention: List<Attention>, settings: AppSettings, sync: SyncState): Headline {
    if (facts.isEmpty()) return Headline.NothingSetUp
    if (sync.running) return Headline.Syncing
    if (attention.any { it.urgent }) return Headline.NeedsAttention
    val active = facts.filter { it.pair.enabled }
    if (active.isEmpty()) return Headline.Paused(Blocker.PAIR_OFF)
    if (!settings.autosync) return Headline.Paused(Blocker.AUTOSYNC_OFF)
    val waiting = active.mapNotNull { it.waitingFor() }
    return when {
        // The order of the enum is the order of importance.
        waiting.size == active.size -> Headline.Paused(waiting.min())
        active.any { it.lastSuccess == null } -> Headline.FirstSync
        else -> Headline.UpToDate
    }
}

class HomeModel(app: AppContainer) : ViewModel() {
    private val environment = combine(app.settings.settings, app.sync.conditions, app.sync.state, ::Triple)
    private val lastRun = app.activity.runs(limit = 1).map { it.firstOrNull() }

    val state: StateFlow<HomeState?> = combine(app.pairFacts(), app.accounts.accounts, environment, lastRun) { facts, accounts, (settings, conditions, sync), run ->
        val attention = attentionFor(facts, accounts, settings, conditions, System.currentTimeMillis())
        val active = facts.filter { it.pair.enabled }
        val waiting = active.mapNotNull { it.waitingFor() }
        HomeState(
            headline = headlineFor(facts, attention, settings, sync),
            attention = attention,
            partlyWaiting = if (waiting.isNotEmpty() && waiting.size < active.size) waiting.size to waiting.min() else null,
            lastSuccess = facts.mapNotNull { it.lastSuccess }.maxOrNull(),
            nextRun = active.mapNotNull { it.nextRun }.minOrNull(),
            lastRun = run,
            accounts = accounts,
            pairNames = facts.associate { it.pair.id to it.pair },
            sync = sync,
            conditions = conditions,
            warnOnMobile = settings.warnManualSyncOnMobile,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}
