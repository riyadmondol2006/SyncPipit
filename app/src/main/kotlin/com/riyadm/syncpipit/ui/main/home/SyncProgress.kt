package com.riyadm.syncpipit.ui.main.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.contract.ActiveTransfer
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.fileText
import com.riyadm.syncpipit.ui.components.timeLeft
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.label
import com.riyadm.syncpipit.ui.theme.tabular

/** The running sync: how far, how fast, and which files right now. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SyncProgress(state: HomeState, formats: Formats) {
    val sync = state.sync
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.padding(top = 8.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(sync.phase.label), style = MaterialTheme.typography.titleMedium)
            val track = MaterialTheme.colorScheme.surfaceContainerHighest
            val bar = MaterialTheme.colorScheme.tertiary
            if (sync.phase == SyncPhase.TRANSFERRING && sync.bytesTotal > 0) {
                LinearWavyProgressIndicator({ sync.bytesDone.toFloat() / sync.bytesTotal }, Modifier.fillMaxWidth(), bar, track)
            } else {
                LinearWavyProgressIndicator(Modifier.fillMaxWidth(), bar, track)
            }
            if (sync.filesTotal > 0) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.semantics(true) {}) {
                    Figure(stringResource(R.string.home_files_of, formats.count(sync.filesDone), formats.count(sync.filesTotal)))
                    if (sync.bytesPerSecond > 0) Figure(formats.speed(sync.bytesPerSecond))
                    timeLeft(sync.bytesDone, sync.bytesTotal, sync.bytesPerSecond)?.let { Figure(formats.remaining(it)) }
                }
            }
            sync.transfers.forEach { FileProgress(it, formats) }
            if (sync.queued.isNotEmpty()) {
                val next = state.pairNames[sync.queued.first()]?.displayName().orEmpty()
                val more = sync.queued.size - 1
                Text(
                    if (more == 0) stringResource(R.string.home_then, next) else pluralStringResource(R.plurals.home_then_more, more, next, more),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Figure(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium.tabular, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun FileProgress(file: ActiveTransfer, formats: Formats) {
    Row(Modifier.fillMaxWidth().semantics(true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(
            painterResource(if (file.upload) R.drawable.ic_upload else R.drawable.ic_download),
            stringResource(if (file.upload) R.string.event_uploading else R.string.event_downloading),
            Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(fileText(RelPath.name(file.path)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        if (file.total > 0) Text(formats.percent(file.bytes.toFloat() / file.total), style = MaterialTheme.typography.bodyMedium.tabular)
    }
}
