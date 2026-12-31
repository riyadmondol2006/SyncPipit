package com.riyadm.syncpipit.ui.accounts

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.pipitItem
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
fun AccountsScreen(nav: Navigator) {
    val app = LocalApp.current
    val stored by app.accounts.accounts.collectAsStateWithLifecycle(null)
    val accounts = stored ?: return PipitScreen(stringResource(R.string.accounts_title), onBack = nav::back) {}
    LaunchedEffect(accounts.map { it.id }) { supervisorScope { accounts.forEach { launch { refreshAccount(app, it.id) } } } }

    // While a card is dragged the screen shows its own order; it is saved when the finger lifts.
    var dragged by remember { mutableStateOf<List<String>?>(null) }
    val order = dragged
    val shown = if (order == null) accounts.sortedBy { it.position } else accounts.sortedBy { order.indexOf(it.id) }
    fun save(ids: List<String>) {
        appScope.launch {
            app.accounts.reorder(ids)
            dragged = null
        }
    }

    val list = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val reorder = rememberReorderableLazyListState(list) { from, to ->
        dragged = shown.map { it.id }.toMutableList().apply { add(indexOf(to.key as String), removeAt(indexOf(from.key as String))) }
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }

    PipitScreen(
        stringResource(R.string.accounts_title),
        onBack = nav::back,
        listState = list,
        floatingActionButton = {
            if (accounts.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    { Text(stringResource(R.string.accounts_add)) }, { Icon(painterResource(R.drawable.ic_add), null) }, { nav.open(Route.ChooseProvider) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            }
        },
    ) {
        items(shown, { it.id }) { account ->
            ReorderableItem(reorder, account.id) { dragging ->
                val ids = shown.map { it.id }
                val index = ids.indexOf(account.id)
                val up = stringResource(R.string.move_up)
                val down = stringResource(R.string.move_down)
                val moves = buildList {
                    if (index > 0) add(CustomAccessibilityAction(up) { save(ids.moved(index, index - 1)); true })
                    if (index < ids.lastIndex) add(CustomAccessibilityAction(down) { save(ids.moved(index, index + 1)); true })
                }
                AccountCard(
                    account, app.connector.provider(account.providerId), dragging,
                    onOpen = { nav.open(Route.AccountEditor(account.id)) },
                    onReconnect = { nav.open(Route.Connect(account.providerId, account.id)) },
                    modifier = Modifier.pipitItem().semantics { customActions = moves },
                    handle = if (ids.size < 2) null else ({
                        IconButton({}, Modifier.draggableHandle(onDragStopped = { dragged?.let(::save) })) {
                            Icon(painterResource(R.drawable.ic_drag), stringResource(R.string.drag_to_sort), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }),
                )
            }
        }
        // The last card can be scrolled out from under the button.
        if (accounts.isNotEmpty()) item { Spacer(Modifier.height(64.dp)) }
        if (accounts.isEmpty()) {
            item {
                EmptyState(painterResource(R.drawable.ic_cloud), stringResource(R.string.accounts_empty), stringResource(R.string.accounts_empty_text), Modifier.pipitItem()) {
                    Button({ nav.open(Route.ChooseProvider) }) { Text(stringResource(R.string.accounts_add)) }
                }
            }
        }
    }
}

private fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }

@Composable
private fun AccountCard(
    account: Account,
    spec: ProviderSpec,
    dragging: Boolean,
    onOpen: () -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier,
    handle: (@Composable () -> Unit)?,
) {
    val elevation by animateDpAsState(if (dragging) 6.dp else 0.dp)
    Surface(onOpen, modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = elevation) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProviderMark(spec, size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(account.name, style = MaterialTheme.typography.titleMedium)
                    if (account.subtitle.isNotEmpty()) Text(account.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                handle?.invoke()
            }
            account.quota?.let { QuotaBar(it, Modifier.fillMaxWidth()) }
            // Only what needs attention gets a label; a connected account speaks for itself.
            if (account.status != AccountStatus.CONNECTED) {
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    AccountPill(account.status)
                    if (account.status == AccountStatus.SIGN_IN_REQUIRED) FilledTonalButton(onReconnect) { Text(stringResource(R.string.account_reconnect)) }
                }
            }
        }
    }
}
