package com.riyadm.syncpipit.ui.main.review

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.ui.components.ConfirmDialog
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.ScreenPadding
import com.riyadm.syncpipit.ui.components.fileText
import com.riyadm.syncpipit.ui.components.isLargeText
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.rememberFormats
import com.riyadm.syncpipit.ui.components.rememberNow
import com.riyadm.syncpipit.ui.components.windowWidth
import com.riyadm.syncpipit.ui.main.activity.rowShape
import com.riyadm.syncpipit.ui.main.common.displayName

/** Files that sync deleted or replaced and that can still be brought back. */
@Composable
fun TrashScreen(nav: Navigator) {
    val app = LocalApp.current
    val messages = LocalMessages.current
    val resources = LocalResources.current
    val formats = rememberFormats()
    val now by rememberNow(60_000)
    val items by app.trash.items.collectAsStateWithLifecycle(null)
    val pairs by app.pairs.pairs.collectAsStateWithLifecycle(emptyList())
    val settings by app.settings.settings.collectAsStateWithLifecycle(null)
    var pairId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<List<TrashItem>?>(null) }

    val all = items
    val shown = all?.filter { pairId == null || it.pairId == pairId }.orEmpty()
    val used = pairs.filter { pair -> all.orEmpty().any { it.pairId == pair.id } }
    PipitScreen(
        title = stringResource(R.string.trash_title),
        onBack = nav::back,
        spacing = 0.dp,
        actions = { if (shown.isNotEmpty()) TrashMenu { deleting = shown } },
    ) {
        if (all == null) return@PipitScreen
        if (all.isEmpty()) {
            item { EmptyState(painterResource(R.drawable.ic_restore), stringResource(R.string.trash_none), stringResource(R.string.trash_none_text)) }
            return@PipitScreen
        }
        item(key = "intro") {
            val days = settings?.safety?.trashDays ?: 30
            Text(
                formats.plural(R.plurals.trash_text, days),
                Modifier.pipitItem().padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (used.size > 1) {
            item(key = "filter") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = ScreenPadding).padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
                    FilterChip(pairId == null, { pairId = null }, { Text(stringResource(R.string.activity_all_folders)) })
                    used.forEach { pair -> FilterChip(pairId == pair.id, { pairId = pair.id }, { Text(pair.displayName(), maxLines = 1) }) }
                }
            }
        }
        itemsIndexed(shown, key = { _, item -> item.id }) { index, item ->
            val name = RelPath.name(item.originalPath)
            Surface(Modifier.pipitItem(), rowShape(index, shown.size), MaterialTheme.colorScheme.surfaceContainerLow) {
                TrashRow(
                    item, formats, now,
                    onRestore = { messages?.launch(resources.getString(R.string.trash_restored_one, name)) { app.sync.restoreFromTrash(listOf(item)) } },
                    onDelete = { deleting = listOf(item) },
                )
            }
        }
    }
    deleting?.let { doomed ->
        ConfirmDialog(
            title = formats.plural(R.plurals.trash_delete_title, doomed.size),
            text = stringResource(R.string.trash_delete_text),
            confirm = stringResource(R.string.trash_delete_confirm),
            onConfirm = { messages?.launch { app.sync.emptyTrash(doomed) } },
            onDismiss = { deleting = null },
            destructive = true,
        )
    }
}

@Composable
private fun TrashMenu(onDeleteAll: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.main_more_options)) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.trash_empty_action)) }, { open = false; onDeleteAll() }, leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null) })
        }
    }
}

@Composable
private fun TrashRow(item: TrashItem, formats: Formats, now: Long, onRestore: () -> Unit, onDelete: () -> Unit) {
    val name = fileText(RelPath.name(item.originalPath))
    val below = isLargeText() || windowWidth() < 360.dp
    val buttons: @Composable () -> Unit = {
        Row {
            IconButton(onRestore) { Icon(painterResource(R.drawable.ic_restore), stringResource(R.string.trash_restore, name)) }
            IconButton(onDelete) { Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.trash_delete, name)) }
        }
    }
    Column(horizontalAlignment = Alignment.End) {
        PipitRow(
            title = fileText(item.originalPath),
            summary = stringResource(
                when {
                    item.onDevice -> if (item.replaced) R.string.trash_replaced_device else R.string.trash_deleted_device
                    else -> if (item.replaced) R.string.trash_replaced_remote else R.string.trash_deleted_remote
                },
            ) + "\n" + stringResource(R.string.trash_when_size, formats.ago(item.removedAt, now), formats.size(item.size)),
            icon = painterResource(if (item.onDevice) R.drawable.ic_smartphone else R.drawable.ic_cloud),
            trailing = if (below) null else buttons,
        )
        if (below) buttons()
    }
}
