package com.riyadm.syncpipit.ui.main.activity

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.contract.EventFilter
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class EventGroup(@StringRes val label: Int, val types: Set<EventType>) {
    ALL(R.string.activity_all, emptySet()),
    UPLOADS(R.string.activity_uploads, setOf(EventType.UPLOAD, EventType.MOVE_REMOTE, EventType.MKDIR_REMOTE)),
    DOWNLOADS(R.string.activity_downloads, setOf(EventType.DOWNLOAD, EventType.MOVE_LOCAL, EventType.MKDIR_LOCAL)),
    DELETES(R.string.activity_deletes, setOf(EventType.DELETE_LOCAL, EventType.DELETE_REMOTE)),
    CONFLICTS(R.string.activity_conflicts, setOf(EventType.CONFLICT)),
    PROBLEMS(R.string.activity_problems, setOf(EventType.ERROR, EventType.WARNING)),
}

sealed interface ActivityRow {
    val key: String

    /** [run] is null when the run itself is no longer stored. [alone] means no events follow. */
    data class Run(val runId: Long, val pairId: String, val time: Long, val run: SyncRun?, val alone: Boolean, override val key: String) : ActivityRow
    data class Event(val event: SyncEvent, val last: Boolean) : ActivityRow { override val key get() = "e${event.id}" }
}

/** One day of runs and events; the list gets one block per day, however many rows there are. */
data class ActivityDay(val date: LocalDate, val key: String, val rows: List<ActivityRow>)

/** The run's own heading already says these. */
private val inHeading = setOf(EventType.RUN_STARTED, EventType.RUN_FINISHED, EventType.RUN_CANCELLED)

/** Newest first in, newest first out: days, a heading per run, then its events. */
fun activityDays(events: List<SyncEvent>, runs: Map<Long, SyncRun>, zone: ZoneId): List<ActivityDay> {
    val days = ArrayList<ActivityDay>()
    var rows = ArrayList<ActivityRow>()
    var run: Long? = null
    for (event in events) {
        val date = Instant.ofEpochMilli(event.time).atZone(zone).toLocalDate()
        val newDay = date != days.lastOrNull()?.date
        if (newDay || event.runId != run) {
            closeRun(rows)
            if (newDay) {
                rows = ArrayList()
                days += ActivityDay(date, "d${event.id}", rows)
            }
            rows += ActivityRow.Run(event.runId, event.pairId, event.time, runs[event.runId], alone = false, key = "r${event.id}")
            run = event.runId
        }
        if (event.type !in inHeading) rows += ActivityRow.Event(event, last = false)
    }
    closeRun(rows)
    return days
}

private fun closeRun(rows: MutableList<ActivityRow>) {
    when (val last = rows.lastOrNull()) {
        is ActivityRow.Event -> rows[rows.lastIndex] = last.copy(last = true)
        is ActivityRow.Run -> rows[rows.lastIndex] = last.copy(alone = true)
        null -> Unit
    }
}

data class ActivityQuery(val group: EventGroup = EventGroup.ALL, val text: String = "", val pairId: String? = null) {
    val isFiltered get() = group != EventGroup.ALL || text.isNotBlank() || pairId != null
}

data class ActivityPage(val days: List<ActivityDay>, val query: ActivityQuery, val more: Boolean)

/** Emits the first value at once and then at most one per [periodMs], always ending on the latest. */
fun <T> Flow<T>.calm(periodMs: Long): Flow<T> = conflate().transform { emit(it); delay(periodMs) }

/** Grows in proportion, so reaching the end of a long history does not re-read it hundreds of times. */
private const val FIRST_PAGE = 200
private fun nextLimit(limit: Int) = limit + maxOf(FIRST_PAGE, limit / 2)

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityModel(private val app: AppContainer) : ViewModel() {
    private val query = MutableStateFlow(ActivityQuery())
    private val limit = MutableStateFlow(FIRST_PAGE)
    val filter: StateFlow<ActivityQuery> = query

    val pairs: StateFlow<List<FolderPair>> = app.pairs.pairs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val hideSkipped: StateFlow<Boolean> = app.settings.settings.map { it.hideSkippedInActivity }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val page: StateFlow<ActivityPage?> = combine(query, limit, app.settings.settings.map { it.hideSkippedInActivity }.distinctUntilChanged(), ::Triple)
        .flatMapLatest { (query, limit, hide) ->
            val events = app.activity.events(EventFilter(query.pairId, types = query.group.types, hideSkipped = hide, query = query.text.trim()), limit)
            // No run is older than its oldest shown event, so as many runs as events are always enough.
            combine(events, app.activity.runs(query.pairId, limit)) { found, runs ->
                ActivityPage(activityDays(found, runs.associateBy { it.id }, ZoneId.systemDefault()), query, more = found.size >= limit)
            }.calm(400)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun set(change: (ActivityQuery) -> ActivityQuery) {
        limit.value = FIRST_PAGE
        query.update(change)
    }

    fun loadMore() {
        if (page.value?.more == true) limit.update(::nextLimit)
    }
}

/** The events of one run, loaded the same way. */
@OptIn(ExperimentalCoroutinesApi::class)
class RunModel(app: AppContainer, runId: Long) : ViewModel() {
    private val limit = MutableStateFlow(FIRST_PAGE)

    /** A null run inside a loaded value means it is gone. */
    val run: StateFlow<Loaded<SyncRun?>?> = app.activity.run(runId).map { Loaded(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val events = limit.flatMapLatest { n -> app.activity.events(EventFilter(runId = runId), n).calm(400).map { it to (it.size >= n) } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val rows: StateFlow<List<SyncEvent>?> = events.map { found -> found?.first?.filter { it.type !in inHeading } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun loadMore() {
        if (events.value?.second == true) limit.update(::nextLimit)
    }
}

class Loaded<T>(val value: T)
