package com.riyadm.syncpipit.ui.main.activity

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.fileText
import com.riyadm.syncpipit.ui.components.isLargeText
import com.riyadm.syncpipit.ui.components.sentence
import com.riyadm.syncpipit.ui.main.common.label
import com.riyadm.syncpipit.ui.theme.status
import com.riyadm.syncpipit.ui.theme.tabular

/** "Uploaded IMG_2041.jpg" */
@Composable
fun SyncEvent.sentence(): String {
    val name = RelPath.name(path)
    val id = when (type) {
        EventType.RUN_STARTED -> R.string.event_run_started
        EventType.RUN_FINISHED -> R.string.event_run_finished
        EventType.RUN_CANCELLED -> R.string.event_run_cancelled
        EventType.RUN_SKIPPED -> R.string.event_run_skipped
        EventType.UPLOAD -> R.string.event_upload
        EventType.DOWNLOAD -> R.string.event_download
        EventType.DELETE_LOCAL -> R.string.event_delete_local
        EventType.DELETE_REMOTE -> R.string.event_delete_remote
        EventType.MOVE_LOCAL -> R.string.event_move_local
        EventType.MOVE_REMOTE -> R.string.event_move_remote
        EventType.MKDIR_LOCAL -> R.string.event_mkdir_local
        EventType.MKDIR_REMOTE -> R.string.event_mkdir_remote
        EventType.CONFLICT -> R.string.event_conflict
        EventType.SKIPPED -> R.string.event_skipped
        EventType.WARNING -> if (name.isEmpty()) R.string.event_warning_plain else R.string.event_warning
        EventType.ERROR -> if (name.isEmpty()) R.string.event_error_plain else R.string.event_error
        EventType.INFO -> if (name.isEmpty()) R.string.event_info_plain else R.string.event_info
    }
    return stringResource(id, fileText(name))
}

@get:DrawableRes
val EventType.icon: Int
    get() = when (this) {
        EventType.UPLOAD -> R.drawable.ic_upload
        EventType.DOWNLOAD -> R.drawable.ic_download
        EventType.DELETE_LOCAL, EventType.DELETE_REMOTE -> R.drawable.ic_delete
        EventType.MOVE_LOCAL, EventType.MOVE_REMOTE -> R.drawable.ic_arrow_forward
        EventType.MKDIR_LOCAL, EventType.MKDIR_REMOTE -> R.drawable.ic_create_folder
        EventType.CONFLICT -> R.drawable.ic_conflict
        EventType.SKIPPED -> R.drawable.ic_visibility_off
        EventType.WARNING -> R.drawable.ic_warning
        EventType.ERROR -> R.drawable.ic_error
        EventType.RUN_STARTED, EventType.RUN_FINISHED, EventType.RUN_CANCELLED, EventType.RUN_SKIPPED -> R.drawable.ic_sync
        EventType.INFO -> R.drawable.ic_info
    }

@Composable
fun EventType.color(): Color = when (this) {
    EventType.ERROR -> MaterialTheme.colorScheme.error
    EventType.CONFLICT, EventType.WARNING -> MaterialTheme.status.warning
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** The second line: why it did not work, why it was left out, or where the file is and how big. */
@Composable
private fun SyncEvent.secondLine(formats: Formats): String {
    val error = error
    val skip = skip
    val folder = RelPath.parent(path)
    return when {
        error != null -> stringResource(error.kind.sentence)
        skip != null -> stringResource(skip.label)
        size > 0 && folder.isNotEmpty() -> stringResource(R.string.event_folder_size, fileText(folder), formats.size(size))
        size > 0 -> formats.size(size)
        else -> fileText(folder)
    }
}

/** One event in a list. Built from plain modifiers, because a long history composes a lot of these while it is flung. */
@Composable
fun EventRow(event: SyncEvent, formats: Formats, shape: Shape, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow).clickable(onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(event.type.icon), null, Modifier.padding(top = 2.dp).size(20.dp), tint = event.type.color())
        Column(Modifier.weight(1f)) {
            Text(event.sentence(), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val time: @Composable () -> Unit = { Text(formats.clock(event.time), style = MaterialTheme.typography.bodyMedium.tabular, color = quiet) }
            // The time shares the quiet line, so the sentence gets the whole width.
            if (isLargeText()) {
                SecondLine(event, formats, Modifier)
                time()
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SecondLine(event, formats, Modifier.weight(1f))
                    time()
                }
            }
        }
    }
}

@Composable
private fun SecondLine(event: SyncEvent, formats: Formats, modifier: Modifier) {
    val failed = event.error != null
    Text(
        event.secondLine(formats),
        modifier,
        style = MaterialTheme.typography.bodyMedium.tabular,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (failed) 3 else 1,
        overflow = if (failed) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis,
    )
}
