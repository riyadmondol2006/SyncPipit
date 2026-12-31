package com.riyadm.syncpipit.ui.main.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.Conflict
import com.riyadm.syncpipit.core.model.ConflictChoice
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.ui.components.ChoiceDialog
import com.riyadm.syncpipit.ui.components.ConfirmDialog
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.fileText
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.rememberFormats
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.theme.tabular
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.runtime.remember

/** One answer for every open conflict. */
enum class BulkChoice(val label: Int, val warning: Int) {
    NEWER(R.string.bulk_newer, R.string.bulk_newer_text),
    DEVICE(R.string.bulk_device, R.string.bulk_device_text),
    REMOTE(R.string.bulk_remote, R.string.bulk_remote_text),
    BOTH(R.string.bulk_both, R.string.bulk_both_text);

    fun choiceFor(conflict: Conflict): ConflictChoice = when (this) {
        DEVICE -> ConflictChoice.KEEP_DEVICE
        REMOTE -> ConflictChoice.KEEP_REMOTE
        BOTH -> ConflictChoice.KEEP_BOTH
        // Without two different, known times nobody can say which is newer, and guessing would lose one of them.
        NEWER -> when {
            conflict.localTime <= 0 || conflict.remoteTime <= 0 || conflict.localTime == conflict.remoteTime -> ConflictChoice.KEEP_BOTH
            conflict.localTime > conflict.remoteTime -> ConflictChoice.KEEP_DEVICE
            else -> ConflictChoice.KEEP_REMOTE
        }
    }
}

@Composable
fun ConflictsScreen(nav: Navigator) {
    val app = LocalApp.current
    val messages = LocalMessages.current
    val formats = rememberFormats()
    val conflicts by app.conflicts.conflicts.collectAsStateWithLifecycle(null)
    val pairs by app.pairs.pairs.collectAsStateWithLifecycle(emptyList())
    var choosing by rememberSaveable { mutableStateOf(false) }
    var bulk by rememberSaveable { mutableStateOf<BulkChoice?>(null) }
    val names = pairs.associate { it.id to it.displayName() }
    var settling by remember { mutableStateOf(emptySet<String>()) }
    val settle = { chosen: List<Pair<Conflict, ConflictChoice>> ->
        settling = settling + chosen.map { it.first.key }
        messages?.launch {
            try {
                chosen.forEach { (conflict, choice) ->
                    app.sync.resolve(conflict, choice)
                    settling = settling - conflict.key
                }
            } finally {
                settling = settling - chosen.map { it.first.key }.toSet()
            }
        }
    }

    val open = conflicts
    PipitScreen(
        title = stringResource(R.string.conflicts_title),
        onBack = nav::back,
    ) {
        if (open == null) return@PipitScreen
        if (open.isEmpty()) {
            item { EmptyState(painterResource(R.drawable.ic_check_circle), stringResource(R.string.conflicts_none), stringResource(R.string.conflicts_none_text)) }
            return@PipitScreen
        }
        item(key = "intro") {
            Column(Modifier.pipitItem()) {
                Text(stringResource(R.string.conflicts_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (open.size > 1) {
                    TextButton({ choosing = true }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(stringResource(R.string.conflicts_all), color = MaterialTheme.colorScheme.secondary) }
                }
            }
        }
        items(open, key = { it.key }) { conflict ->
            ConflictCard(conflict, names[conflict.pairId].orEmpty(), formats, conflict.key in settling, Modifier.pipitItem().animateItem()) { choice ->
                settle(listOf(conflict to choice))
            }
        }
    }
    if (choosing) {
        ChoiceDialog(stringResource(R.string.conflicts_all_title), BulkChoice.entries.map { it to stringResource(it.label) }, null, { bulk = it }, { choosing = false })
    }
    bulk?.let { choice ->
        val count = open?.size ?: 0
        ConfirmDialog(
            title = formats.plural(R.plurals.conflicts_bulk_title, count),
            text = stringResource(choice.warning),
            confirm = stringResource(choice.label),
            onConfirm = { settle(open.orEmpty().map { it to choice.choiceFor(it) }) },
            onDismiss = { bulk = null },
        )
    }
}

private val Conflict.key get() = "$pairId/$path"

/** [busy]: the answer was given and the files are being put in place, which takes a while on a slow server. */
@Composable
private fun ConflictCard(conflict: Conflict, pair: String, formats: Formats, busy: Boolean, modifier: Modifier, onChoose: (ConflictChoice) -> Unit) {
    Surface(modifier, MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) {
            Column {
                Text(fileText(RelPath.name(conflict.path)), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                val folder = RelPath.parent(conflict.path)
                Text(
                    if (folder.isEmpty()) pair else stringResource(R.string.place_on_storage, pair, fileText(folder)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) {
                val newer = when { conflict.localTime <= 0 || conflict.remoteTime <= 0 -> 0; else -> conflict.localTime.compareTo(conflict.remoteTime) }
                Side(R.string.conflicts_device, conflict.localSize, conflict.localTime, newer > 0, formats, R.string.conflicts_keep_device, busy, Modifier.weight(1f)) { onChoose(ConflictChoice.KEEP_DEVICE) }
                Side(R.string.conflicts_remote, conflict.remoteSize, conflict.remoteTime, newer < 0, formats, R.string.conflicts_keep_remote, busy, Modifier.weight(1f)) { onChoose(ConflictChoice.KEEP_REMOTE) }
            }
            if (busy) LinearWavyProgressIndicator(Modifier.fillMaxWidth(), MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.surfaceContainerHighest)
            OutlinedButton({ onChoose(ConflictChoice.KEEP_BOTH) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { Text(stringResource(R.string.conflicts_keep_both)) }
        }
    }
}

/** One version of the file with the button that keeps it right below. */
@Composable
private fun Side(title: Int, size: Long, time: Long, newer: Boolean, formats: Formats, keep: Int, busy: Boolean, modifier: Modifier, onKeep: () -> Unit) {
    Column(modifier, Arrangement.spacedBy(2.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formats.size(size), style = MaterialTheme.typography.titleMedium.tabular)
        Text(if (time > 0) formats.date(time) else stringResource(R.string.conflicts_no_time), style = MaterialTheme.typography.bodyMedium)
        if (time > 0) {
            Text(
                if (newer) stringResource(R.string.conflicts_newer, formats.clock(time)) else formats.clock(time),
                style = MaterialTheme.typography.bodyMedium.tabular,
                color = if (newer) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Pushes the button down, so both stay on one line when the texts above differ in height.
        Spacer(Modifier.weight(1f))
        FilledTonalButton(onKeep, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp), enabled = !busy) { Text(stringResource(keep), textAlign = TextAlign.Center) }
    }
}
