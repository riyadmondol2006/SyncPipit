package com.riyadm.syncpipit.ui.main.folders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.ChoiceDialog
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.rememberFormats
import com.riyadm.syncpipit.ui.components.rememberNow
import com.riyadm.syncpipit.ui.lock.rememberProtected
import com.riyadm.syncpipit.ui.main.common.PairFacts
import com.riyadm.syncpipit.ui.main.common.pairFacts
import com.riyadm.syncpipit.ui.main.common.status
import com.riyadm.syncpipit.ui.main.shell.LocalHasSecondPane
import com.riyadm.syncpipit.ui.main.shell.ScrollUpOnReselect
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

class FoldersModel(app: AppContainer) : ViewModel() {
    val pairs: StateFlow<List<PairFacts>?> = app.pairFacts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun FoldersScreen(nav: Navigator) {
    val app = LocalApp.current
    val messages = LocalMessages.current
    val model = viewModel { FoldersModel(app) }
    val loaded by model.pairs.collectAsStateWithLifecycle()
    val sync by app.sync.state.collectAsStateWithLifecycle()
    val formats = rememberFormats()
    val now by rememberNow()
    val list = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val beside = LocalHasSecondPane.current
    ScrollUpOnReselect(Route.Folders, list)

    // The order under the finger; the stored order follows when the finger lifts.
    var order by remember { mutableStateOf(emptyList<PairFacts>()) }
    val reorder = rememberReorderableLazyListState(list) { from, to ->
        order = order.toMutableList().apply { add(indexOfFirst { it.pair.id == to.key }, removeAt(indexOfFirst { it.pair.id == from.key })) }
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }
    LaunchedEffect(loaded, reorder.isAnyItemDragging) { if (!reorder.isAnyItemDragging) loaded?.let { order = it } }
    val protect = rememberProtected()
    val store = { ids: List<String> -> protect { messages?.launch { app.pairs.reorder(ids) } } }

    val expanded by remember { derivedStateOf { list.firstVisibleItemIndex == 0 } }
    val pairs = loaded
    PipitScreen(
        title = stringResource(R.string.tab_folders),
        listState = list,
        floatingActionButton = {
            if (!pairs.isNullOrEmpty()) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.pair_new)) },
                    icon = { Icon(painterResource(R.drawable.ic_add), if (expanded) null else stringResource(R.string.pair_new)) },
                    onClick = { nav.open(Route.PairEditor()) },
                    expanded = expanded,
                )
            }
        },
    ) {
        when {
            pairs == null -> item { Box(Modifier.fillMaxWidth().heightIn(min = 240.dp), Alignment.Center) { CircularProgressIndicator() } }
            pairs.isEmpty() -> item { NoPairs(nav) }
            else -> {
                items(order.ifEmpty { pairs }, key = { it.pair.id }) { facts ->
                    val pair = facts.pair
                    ReorderableItem(reorder, key = pair.id) { dragging ->
                        val up = stringResource(R.string.pair_move_up)
                        val down = stringResource(R.string.pair_move_down)
                        // Dragging is not possible with TalkBack or a keyboard. The order must not be read inside the semantics
                        // block: it can change after the card has left the screen, and Compose then crashes on it.
                        val ids = order.map { it.pair.id }
                        val at = ids.indexOf(pair.id)
                        val moves = listOfNotNull(
                            if (at > 0) CustomAccessibilityAction(up) { store(ids.moved(at, at - 1)); true } else null,
                            if (at in 0 until ids.lastIndex) CustomAccessibilityAction(down) { store(ids.moved(at, at + 1)); true } else null,
                        )
                        PairCard(
                            facts = facts,
                            status = facts.status(sync),
                            formats = formats,
                            now = now,
                            selected = beside && (nav.current as? Route.PairDetail)?.pairId == pair.id,
                            lifted = dragging,
                            onOpen = {
                                val detail = Route.PairDetail(pair.id)
                                if (beside && nav.current is Route.PairDetail) nav.replaceTop(detail) else nav.open(detail)
                            },
                            onEnable = { on -> protect { messages?.launch { app.setPairEnabled(pair.id, on) } } },
                            modifier = Modifier.pipitItem().semantics { customActions = moves },
                        ) {
                            if (pairs.size > 1) {
                                IconButton(
                                    onClick = {},
                                    modifier = Modifier.draggableHandle(
                                        onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) },
                                        onDragStopped = {
                                            haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                            store(order.map { it.pair.id })
                                        },
                                    ).semantics { hideFromAccessibility() },
                                ) { Icon(painterResource(R.drawable.ic_drag), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            PairMenu(pair, nav, onDeleted = { if (beside && (nav.current as? Route.PairDetail)?.pairId == pair.id) nav.back() })
                        }
                    }
                }
                // Room to scroll the last card clear of the button.
                item(key = "end") { Box(Modifier.heightIn(min = 64.dp)) }
            }
        }
    }
}

private fun List<String>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

@Composable
private fun NoPairs(nav: Navigator) {
    val app = LocalApp.current
    val messages = LocalMessages.current
    val accounts by app.accounts.accounts.collectAsStateWithLifecycle(emptyList())
    var choosing by rememberSaveable { mutableStateOf(false) }
    val made = stringResource(R.string.folders_test_made)
    val protect = rememberProtected()
    val create = { accountId: String ->
        protect {
            messages?.launch(made) {
                val pair = app.sync.createTestPair(accountId)
                nav.open(Route.PairDetail(pair.id))
            }
        }
    }

    EmptyState(painterResource(R.drawable.ic_folder_open), stringResource(R.string.folders_empty), stringResource(R.string.folders_empty_text)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ nav.open(Route.PairEditor()) }) { Text(stringResource(R.string.pair_create)) }
            OutlinedButton({
                when (accounts.size) {
                    0 -> nav.open(Route.ChooseProvider)
                    1 -> create(accounts.single().id)
                    else -> choosing = true
                }
            }) { Text(stringResource(R.string.folders_test)) }
            Text(
                stringResource(R.string.folders_test_text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
    if (choosing) {
        ChoiceDialog(stringResource(R.string.folders_test_where), accounts.map { it.id to it.name }, null, { create(it) }, { choosing = false })
    }
}
