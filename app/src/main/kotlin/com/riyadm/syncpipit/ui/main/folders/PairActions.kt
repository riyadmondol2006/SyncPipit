package com.riyadm.syncpipit.ui.main.folders

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.ConfirmDialog
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.lock.rememberProtected
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.home.rememberSyncNow
import java.util.UUID

/** Switched off and unreviewed: with the same two folders it would only repeat what the original does. */
suspend fun AppContainer.duplicatePair(pair: FolderPair, name: String): FolderPair {
    val copy = pair.copy(
        id = UUID.randomUUID().toString(),
        name = name,
        enabled = false,
        position = pair.position + 1,
        reviewed = false,
        hold = null,
        createdAt = System.currentTimeMillis(),
    )
    val encryption = pair.encryption
    if (encryption != null) {
        // Without its password the copy would write unencrypted files next to the encrypted ones.
        val password = secrets.get(SecretStore.pairPassword(pair.id))
        accounts.get(pair.accountId)?.let { connector.setPairPassword(copy.id, it, copy.remoteRoot, password, encryption.encryptNames) }
        secrets.put(SecretStore.pairPassword(copy.id), password)
    }
    pairs.save(copy)
    return copy
}

/** Forgets the pair and its password. Files on both sides stay. */
suspend fun AppContainer.deletePair(pair: FolderPair) {
    if (sync.state.value.pairId == pair.id) sync.cancel()
    pairs.delete(pair.id)
    if (pair.encryption != null) {
        accounts.get(pair.accountId)?.let { connector.setPairPassword(pair.id, it, pair.remoteRoot, null, pair.encryption!!.encryptNames) }
        secrets.put(SecretStore.pairPassword(pair.id), null)
    }
    sync.reschedule()
}

suspend fun AppContainer.setPairEnabled(id: String, enabled: Boolean) {
    pairs.update(id) { it.copy(enabled = enabled) }
    sync.reschedule()
}

/** The overflow menu of a pair, the same on its card and on its own screen. */
@Composable
fun PairMenu(pair: FolderPair, nav: Navigator, modifier: Modifier = Modifier, onDeleted: () -> Unit = {}) {
    val app = LocalApp.current
    val messages = LocalMessages.current
    val resources = LocalResources.current
    val syncNow = rememberSyncNow()
    val protect = rememberProtected()
    var open by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    Box(modifier) {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.pair_options, pair.displayName())) }
        DropdownMenu(open, { open = false }) {
            Item(R.string.pair_sync, R.drawable.ic_sync) { open = false; syncNow(listOf(pair.id)) }
            Item(R.string.pair_preview, R.drawable.ic_preview) { open = false; nav.open(Route.Preview(pair.id)) }
            Item(R.string.pair_edit, R.drawable.ic_edit) { open = false; nav.open(Route.PairEditor(pair.id)) }
            Item(R.string.pair_duplicate, R.drawable.ic_folder_copy) {
                open = false
                protect {
                    messages?.launch {
                        val copy = app.duplicatePair(pair, resources.getString(R.string.pair_copy_name, pair.displayName()))
                        nav.open(Route.PairEditor(copy.id))
                        messages.show(resources.getString(R.string.pair_duplicated))
                    }
                }
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.pair_delete)) },
                onClick = { open = false; protect { deleting = true } },
                leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null) },
                colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error, leadingIconColor = MaterialTheme.colorScheme.error),
            )
        }
    }
    if (deleting) {
        val done = stringResource(R.string.pair_deleted, pair.displayName())
        ConfirmDialog(
            title = stringResource(R.string.pair_delete_title, pair.displayName()),
            text = stringResource(if (pair.encryption == null) R.string.pair_delete_text else R.string.pair_delete_text_encrypted),
            confirm = stringResource(R.string.pair_delete_confirm),
            onConfirm = {
                onDeleted()
                messages?.launch(done) { app.deletePair(pair) }
            },
            onDismiss = { deleting = false },
            destructive = true,
        )
    }
}

@Composable
private fun Item(label: Int, icon: Int, onClick: () -> Unit) {
    DropdownMenuItem({ Text(stringResource(label)) }, onClick, leadingIcon = { Icon(painterResource(icon), null) })
}
