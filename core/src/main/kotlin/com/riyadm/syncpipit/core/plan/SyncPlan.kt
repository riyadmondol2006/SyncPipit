package com.riyadm.syncpipit.core.plan

import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.SkipReason

/** One step the executor carries out. Paths are relative to the pair roots. */
sealed interface Action {
    val path: String

    data class MakeLocalDir(override val path: String) : Action
    data class MakeRemoteDir(override val path: String) : Action

    /** [replaces] is the remote file being overwritten, if any. */
    data class Upload(override val path: String, val remotePath: String, val source: Entry, val replaces: Entry? = null) : Action
    data class Download(override val path: String, val source: Entry, val replaces: Entry? = null) : Action

    data class MoveRemote(override val path: String, val from: String, val local: Entry) : Action
    data class MoveLocal(override val path: String, val from: String, val remote: Entry) : Action

    /** Keep both: the device copy is renamed to [renamedTo], then both files are copied across. */
    data class KeepBoth(override val path: String, val renamedTo: String, val local: Entry, val remote: Entry) : Action
    data class ReportConflict(override val path: String, val local: Entry, val remote: Entry) : Action

    data class DeleteLocal(override val path: String, val entry: Entry, val afterMove: Boolean = false) : Action
    data class DeleteRemote(override val path: String, val entry: Entry, val afterMove: Boolean = false) : Action
    data class RemoveLocalDir(override val path: String) : Action
    data class RemoveRemoteDir(override val path: String) : Action

    /** Both sides already match: only the baseline is written. */
    data class Adopt(override val path: String, val local: Entry, val remote: Entry) : Action

    /** Gone on both sides: drop the baseline row. */
    data class Forget(override val path: String) : Action
}

data class Skipped(val path: String, val reason: SkipReason, val size: Long = 0)

/** Same size but no proof of equality; the caller compares hashes and plans again with the answer. */
data class NeedsCompare(val path: String, val local: Entry, val remote: Entry)

data class SyncPlan(
    val actions: List<Action>,
    val skipped: List<Skipped> = emptyList(),
    val compare: List<NeedsCompare> = emptyList(),
    /** Set when the deletes in [withheld] look like an accident. They are not part of [actions]. */
    val hold: HoldReason? = null,
    val withheld: List<Action> = emptyList(),
) {
    val uploads get() = actions.filterIsInstance<Action.Upload>()
    val downloads get() = actions.filterIsInstance<Action.Download>()
    val localDeletes get() = actions.filterIsInstance<Action.DeleteLocal>()
    val remoteDeletes get() = actions.filterIsInstance<Action.DeleteRemote>()
    val conflicts get() = actions.filter { it is Action.KeepBoth || it is Action.ReportConflict }
    val bytesUp get() = uploads.sumOf { it.source.size }
    val bytesDown get() = downloads.sumOf { it.source.size }

    /** Nothing the user would notice. */
    val isQuiet get() = withheld.isEmpty() && actions.all { it is Action.Adopt || it is Action.Forget }
}
