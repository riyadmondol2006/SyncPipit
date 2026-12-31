package com.riyadm.syncpipit.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.ui.settings.RowIcon
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.model.WakeOnLan
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.settings.ChoiceRow
import com.riyadm.syncpipit.ui.settings.ConfirmDialog
import com.riyadm.syncpipit.ui.settings.FootNote
import com.riyadm.syncpipit.ui.settings.InputDialog
import com.riyadm.syncpipit.ui.settings.WifiPickerSheet
import kotlinx.coroutines.launch

@Composable
fun AccountEditorScreen(nav: Navigator, accountId: String) {
    val app = LocalApp.current
    val accounts by app.accounts.accounts.collectAsStateWithLifecycle(null)
    val pairs by app.pairs.pairs.collectAsStateWithLifecycle(emptyList())
    val account = accounts?.find { it.id == accountId }
    val used = pairs.filter { it.accountId == accountId }
    LaunchedEffect(accountId) { refreshAccount(app, accountId, force = true) }
    fun change(change: (Account) -> Account) {
        appScope.launch {
            app.accounts.get(accountId)?.let { app.accounts.save(change(it)) }
            app.sync.reschedule()
        }
    }

    PipitScreen(stringResource(R.string.account_title), onBack = nav::back) {
        // Null while loading, and for a moment after it was removed.
        if (account == null) return@PipitScreen
        val spec = app.connector.provider(account.providerId)
        item { Header(account, Modifier.pipitItem()) }
        if (account.status == AccountStatus.SIGN_IN_REQUIRED) {
            item {
                Notice(stringResource(R.string.account_sign_in_text), Tone.WARNING, Modifier.pipitItem(), icon = painterResource(R.drawable.ic_warning)) {
                    TextButton({ nav.open(Route.Connect(spec.id, accountId)) }) { Text(stringResource(R.string.account_reconnect)) }
                }
            }
        }
        item {
            Section(null, Modifier.pipitItem()) {
                NameRow(account.name) { name -> change { it.copy(name = name) } }
                PipitRow(
                    stringResource(R.string.account_change_sign_in), summary = stringResource(R.string.account_change_sign_in_summary),
                    icon = painterResource(R.drawable.ic_key), onClick = { nav.open(Route.Connect(spec.id, accountId)) },
                )
            }
        }
        item {
            Section(stringResource(R.string.account_connection), Modifier.pipitItem()) {
                WifiRow(account.onlyOnSsids) { names -> change { it.copy(onlyOnSsids = names) } }
                if (spec.supportsSmartChanges) {
                    SwitchRow(
                        stringResource(R.string.smart_changes), account.smartChangeDetection, { on -> change { it.copy(smartChangeDetection = on) } },
                        summary = stringResource(R.string.smart_changes_summary), icon = painterResource(R.drawable.ic_speed),
                    )
                }
            }
        }
        if (spec.isLan) item { WakeSection(account.wakeOnLan, Modifier.pipitItem()) { wake -> change { it.copy(wakeOnLan = wake) } } }
        item {
            Section(stringResource(R.string.account_pairs), Modifier.pipitItem()) {
                used.forEach { pair ->
                    PipitRow(
                        pair.name, summary = pair.remoteRoot.ifEmpty { stringResource(R.string.account_whole) }, icon = painterResource(R.drawable.ic_folder),
                        onClick = { nav.open(Route.PairDetail(pair.id)) }, trailing = { RowIcon(R.drawable.ic_chevron) },
                    )
                }
                PipitRow(stringResource(R.string.account_new_pair), icon = painterResource(R.drawable.ic_create_folder), onClick = { nav.open(Route.PairEditor(accountId = accountId)) })
            }
        }
        item { RemoveAccount(account, used, nav, Modifier.pipitItem()) }
    }
}

@Composable
private fun Header(account: Account, modifier: Modifier) {
    val spec = LocalApp.current.connector.provider(account.providerId)
    Column(modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ProviderMark(spec, size = 56.dp)
            Column(Modifier.weight(1f)) {
                Text(account.name, style = MaterialTheme.typography.headlineSmall)
                val facts = listOf(spec.displayName.takeIf { it != account.name }.orEmpty(), account.subtitle).filter(String::isNotEmpty)
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (account.status != AccountStatus.SIGN_IN_REQUIRED) AccountPill(account.status)
        account.quota?.let { QuotaBar(it, Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun NameRow(name: String, onChange: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    PipitRow(stringResource(R.string.account_name), summary = name, icon = painterResource(R.drawable.ic_edit), onClick = { open = true })
    if (open) {
        InputDialog(
            stringResource(R.string.account_name), stringResource(R.string.account_name), name, stringResource(R.string.action_save),
            { open = false; onChange(it) }, { open = false },
        )
    }
}

@Composable
private fun WifiRow(names: List<String>, onChange: (List<String>) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    PipitRow(
        stringResource(R.string.account_wifi), summary = names.joinToString().ifEmpty { stringResource(R.string.account_wifi_any) },
        icon = painterResource(R.drawable.ic_wifi), onClick = { open = true },
    )
    if (open) WifiPickerSheet(stringResource(R.string.account_wifi), names, onChange) { open = false }
}

private enum class WakeTest { NONE, SENT, FAILED }

@Composable
private fun WakeSection(wake: WakeOnLan?, modifier: Modifier, onChange: (WakeOnLan?) -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var editingMac by rememberSaveable { mutableStateOf(false) }
    var editingBroadcast by rememberSaveable { mutableStateOf(false) }
    var test by remember { mutableStateOf(WakeTest.NONE) }
    Section(stringResource(R.string.wake_title), modifier) {
        SwitchRow(
            stringResource(R.string.wake_switch), wake != null, { on -> if (on) editingMac = true else onChange(null) },
            summary = stringResource(R.string.wake_summary), icon = painterResource(R.drawable.ic_power),
        )
        if (wake != null) {
            PipitRow(stringResource(R.string.wake_mac), summary = wake.macAddress, onClick = { editingMac = true })
            PipitRow(stringResource(R.string.wake_broadcast), summary = wake.broadcastAddress, onClick = { editingBroadcast = true })
            ChoiceRow(
                stringResource(R.string.wake_wait), wake.waitSeconds, listOf(5, 10, 20, 30, 60, 90, 120, 180), { pluralStringResource(R.plurals.seconds, it, it) },
                { onChange(wake.copy(waitSeconds = it)) },
            )
            FlowRow(Modifier.padding(horizontal = 8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                TextButton({
                    scope.launch {
                        test = try {
                            app.sync.sendWakeOnLan(wake.macAddress, wake.broadcastAddress, wake.port)
                            WakeTest.SENT
                        } catch (_: SyncException) {
                            WakeTest.FAILED
                        }
                    }
                }) { Text(stringResource(R.string.wake_test)) }
                if (test != WakeTest.NONE) {
                    Text(
                        stringResource(if (test == WakeTest.SENT) R.string.wake_sent else R.string.wake_failed),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (wake != null) FootNote(stringResource(R.string.wake_note), Modifier.pipitItem().padding(top = 8.dp))
    if (editingMac) {
        InputDialog(
            stringResource(R.string.wake_mac), stringResource(R.string.wake_mac), wake?.macAddress.orEmpty(), stringResource(R.string.action_save),
            { text -> editingMac = false; normalizeMac(text)?.let { onChange((wake ?: WakeOnLan(it)).copy(macAddress = it)) } }, { editingMac = false },
            supporting = stringResource(R.string.wake_mac_help), monospace = true, isValid = { normalizeMac(it) != null },
        )
    }
    if (editingBroadcast && wake != null) {
        InputDialog(
            stringResource(R.string.wake_broadcast), stringResource(R.string.wake_broadcast), wake.broadcastAddress, stringResource(R.string.action_save),
            { text -> editingBroadcast = false; onChange(wake.copy(broadcastAddress = text)) }, { editingBroadcast = false },
            supporting = stringResource(R.string.wake_broadcast_help), monospace = true, isValid = ::isIpv4,
        )
    }
}

@Composable
private fun RemoveAccount(account: Account, pairs: List<FolderPair>, nav: Navigator, modifier: Modifier) {
    val app = LocalApp.current
    var asking by rememberSaveable { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Column(modifier) {
        TextButton({ asking = true }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Icon(painterResource(R.drawable.ic_delete), null, Modifier.padding(end = 8.dp))
            Text(stringResource(R.string.account_remove))
        }
        if (failed) Text(stringResource(R.string.account_remove_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
    if (asking) {
        val text = buildList {
            if (pairs.isNotEmpty()) add(pluralStringResource(R.plurals.account_remove_pairs, pairs.size, pairs.joinToString { it.name }))
            add(stringResource(R.string.account_remove_files))
            if (pairs.any { it.encryption != null }) add(stringResource(R.string.account_remove_encrypted))
        }
        ConfirmDialog(
            stringResource(R.string.account_remove_title, account.name), text.joinToString("\n\n"), stringResource(R.string.account_remove_action),
            {
                appScope.launch {
                    failed = !remove(app, account, pairs)
                    if (!failed) nav.back()
                }
            },
            { asking = false }, destructive = true,
        )
    }
}

/** False when the sign-in could not be deleted. The account stays then: its credentials must not outlive it unseen. */
private suspend fun remove(app: AppContainer, account: Account, pairs: List<FolderPair>): Boolean {
    try {
        if (app.sync.state.value.pairId in pairs.map { it.id }) app.sync.cancel()
        pairs.filter { it.encryption != null }.forEach { pair ->
            app.connector.setPairPassword(pair.id, account, pair.remoteRoot, null, pair.encryption?.encryptNames ?: true)
            app.secrets.put(SecretStore.pairPassword(pair.id), null)
        }
        app.connector.disconnect(account)
    } catch (_: SyncException) {
        return false
    }
    app.accounts.delete(account.id)
    app.sync.reschedule()
    return true
}
