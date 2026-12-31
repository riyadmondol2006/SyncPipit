package com.riyadm.syncpipit.ui.main.activity

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.ConfirmDialog
import com.riyadm.syncpipit.ui.components.ContentMaxWidth
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.MessageHost
import com.riyadm.syncpipit.ui.components.ScreenPadding
import com.riyadm.syncpipit.ui.components.StatusPill
import com.riyadm.syncpipit.ui.components.besideBars
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.rememberFormats
import com.riyadm.syncpipit.ui.components.rememberNow
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.label
import com.riyadm.syncpipit.ui.main.common.look
import com.riyadm.syncpipit.ui.main.shell.ScrollUpOnReselect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/** How many rows before the end the next page is asked for. */
private const val PREFETCH = 60

@Composable
fun ActivityScreen(nav: Navigator) {
    val app = LocalApp.current
    val messages = LocalMessages.current
    val model = viewModel { ActivityModel(app) }
    val query by model.filter.collectAsStateWithLifecycle()
    val page by model.page.collectAsStateWithLifecycle()
    val pairs by model.pairs.collectAsStateWithLifecycle()
    val hideSkipped by model.hideSkipped.collectAsStateWithLifecycle()
    val formats = rememberFormats()
    val list = rememberLazyListState()
    var searching by rememberSaveable { mutableStateOf(false) }
    var clearing by rememberSaveable { mutableStateOf(false) }
    var opened by remember { mutableStateOf<SyncEvent?>(null) }

    ScrollUpOnReselect(Route.Activity, list)
    LoadMore(list, page, model::loadMore)
    // A new filter is a new list; staying in the middle of it would hide the first results.
    val shownQuery = page?.query
    var lastQuery by remember { mutableStateOf(shownQuery) }
    LaunchedEffect(shownQuery) {
        if (lastQuery != null && shownQuery != lastQuery) list.scrollToItem(0)
        lastQuery = shownQuery
    }

    Scaffold(
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
                if (searching) {
                    SearchBar(query.text, { text -> model.set { it.copy(text = text) } }) {
                        searching = false
                        model.set { it.copy(text = "") }
                    }
                } else {
                    TitleBar({ searching = true }, hideSkipped, { hide -> messages?.launch { app.settings.update { it.copy(hideSkippedInActivity = hide) } } }) { clearing = true }
                }
                Filters(query, pairs, model::set)
            }
        },
        snackbarHost = { MessageHost() },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { insets ->
        val shown = page
        when {
            shown == null -> Box(Modifier.fillMaxSize().padding(insets), Alignment.Center) { CircularProgressIndicator() }
            shown.days.isEmpty() -> Nothing(query, Modifier.padding(insets)) {
                searching = false
                model.set { ActivityQuery() }
            }
            else -> Events(shown, pairs, formats, list, insets, onRun = { nav.open(Route.RunDetail(it)) }, onEvent = { opened = it })
        }
    }

    opened?.let { event -> EventSheet(event, pairs.find { it.id == event.pairId }, formats, nav) { opened = null } }
    if (clearing) {
        val done = stringResource(R.string.activity_cleared)
        ConfirmDialog(
            title = stringResource(R.string.activity_clear_title),
            text = stringResource(R.string.activity_clear_text),
            confirm = stringResource(R.string.activity_clear),
            onConfirm = { messages?.launch(done) { app.activity.clear() } },
            onDismiss = { clearing = false },
            destructive = true,
        )
    }
}

/** Asks for the next page shortly before the user reaches the end of [page]. */
@Composable
internal fun LoadMore(list: LazyListState, page: Any?, onLoad: () -> Unit) {
    LaunchedEffect(list, page) {
        snapshotFlow { list.layoutInfo.run { totalItemsCount > 0 && (visibleItemsInfo.lastOrNull()?.index ?: 0) >= totalItemsCount - PREFETCH } }
            .distinctUntilChanged().filter { it }.collect { onLoad() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TitleBar(onSearch: () -> Unit, hideSkipped: Boolean, onHideSkipped: (Boolean) -> Unit, onClear: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text(stringResource(R.string.tab_activity), Modifier.semantics { heading() }) },
        actions = {
            IconButton(onSearch) { Icon(painterResource(R.drawable.ic_search), stringResource(R.string.activity_search)) }
            Box {
                IconButton({ menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.main_more_options)) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(if (hideSkipped) R.string.activity_show_skipped else R.string.activity_hide_skipped)) },
                        onClick = { menu = false; onHideSkipped(!hideSkipped) },
                        leadingIcon = { Icon(painterResource(if (hideSkipped) R.drawable.ic_visibility else R.drawable.ic_visibility_off), null) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.activity_clear)) },
                        onClick = { menu = false; onClear() },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null) },
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(text: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) { if (text.isEmpty()) focus.requestFocus() }
    TopAppBar(
        title = {
            TextField(
                value = text,
                onValueChange = onChange,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text(stringResource(R.string.activity_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = if (text.isEmpty()) null else {
                    { IconButton({ onChange("") }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.activity_search_clear)) } }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions { keyboard?.hide() },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        },
        navigationIcon = { IconButton(onClose) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.activity_search_close)) } },
    )
}

@Composable
private fun Filters(query: ActivityQuery, pairs: List<FolderPair>, set: ((ActivityQuery) -> ActivityQuery) -> Unit) {
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        // Lines up with the list below, but scrolls to the edges of a phone.
        Row(
            Modifier.widthIn(max = ContentMaxWidth + ScreenPadding * 2).fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = ScreenPadding).padding(bottom = 4.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            if (pairs.size > 1) PairChip(query.pairId, pairs) { id -> set { it.copy(pairId = id) } }
            EventGroup.entries.forEach { group ->
                FilterChip(query.group == group, { set { it.copy(group = group) } }, { Text(stringResource(group.label)) })
            }
        }
    }
}

@Composable
private fun PairChip(selected: String?, pairs: List<FolderPair>, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected != null,
            onClick = { open = true },
            label = {
                Text(
                    pairs.find { it.id == selected }?.displayName() ?: stringResource(R.string.activity_all_folders),
                    Modifier.widthIn(max = 160.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(18.dp)) },
            trailingIcon = { Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(18.dp)) },
        )
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.activity_all_folders)) }, { open = false; onSelect(null) })
            HorizontalDivider()
            pairs.forEach { pair ->
                DropdownMenuItem({ Text(pair.displayName(), maxLines = 2, overflow = TextOverflow.Ellipsis) }, { open = false; onSelect(pair.id) })
            }
        }
    }
}

@Composable
private fun Nothing(query: ActivityQuery, modifier: Modifier, onReset: () -> Unit) {
    if (query.isFiltered) {
        EmptyState(painterResource(R.drawable.ic_filter), stringResource(R.string.activity_no_match), stringResource(R.string.activity_no_match_text), modifier) {
            TextButton(onReset) { Text(stringResource(R.string.activity_reset)) }
        }
    } else {
        EmptyState(painterResource(R.drawable.ic_history), stringResource(R.string.activity_empty), stringResource(R.string.activity_empty_text), modifier)
    }
}

@Composable
private fun Events(
    page: ActivityPage,
    pairs: List<FolderPair>,
    formats: Formats,
    list: LazyListState,
    insets: PaddingValues,
    onRun: (Long) -> Unit,
    onEvent: (SyncEvent) -> Unit,
) {
    val names = remember(pairs) { pairs.associate { it.id to it.displayName() } }
    val now by rememberNow(60_000)
    val today = formats.dayOf(now)
    val whole = MaterialTheme.shapes.large
    val flat = CornerSize(0.dp)
    val first = remember(whole) { whole.copy(bottomStart = flat, bottomEnd = flat) }
    val last = remember(whole) { whole.copy(topStart = flat, topEnd = flat) }

    LazyColumn(
        state = list,
        // Below the bar, not behind it, so the day headings have something to stick to.
        modifier = Modifier.fillMaxSize().besideBars(insets).padding(top = insets.calculateTopPadding()),
        contentPadding = PaddingValues(bottom = insets.calculateBottomPadding() + 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        page.days.forEach { day ->
            stickyHeader(day.key, "day") { DayHeading(formats.day(day.date, today)) }
            items(day.rows, key = { it.key }, contentType = { it is ActivityRow.Run }) { row ->
                when (row) {
                    is ActivityRow.Run -> RunHeading(row, names[row.pairId] ?: row.run?.pairName.orEmpty(), formats, if (row.alone) whole else first, { onRun(row.runId) }, Modifier.pipitItem().padding(top = 8.dp))
                    is ActivityRow.Event -> EventRow(row.event, formats, if (row.last) last else RectangleShape, { onEvent(row.event) }, Modifier.pipitItem())
                }
            }
        }
    }
}

@Composable
private fun DayHeading(text: String) {
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface), Alignment.Center) {
        Text(text, Modifier.pipitItem().padding(start = 4.dp, top = 12.dp, bottom = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun RunHeading(row: ActivityRow.Run, name: String, formats: Formats, shape: Shape, onClick: () -> Unit, modifier: Modifier) {
    Surface(onClick, modifier, shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 8.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val run = row.run
                Text(
                    if (run == null) formats.clock(row.time) else stringResource(R.string.run_how_when, stringResource(run.trigger.label), formats.clock(run.startedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            row.run?.let { run -> if (run.result != RunResult.SUCCESS) run.look().let { StatusPill(it.text, it.tone, icon = painterResource(it.icon)) } }
            Icon(painterResource(R.drawable.ic_chevron), stringResource(R.string.run_open), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
