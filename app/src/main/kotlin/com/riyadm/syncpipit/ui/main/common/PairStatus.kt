package com.riyadm.syncpipit.ui.main.common

import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SyncRun

/** The one thing worth saying about a pair right now. */
sealed interface PairStatus {
    data object Syncing : PairStatus
    data object Queued : PairStatus
    data object Off : PairStatus

    /** Deletes were withheld; the user decides. */
    data object Held : PairStatus
    data object NeedsReview : PairStatus
    data object SignIn : PairStatus
    data object StoragePermission : PairStatus
    data class Failed(val run: SyncRun) : PairStatus
    data class Conflicts(val count: Int) : PairStatus
    data class Waiting(val blocker: Blocker) : PairStatus
    data object NeverSynced : PairStatus
    data object UpToDate : PairStatus

    /** The user has to do something before this pair is safe. */
    val needsUser: Boolean
        get() = this is Held || this is NeedsReview || this is SignIn || this is StoragePermission || this is Failed || this is Conflicts
}

/** Everything about a pair that decides its status. */
data class PairFacts(
    val pair: FolderPair,
    val account: Account?,
    val blockers: List<Blocker> = emptyList(),
    val lastRun: SyncRun? = null,
    val lastSuccess: Long? = null,
    val nextRun: Long? = null,
    val conflicts: Int = 0,
)

/** Blockers that already have their own status, or that only repeat it. */
private val spokenFor = setOf(Blocker.PAIR_OFF, Blocker.NEEDS_REVIEW, Blocker.STORAGE_PERMISSION, Blocker.SIGN_IN_REQUIRED)

fun PairFacts.waitingFor(): Blocker? = blockers.firstOrNull { it !in spokenFor }

fun PairFacts.status(sync: SyncState): PairStatus = when {
    sync.running && sync.pairId == pair.id -> PairStatus.Syncing
    sync.running && pair.id in sync.queued -> PairStatus.Queued
    !pair.enabled -> PairStatus.Off
    pair.hold != null && pair.hold?.reason != HoldReason.NOT_REVIEWED -> PairStatus.Held
    Blocker.STORAGE_PERMISSION in blockers -> PairStatus.StoragePermission
    Blocker.SIGN_IN_REQUIRED in blockers || account?.status == AccountStatus.SIGN_IN_REQUIRED -> PairStatus.SignIn
    Blocker.NEEDS_REVIEW in blockers || pair.hold != null -> PairStatus.NeedsReview
    lastRun?.result == RunResult.FAILED || lastRun?.result == RunResult.PARTIAL && lastRun.failed > 0 -> PairStatus.Failed(lastRun)
    conflicts > 0 -> PairStatus.Conflicts(conflicts)
    waitingFor() != null -> PairStatus.Waiting(waitingFor()!!)
    lastSuccess == null -> PairStatus.NeverSynced
    else -> PairStatus.UpToDate
}
