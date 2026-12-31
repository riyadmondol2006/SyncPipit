package com.riyadm.syncpipit.ui.main.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.StatusPill
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.advice
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.rememberFormats
import com.riyadm.syncpipit.ui.components.sentence
import com.riyadm.syncpipit.ui.main.common.ChangeCounts
import com.riyadm.syncpipit.ui.main.common.Fact
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.fixFor
import com.riyadm.syncpipit.ui.main.common.label
import com.riyadm.syncpipit.ui.main.common.look

/** One pass over one pair: totals first, then everything it touched. */
@Composable
fun RunDetailScreen(runId: Long, nav: Navigator) {
    val app = LocalApp.current
    val model = viewModel { RunModel(app, runId) }
    val loaded by model.run.collectAsStateWithLifecycle()
    val events by model.rows.collectAsStateWithLifecycle()
    val pairs by app.pairs.pairs.collectAsStateWithLifecycle(emptyList())
    val formats = rememberFormats()
    val list = rememberLazyListState()
    var opened by remember { mutableStateOf<SyncEvent?>(null) }
    LoadMore(list, events, model::loadMore)

    val run = loaded?.value
    val pair = pairs.find { it.id == run?.pairId }
    PipitScreen(pair?.displayName() ?: run?.pairName ?: stringResource(R.string.run_title), onBack = nav::back, listState = list, spacing = 0.dp) {
        val shown = events
        if (loaded == null || shown == null) {
            item { Box(Modifier.fillMaxWidth().heightIn(min = 240.dp), Alignment.Center) { CircularProgressIndicator() } }
            return@PipitScreen
        }
        if (run == null) {
            item { EmptyState(painterResource(R.drawable.ic_history), stringResource(R.string.run_gone), stringResource(R.string.run_gone_text)) }
            return@PipitScreen
        }
        item(key = "totals") { Totals(run, formats, Modifier.pipitItem()) }
        run.error?.let { error ->
            item(key = "error") {
                val fix = fixFor(error.kind, pair, nav)
                Notice(
                    stringResource(error.kind.advice),
                    Tone.ERROR,
                    Modifier.pipitItem().padding(top = 12.dp),
                    title = stringResource(error.kind.sentence),
                    icon = painterResource(R.drawable.ic_error),
                    actions = fix?.let { { TextButton(it.go) { Text(it.label) } } },
                )
            }
        }
        if (shown.isNotEmpty()) {
            item(key = "heading") {
                Text(
                    stringResource(R.string.run_events),
                    Modifier.pipitItem().padding(start = 4.dp, top = 24.dp, bottom = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(shown, key = { _, event -> event.id }) { index, event ->
            EventRow(event, formats, rowShape(index, shown.size), { opened = event }, Modifier.pipitItem())
        }
    }
    opened?.let { event -> EventSheet(event, pair, formats, nav) { opened = null } }
}

/** Rows of one group share a single rounded surface. */
@Composable
internal fun rowShape(index: Int, count: Int) = when {
    count == 1 -> MaterialTheme.shapes.large
    index == 0 -> (MaterialTheme.shapes.large as RoundedCornerShape).copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))
    index == count - 1 -> (MaterialTheme.shapes.large as RoundedCornerShape).copy(topStart = CornerSize(0.dp), topEnd = CornerSize(0.dp))
    else -> RectangleShape
}

@Composable
private fun Totals(run: SyncRun, formats: Formats, modifier: Modifier) {
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(16.dp)) {
            run.look().let { StatusPill(it.text, it.tone, icon = painterResource(it.icon)) }
            ChangeCounts(run, formats)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Fact(stringResource(R.string.run_started), formats.dateTime(run.startedAt))
                run.endedAt?.let { Fact(stringResource(R.string.run_duration), formats.duration(it - run.startedAt)) }
                Fact(stringResource(R.string.run_reason), stringResource(run.trigger.label))
                if (run.bytesUp > 0) Fact(stringResource(R.string.run_sent), formats.size(run.bytesUp))
                if (run.bytesDown > 0) Fact(stringResource(R.string.run_received), formats.size(run.bytesDown))
                if (run.skipped > 0) Fact(stringResource(R.string.run_skipped), formats.count(run.skipped))
                if (run.conflicts > 0) Fact(stringResource(R.string.run_conflicts), formats.count(run.conflicts))
                if (run.failed > 0) Fact(stringResource(R.string.run_failed_files), formats.count(run.failed))
            }
        }
    }
}
