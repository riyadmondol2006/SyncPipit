package com.riyadm.syncpipit.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.StatusPill
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.settings.FootNote

@Composable
fun PermissionsScreen(nav: Navigator) {
    PipitScreen(stringResource(R.string.perm_title), onBack = nav::back) {
        item { PermissionCards(Modifier.pipitItem()) }
        item {
            Section(stringResource(R.string.perm_more), Modifier.pipitItem()) {
                PipitRow(stringResource(R.string.perm_location), summary = stringResource(R.string.perm_location_text), icon = painterResource(R.drawable.ic_wifi), onClick = { nav.open(Route.SyncSettings) })
                PipitRow(stringResource(R.string.maker_title), summary = stringResource(R.string.perm_maker_text), icon = painterResource(R.drawable.ic_smartphone), onClick = { nav.open(Route.Support) })
            }
            FootNote(stringResource(R.string.perm_note), Modifier.pipitItem().padding(top = 8.dp))
        }
    }
}

/** Every permission with its reason and with what does not work without it. */
@Composable
fun PermissionCards(modifier: Modifier = Modifier) {
    val access = rememberAccessState()
    val ask = rememberAccessRequests()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PermissionCard(R.drawable.ic_folder_open, stringResource(R.string.perm_files), stringResource(R.string.perm_files_why), stringResource(R.string.perm_files_without), access.files, ask.files)
        access.photoLocation?.let { granted ->
            PermissionCard(R.drawable.ic_image, stringResource(R.string.perm_photo), stringResource(R.string.perm_photo_why), stringResource(R.string.perm_photo_without), granted, ask.photoLocation)
        }
        PermissionCard(R.drawable.ic_notifications, stringResource(R.string.perm_notify), stringResource(R.string.perm_notify_why), stringResource(R.string.perm_notify_without), access.notifications, ask.notifications)
        PermissionCard(R.drawable.ic_battery, stringResource(R.string.perm_battery), stringResource(R.string.perm_battery_why), stringResource(R.string.perm_battery_without), access.battery, ask.battery)
        access.localNetwork?.let { granted ->
            PermissionCard(R.drawable.ic_lan, stringResource(R.string.perm_lan), stringResource(R.string.perm_lan_why), stringResource(R.string.perm_lan_without), granted, ask.localNetwork)
        }
    }
}

@Composable
private fun PermissionCard(icon: Int, title: String, why: String, without: String, granted: Boolean, onAllow: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(painterResource(icon), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(why, style = MaterialTheme.typography.bodyMedium)
                if (granted) {
                    StatusPill(stringResource(R.string.perm_allowed), Tone.SUCCESS, Modifier.padding(top = 4.dp), painterResource(R.drawable.ic_check))
                } else {
                    Text(without, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FilledTonalButton(onAllow, Modifier.padding(top = 4.dp)) { Text(stringResource(R.string.action_allow)) }
                }
            }
        }
    }
}
