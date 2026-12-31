package com.riyadm.syncpipit.ui.main.activity

import android.content.ClipData
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.ProviderGroup
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.ConfirmDialog
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.advice
import com.riyadm.syncpipit.ui.components.fileText
import com.riyadm.syncpipit.ui.components.sentence
import com.riyadm.syncpipit.ui.lock.rememberProtected
import com.riyadm.syncpipit.ui.main.common.Fact
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.fixFor
import com.riyadm.syncpipit.ui.main.common.label
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Everything known about one event, and what can be done with its file. [pair] is null once the pair was deleted. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventSheet(event: SyncEvent, pair: FolderPair?, formats: Formats, nav: Navigator, onDismiss: () -> Unit) {
    // Before Android 11 the sheet's own window does not know about the navigation bar.
    val bars = WindowInsets.navigationBars
    ModalBottomSheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp).windowInsetsPadding(bars)) {
            Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(event.type.icon), null, Modifier.padding(top = 4.dp), tint = event.type.color())
                    Text(event.sentence(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                }
                event.error?.let { Problem(it, pair, nav, onDismiss) }
                event.skip?.let { Text(stringResource(it.label), style = MaterialTheme.typography.bodyLarge) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (event.path.isNotEmpty()) {
                        Text(stringResource(R.string.event_path), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SelectionContainer { Text(event.path, style = MaterialTheme.typography.bodyMedium) }
                    }
                    if (pair != null) Fact(stringResource(R.string.event_pair), pair.displayName())
                    if (event.size > 0) Fact(stringResource(R.string.event_size), formats.size(event.size))
                    Fact(stringResource(R.string.event_time), stringResource(R.string.fmt_date_time, formats.date(event.time), formats.clockSeconds(event.time)))
                }
            }
            if (event.path.isNotEmpty()) FileActions(event, pair, nav, onDismiss)
        }
    }
}

@Composable
private fun Problem(error: SyncError, pair: FolderPair?, nav: Navigator, onDismiss: () -> Unit) {
    var raw by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(error.kind.sentence), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(error.kind.advice), style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fixFor(error.kind, pair, nav)?.let { TextButton({ onDismiss(); it.go() }) { Text(it.label) } }
            if (error.detail.isNotBlank()) {
                TextButton({ raw = !raw }) { Text(stringResource(if (raw) R.string.event_hide_detail else R.string.event_show_detail)) }
            }
        }
        AnimatedVisibility(raw, enter = fadeIn(tween(180)), exit = ExitTransition.None) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.small) {
                SelectionContainer {
                    Text(error.detail, Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                }
            }
        }
    }
}

/** Where the device copy stands; the actions depend on it. */
private sealed interface Local {
    data object Looking : Local
    data object Missing : Local
    class Here(val file: DeviceFile) : Local
}

@Composable
private fun FileActions(event: SyncEvent, pair: FolderPair?, nav: Navigator, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val messages = LocalMessages.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val protect = rememberProtected()
    val files = remember(app, context) { EventFiles(context.applicationContext, app) }
    val trash by app.trash.items.collectAsStateWithLifecycle(emptyList())
    val conflicts by app.conflicts.conflicts.collectAsStateWithLifecycle(emptyList())
    var local by remember(event.id) { mutableStateOf<Local>(Local.Looking) }
    var busy by remember { mutableStateOf<Int?>(null) }
    var linking by remember { mutableStateOf(false) }
    LaunchedEffect(event.id, pair) { local = pair?.let { files.onDevice(it, event.path) }?.let(Local::Here) ?: Local.Missing }

    /** Work that only matters while the sheet is open; it stops when the sheet closes. */
    fun work(label: Int, block: suspend () -> Unit) {
        scope.launch {
            busy = label
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onDismiss()
                messages?.show((e as? SyncException)?.error ?: SyncError(ErrorKind.UNKNOWN, e.toString()))
            } finally {
                busy = null
            }
        }
    }

    // From Android 13 the system confirms every copy itself.
    val copied = if (Build.VERSION.SDK_INT < 33) stringResource(R.string.event_copied) else null
    val copy: (String) -> Unit = { text ->
        onDismiss()
        messages?.launch(copied) { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(RelPath.name(event.path), text))) }
    }

    Column(Modifier.padding(top = 12.dp)) {
        if (conflicts.any { it.pairId == event.pairId && it.path == event.path }) {
            ActionRow(R.string.event_settle, R.drawable.ic_conflict, busy) { onDismiss(); nav.open(Route.Conflicts) }
        }
        when (val state = local) {
            Local.Looking -> Unit
            is Local.Here -> {
                ActionRow(R.string.event_open, R.drawable.ic_open_in, busy) { if (!state.file.open(context)) messages?.show(resources.getString(R.string.event_no_app)) }
                ActionRow(R.string.event_share, R.drawable.ic_share, busy) { state.file.share(context) }
            }
            Local.Missing -> if (pair != null && event.mayBeOnRemote(pair)) {
                ActionRow(R.string.event_fetch, R.drawable.ic_cloud_download, busy, stringResource(R.string.event_fetch_text)) {
                    work(R.string.event_fetch) {
                        val file = files.fetch(pair, event)
                        local = Local.Here(file)
                        if (!file.open(context)) messages?.show(resources.getString(R.string.event_no_app))
                    }
                }
            }
        }
        event.previousCopy(trash)?.let { item ->
            val restored = stringResource(R.string.trash_restored_one, fileText(RelPath.name(item.originalPath)))
            ActionRow(R.string.event_restore, R.drawable.ic_restore, busy) {
                protect {
                    onDismiss()
                    messages?.launch(restored) { app.sync.restoreFromTrash(listOf(item)) }
                }
            }
        }
        ActionRow(R.string.event_copy_path, R.drawable.ic_copy, busy) { copy(event.path) }
        if (pair != null && event.mayHaveLink(pair, rememberProviderGroup(pair))) {
            ActionRow(R.string.event_link, R.drawable.ic_link, busy) { protect { linking = true } }
        }
    }

    if (linking && pair != null) {
        val none = stringResource(R.string.event_link_none)
        ConfirmDialog(
            title = stringResource(R.string.event_link_title),
            text = stringResource(R.string.event_link_text, fileText(RelPath.name(event.path))),
            confirm = stringResource(R.string.event_link_confirm),
            onConfirm = {
                work(R.string.event_link) {
                    val link = files.publicLink(pair, event)
                    if (link != null) copy(link) else { onDismiss(); messages?.show(none) }
                }
            },
            onDismiss = { linking = false },
        )
    }
}

@Composable
private fun rememberProviderGroup(pair: FolderPair): ProviderGroup {
    val app = LocalApp.current
    val accounts by app.accounts.accounts.collectAsStateWithLifecycle(emptyList())
    // Until the account is loaded, act as if it had no links rather than offer something that may not exist.
    val account = accounts.find { it.id == pair.accountId } ?: return ProviderGroup.NETWORK
    return app.connector.provider(account.providerId).group
}

@Composable
private fun ActionRow(label: Int, @DrawableRes icon: Int, busy: Int?, summary: String? = null, onClick: () -> Unit) {
    PipitRow(
        stringResource(label),
        Modifier.padding(horizontal = 8.dp),
        summary = summary,
        icon = painterResource(icon),
        enabled = busy == null || busy == label,
        onClick = { if (busy == null) onClick() },
        trailing = if (busy == label) { { CircularProgressIndicator(Modifier.size(24.dp)) } } else null,
    )
}
