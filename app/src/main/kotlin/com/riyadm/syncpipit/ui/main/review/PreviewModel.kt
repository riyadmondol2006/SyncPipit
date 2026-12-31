package com.riyadm.syncpipit.ui.main.review

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.plan.Action
import com.riyadm.syncpipit.core.plan.SyncPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** In the order shown: what can hurt comes first. */
enum class PlanGroup(@StringRes val label: Int, @DrawableRes val icon: Int, val removes: Boolean = false) {
    HELD(R.string.plan_held, R.drawable.ic_shield, true),
    DELETE_DEVICE(R.string.plan_delete_device, R.drawable.ic_delete, true),
    DELETE_REMOTE(R.string.plan_delete_remote, R.drawable.ic_delete, true),
    CONFLICT(R.string.plan_conflict, R.drawable.ic_conflict),
    REPLACE(R.string.plan_replace, R.drawable.ic_swap),
    UPLOAD(R.string.plan_upload, R.drawable.ic_upload),
    DOWNLOAD(R.string.plan_download, R.drawable.ic_download),
    MOVE(R.string.plan_move, R.drawable.ic_arrow_forward),
    NEW_FOLDER(R.string.plan_new_folder, R.drawable.ic_create_folder),
    SKIPPED(R.string.plan_skipped, R.drawable.ic_visibility_off),
}

data class PlanRow(val path: String, val size: Long, val note: PlanNote? = null)

sealed interface PlanNote {
    data class Text(@StringRes val id: Int) : PlanNote
    data class From(val path: String) : PlanNote
    data class Why(val reason: SkipReason) : PlanNote
}

fun planGroups(plan: SyncPlan): Map<PlanGroup, List<PlanRow>> {
    val groups = sortedMapOf<PlanGroup, MutableList<PlanRow>>()
    fun add(group: PlanGroup, row: PlanRow) { groups.getOrPut(group) { ArrayList() } += row }
    plan.actions.forEach { action -> rowOf(action)?.let { (group, row) -> add(group, row) } }
    plan.withheld.forEach { action -> rowOf(action)?.let { (group, row) -> add(PlanGroup.HELD, row.copy(note = heldNote(group) ?: row.note)) } }
    plan.skipped.forEach { add(PlanGroup.SKIPPED, PlanRow(it.path, it.size, PlanNote.Why(it.reason))) }
    // A plain map: a sorted one throws when asked for null, and "no group chosen" is null.
    return groups.toMap()
}

/** Before the first run nothing is "on hold": what waits for the user's yes is simply what this pair is going to do. */
internal fun SyncPlan.asFirstRun(): SyncPlan =
    if (hold == HoldReason.NOT_REVIEWED) copy(actions = actions + withheld, withheld = emptyList(), hold = null) else this

private fun heldNote(group: PlanGroup): PlanNote? = when (group) {
    PlanGroup.DELETE_DEVICE -> PlanNote.Text(R.string.plan_from_device)
    PlanGroup.DELETE_REMOTE -> PlanNote.Text(R.string.plan_from_remote)
    else -> null
}

/** Null for bookkeeping the user would not notice. */
private fun rowOf(action: Action): Pair<PlanGroup, PlanRow>? = when (action) {
    is Action.Upload ->
        if (action.replaces == null) PlanGroup.UPLOAD to PlanRow(action.path, action.source.size, action.remotePath.takeIf { it != action.path }?.let(PlanNote::From))
        else PlanGroup.REPLACE to PlanRow(action.path, action.source.size, PlanNote.Text(R.string.plan_replaces_remote))
    is Action.Download ->
        if (action.replaces == null) PlanGroup.DOWNLOAD to PlanRow(action.path, action.source.size)
        else PlanGroup.REPLACE to PlanRow(action.path, action.source.size, PlanNote.Text(R.string.plan_replaces_device))
    is Action.MoveRemote -> PlanGroup.MOVE to PlanRow(action.path, action.local.size, PlanNote.From(action.from))
    is Action.MoveLocal -> PlanGroup.MOVE to PlanRow(action.path, action.remote.size, PlanNote.From(action.from))
    is Action.KeepBoth -> PlanGroup.CONFLICT to PlanRow(action.path, action.local.size, PlanNote.Text(R.string.plan_keeps_both))
    is Action.ReportConflict -> PlanGroup.CONFLICT to PlanRow(action.path, action.local.size, PlanNote.Text(R.string.plan_asks))
    is Action.DeleteLocal -> PlanGroup.DELETE_DEVICE to PlanRow(action.path, action.entry.size, PlanNote.Text(R.string.plan_after_copy).takeIf { action.afterMove })
    is Action.DeleteRemote -> PlanGroup.DELETE_REMOTE to PlanRow(action.path, action.entry.size, PlanNote.Text(R.string.plan_after_copy).takeIf { action.afterMove })
    is Action.RemoveLocalDir -> PlanGroup.DELETE_DEVICE to PlanRow(action.path, 0, PlanNote.Text(R.string.plan_empty_folder))
    is Action.RemoveRemoteDir -> PlanGroup.DELETE_REMOTE to PlanRow(action.path, 0, PlanNote.Text(R.string.plan_empty_folder))
    is Action.MakeLocalDir -> PlanGroup.NEW_FOLDER to PlanRow(action.path, 0, PlanNote.Text(R.string.plan_on_device))
    is Action.MakeRemoteDir -> PlanGroup.NEW_FOLDER to PlanRow(action.path, 0, PlanNote.Text(R.string.plan_on_remote))
    is Action.Adopt, is Action.Forget -> null
}

sealed interface PreviewState {
    data object Loading : PreviewState
    data object Gone : PreviewState
    data class Failed(val pair: FolderPair, val error: SyncError) : PreviewState
    data class Ready(
        val pair: FolderPair,
        val groups: Map<PlanGroup, List<PlanRow>>,
        /** Files that are already the same on both sides. */
        val same: Int,
        val bytesUp: Long,
        val bytesDown: Long,
        val deletesOnDevice: Int,
        val deletesOnRemote: Int,
    ) : PreviewState
}

class PreviewModel(private val app: AppContainer, private val pairId: String) : ViewModel() {
    private val current = MutableStateFlow<PreviewState>(PreviewState.Loading)
    val state: StateFlow<PreviewState> = current
    private var job: Job? = null

    init {
        load()
    }

    fun load() {
        job?.cancel()
        current.value = PreviewState.Loading
        job = viewModelScope.launch {
            val pair = app.pairs.get(pairId)
            current.value = if (pair == null) PreviewState.Gone else plan(pair)
        }
    }

    private suspend fun plan(pair: FolderPair): PreviewState = try {
        val plan = app.sync.preview(pair).asFirstRun()
        withContext(Dispatchers.Default) {
            PreviewState.Ready(
                pair = pair,
                groups = planGroups(plan),
                same = plan.actions.count { it is Action.Adopt },
                bytesUp = plan.bytesUp,
                bytesDown = plan.bytesDown,
                deletesOnDevice = (plan.actions + plan.withheld).count { it is Action.DeleteLocal && !it.afterMove },
                deletesOnRemote = (plan.actions + plan.withheld).count { it is Action.DeleteRemote && !it.afterMove },
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: SyncException) {
        PreviewState.Failed(pair, e.error)
    } catch (e: Exception) {
        PreviewState.Failed(pair, SyncError(ErrorKind.UNKNOWN, e.toString()))
    }
}
