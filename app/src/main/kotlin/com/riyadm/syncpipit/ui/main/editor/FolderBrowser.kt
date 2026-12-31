package com.riyadm.syncpipit.ui.main.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.MessageHost
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.TextDialog
import com.riyadm.syncpipit.ui.components.advice
import com.riyadm.syncpipit.ui.components.besideBars
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.sentence

sealed interface Listing {
    data object Loading : Listing
    data class Folders(val names: List<String>) : Listing
    data class Failed(val error: SyncError) : Listing

    /** A device folder that Android does not open for other apps. */
    data object Locked : Listing
}

/** One step of the path; [open] goes there. */
class Crumb(val label: String, val open: () -> Unit)

/**
 * The folder picker for both sides: where you are, what is in it, and one button to take it. [onUp] is null at the top,
 * where Back closes the picker. [entrance], if given, is shown instead of a listing: the place where the user picks a storage.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderBrowser(
    title: String,
    crumbs: List<Crumb>,
    listing: Listing,
    onOpen: (String) -> Unit,
    onUp: (() -> Unit)?,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    choose: String,
    onChoose: (() -> Unit)?,
    onCreate: ((String) -> Unit)?,
    entrance: (LazyListScope.() -> Unit)? = null,
) {
    var naming by rememberSaveable { mutableStateOf(false) }
    BackHandler { (onUp ?: onClose)() }
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(title, Modifier.semantics { heading() }) },
                    navigationIcon = { IconButton(onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.picker_close)) } },
                    actions = {
                        if (onCreate != null) IconButton({ naming = true }) { Icon(painterResource(R.drawable.ic_create_folder), stringResource(R.string.picker_new_folder)) }
                    },
                )
                Crumbs(crumbs)
            }
        },
        bottomBar = {
            if (onChoose != null) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Box(
                        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(vertical = 12.dp),
                        Alignment.Center,
                    ) { Button(onChoose, Modifier.pipitItem().heightIn(min = 52.dp)) { Text(choose) } }
                }
            }
        },
        snackbarHost = { MessageHost() },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { insets ->
        LazyColumn(Modifier.fillMaxSize().besideBars(insets), contentPadding = insets.plusBottom(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (entrance != null) {
                entrance()
                return@LazyColumn
            }
            when (listing) {
                Listing.Loading -> item { Box(Modifier.fillMaxWidth().heightIn(min = 200.dp), Alignment.Center) { CircularProgressIndicator() } }
                is Listing.Failed -> item {
                    EmptyState(painterResource(R.drawable.ic_cloud_off), stringResource(listing.error.kind.sentence), stringResource(listing.error.kind.advice)) {
                        TextButton(onRetry) { Text(stringResource(R.string.main_retry)) }
                    }
                }
                Listing.Locked -> item { EmptyState(painterResource(R.drawable.ic_lock), stringResource(R.string.picker_locked), stringResource(R.string.picker_locked_text)) }
                is Listing.Folders -> {
                    if (listing.names.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.picker_empty),
                                Modifier.pipitItem().padding(vertical = 32.dp, horizontal = 8.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(listing.names, key = { it }) { name ->
                        PipitRow(name, Modifier.pipitItem(), icon = painterResource(R.drawable.ic_folder), onClick = { onOpen(name) })
                    }
                }
            }
        }
    }
    if (naming && onCreate != null) {
        val bad = stringResource(R.string.picker_bad_name)
        TextDialog(
            title = stringResource(R.string.picker_new_folder),
            label = stringResource(R.string.picker_folder_name),
            confirm = stringResource(R.string.main_create),
            onConfirm = onCreate,
            onDismiss = { naming = false },
            problem = { name -> bad.takeIf { name.isNotEmpty() && ('/' in name || !RelPath.isValidOnDevice(name)) } },
        )
    }
}

@Composable
private fun PaddingValues.plusBottom() = PaddingValues(top = calculateTopPadding() + 4.dp, bottom = calculateBottomPadding() + 16.dp)

@Composable
private fun Crumbs(crumbs: List<Crumb>) {
    if (crumbs.isEmpty()) return
    val scroll = rememberScrollState()
    // The end of the path is where the user is.
    LaunchedEffect(crumbs.size, scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp), Arrangement.Start, Alignment.CenterVertically) {
        crumbs.forEachIndexed { index, crumb ->
            if (index > 0) Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            val here = index == crumbs.lastIndex
            TextButton(crumb.open, enabled = !here, colors = ButtonDefaults.textButtonColors(disabledContentColor = MaterialTheme.colorScheme.onSurface), contentPadding = PaddingValues(horizontal = 8.dp)) { Text(crumb.label, maxLines = 1) }
        }
    }
}
