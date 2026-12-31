package com.riyadm.syncpipit.ui.main.common

import com.riyadm.syncpipit.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn

/** Every pair with what is known about it, in the user's order. */
fun AppContainer.pairFacts(): Flow<List<PairFacts>> {
    val history = combine(activity.lastRunPerPair(), activity.lastSuccessPerPair(), conflicts.conflicts, ::Triple)
    // Settings take part because they decide the blockers, which are asked for, not observed.
    val now = combine(sync.nextRuns, sync.conditions, settings.settings) { next, _, _ -> next }
    return combine(pairs.pairs, accounts.accounts, history, now) { pairs, accounts, (runs, successes, conflicts), next ->
        val byId = accounts.associateBy { it.id }
        val conflictCount = conflicts.groupingBy { it.pairId }.eachCount()
        pairs.map { pair ->
            PairFacts(
                pair = pair,
                account = byId[pair.accountId],
                blockers = sync.blockers(pair),
                lastRun = runs[pair.id],
                lastSuccess = successes[pair.id],
                nextRun = next[pair.id],
                conflicts = conflictCount[pair.id] ?: 0,
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)
}
