package com.riyadm.syncpipit.ui.main.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.ui.components.ButtonPair
import com.riyadm.syncpipit.ui.components.ConfirmDialog
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.advice
import com.riyadm.syncpipit.ui.components.fileText
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.rememberFormats
import com.riyadm.syncpipit.ui.components.sentence
import com.riyadm.syncpipit.ui.components.windowHeight
import com.riyadm.syncpipit.ui.main.activity.rowShape
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.fixFor
import com.riyadm.syncpipit.ui.main.common.heldText
import com.riyadm.syncpipit.ui.main.common.label
import com.riyadm.syncpipit.ui.main.home.rememberSyncNow
import com.riyadm.syncpipit.ui.theme.tabular

/** What the next sync would do. Nothing changes until the user says so here. */
@Composable
fun PreviewScreen(pairId: String, nav: Navigator) {
    val app = LocalApp.current
    val model = viewModel { PreviewModel(app, pairId) }
    val state by model.state.collectAsStateWithLifecycle()
    val formats = rememberFormats()
    var only by rememberSaveable { mutableStateOf<PlanGroup?>(null) }

    val ready = state as? PreviewState.Ready
    PipitScreen(
        title = stringResource(R.string.preview_title),
        onBack = nav::back,
        spacing = 0.dp,
        actions = {
            if (state !is PreviewState.Loading) IconButton(model::load) { Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.preview_refresh)) }
        },
        bottomBar = { if (ready != null) Decision(ready, formats, nav) },
    ) {
        when (val now = state) {
            PreviewState.Loading -> item { Working(Modifier.pipitItem()) }
            PreviewState.Gone -> item { EmptyState(painterResource(R.drawable.ic_folder), stringResource(R.string.pair_gone), stringResource(R.string.pair_gone_text)) }
            is PreviewState.Failed -> item {
                EmptyState(painterResource(R.drawable.ic_sync_problem), stringResource(now.error.kind.sentence), stringResource(now.error.kind.advice)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Button(model::load) { Text(stringResource(R.string.main_retry)) }
                        fixFor(now.error.kind, now.pair, nav)?.let { TextButton(it.go) { Text(it.label) } }
                    }
                }
            }
            is PreviewState.Ready -> plan(now, only.takeIf { it in now.groups }, formats) { only = it }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Working(modifier: Modifier) {
    Column(modifier.padding(top = 24.dp), Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.preview_working), style = MaterialTheme.typography.titleLarge)
        LinearWavyProgressIndicator(Modifier.fillMaxWidth(), MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.surfaceContainerHighest)
        Text(stringResource(R.string.preview_working_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun LazyListScope.plan(state: PreviewState.Ready, only: PlanGroup?, formats: Formats, onOnly: (PlanGroup?) -> Unit) {
    item(key = "summary") {
        Column(Modifier.pipitItem().padding(bottom = 8.dp), Arrangement.spacedBy(12.dp)) {
            Column {
                Text(state.pair.displayName(), style = MaterialTheme.typography.headlineSmall)
                Text(summary(state, formats), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.pair.hold?.takeIf { PlanGroup.HELD in state.groups }?.let {
                Notice(heldText(it), Tone.WARNING, title = stringResource(R.string.preview_held_title), icon = painterResource(R.drawable.ic_shield))
            }
            if (state.groups.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.groups.forEach { (group, rows) ->
                        FilterChip(
                            selected = only == group,
                            onClick = { onOnly(group.takeIf { only != group }) },
                            label = { Text(stringResource(R.string.preview_chip, stringResource(group.label), formats.count(rows.size))) },
                            leadingIcon = { Icon(painterResource(group.icon), null, Modifier.size(18.dp), tint = if (group.removes) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
                        )
                    }
                }
            }
        }
    }
    if (state.groups.isEmpty()) {
        item(key = "nothing") { EmptyState(painterResource(R.drawable.ic_check_circle), stringResource(R.string.preview_nothing), stringResource(R.string.preview_nothing_text)) }
    }
    state.groups.filterKeys { only == null || it == only }.forEach { (group, rows) ->
        item(key = group.name, contentType = "heading") {
            Text(
                stringResource(R.string.preview_chip, stringResource(group.label), formats.count(rows.size)),
                Modifier.pipitItem().padding(start = 4.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
                color = if (group.removes) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // By position: the same path can appear twice, for example as a duplicate on the service.
        itemsIndexed(rows, key = { index, _ -> "${group.name}$index" }, contentType = { _, _ -> "row" }) { index, row ->
            Surface(Modifier.pipitItem(), rowShape(index, rows.size), MaterialTheme.colorScheme.surfaceContainerLow) { PlanLine(row, group, formats) }
        }
    }
}

@Composable
private fun summary(state: PreviewState.Ready, formats: Formats): String = listOfNotNull(
    if (state.bytesUp > 0) stringResource(R.string.preview_up, formats.size(state.bytesUp)) else null,
    if (state.bytesDown > 0) stringResource(R.string.preview_down, formats.size(state.bytesDown)) else null,
    if (state.same > 0) formats.plural(R.plurals.preview_same, state.same) else null,
).joinToString(" · ")

@Composable
private fun PlanLine(row: PlanRow, group: PlanGroup, formats: Formats) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Icon(painterResource(group.icon), null, Modifier.size(20.dp), tint = if (group.removes) MaterialTheme.colorScheme.error else quiet)
        Column(Modifier.weight(1f)) {
            Text(fileText(RelPath.name(row.path)), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val folder = RelPath.parent(row.path)
            if (folder.isNotEmpty()) Text(fileText(folder), style = MaterialTheme.typography.bodyMedium, color = quiet, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            row.note?.let { Text(it.text(group), style = MaterialTheme.typography.bodyMedium, color = quiet, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (row.size > 0) Text(formats.size(row.size), style = MaterialTheme.typography.bodyMedium.tabular, color = quiet)
    }
}

@Composable
private fun PlanNote.text(group: PlanGroup): String = when (this) {
    is PlanNote.Text -> stringResource(id)
    is PlanNote.Why -> stringResource(reason.label)
    is PlanNote.From -> stringResource(if (group == PlanGroup.UPLOAD) R.string.plan_goes_to else R.string.plan_was_at, fileText(path))
}

@Composable
private fun Decision(state: PreviewState.Ready, formats: Formats, nav: Navigator) {
    val app = LocalApp.current
    val messages = LocalMessages.current
    val syncNow = rememberSyncNow()
    val pair = state.pair
    val held = PlanGroup.HELD in state.groups
    var deleting by rememberSaveable { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(top = 12.dp, bottom = 8.dp),
            Alignment.Center,
        ) {
            val tall = Modifier.heightIn(min = 52.dp)
            if (held) {
                Choice(
                    { width ->
                        ButtonPair(
                            width,
                            { size ->
                                Button({ deleting = true }, size, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) {
                                    Text(stringResource(R.string.preview_delete), textAlign = TextAlign.Center)
                                }
                            },
                            { size ->
                                FilledTonalButton({ nav.back(); messages?.launch { app.sync.restoreMissing(pair.id) } }, size) {
                                    Text(stringResource(R.string.preview_copy_back), textAlign = TextAlign.Center)
                                }
                            },
                        )
                    },
                    { TextButton(nav::back) { Text(stringResource(R.string.preview_later)) } },
                )
            } else if (!pair.reviewed || pair.hold != null) {
                Choice(
                    { width ->
                        Button(
                            {
                                if (state.deletesOnDevice + state.deletesOnRemote > 0) deleting = true
                                else { nav.back(); messages?.launch { app.sync.approve(pair.id) } }
                            },
                            width.then(tall),
                        ) { Text(stringResource(R.string.preview_start), textAlign = TextAlign.Center) }
                    },
                    { TextButton(nav::back) { Text(stringResource(R.string.preview_not_now)) } },
                )
            } else if (state.groups.isNotEmpty()) {
                Choice(
                    { width -> Button({ nav.back(); syncNow(listOf(pair.id)) }, width.then(tall)) { Text(stringResource(R.string.home_sync_now)) } },
                    { TextButton(nav::back) { Text(stringResource(R.string.preview_not_now)) } },
                )
            } else {
                Button(nav::back, tall.pipitItem()) { Text(stringResource(R.string.main_close)) }
            }
        }
    }
    if (deleting) {
        val lines = listOfNotNull(
            if (state.deletesOnDevice > 0) formats.plural(R.plurals.preview_delete_device, state.deletesOnDevice) else null,
            if (state.deletesOnRemote > 0) formats.plural(R.plurals.preview_delete_remote, state.deletesOnRemote) else null,
            stringResource(R.string.preview_delete_text),
        )
        ConfirmDialog(
            title = stringResource(R.string.preview_delete_title),
            text = lines.joinToString("\n\n"),
            confirm = stringResource(R.string.preview_delete),
            onConfirm = { nav.back(); messages?.launch { app.sync.approve(pair.id) } },
            onDismiss = { deleting = false },
            destructive = true,
        )
    }
}

/** The answer that does something, and the way out below it, or beside it where height is scarce. */
@Composable
private fun Choice(answer: @Composable (Modifier) -> Unit, later: @Composable () -> Unit) {
    if (windowHeight() < 480.dp) {
        Row(Modifier.pipitItem(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            answer(Modifier.weight(1f))
            later()
        }
    } else {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            answer(Modifier.pipitItem())
            later()
        }
    }
}
