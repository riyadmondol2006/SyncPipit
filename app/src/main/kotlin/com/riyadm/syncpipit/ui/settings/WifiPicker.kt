package com.riyadm.syncpipit.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.ui.accounts.isGranted
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.Tone
import kotlinx.coroutines.launch

/** Picks Wi-Fi networks by name: from those in range, or typed in, which needs no permission. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiPickerSheet(title: String, selected: List<String>, onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val current by LocalApp.current.sync.conditions.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableStateOf(selected) }
    var typed by rememberSaveable { mutableStateOf("") }
    var location by remember { mutableStateOf(readLocation(context)) }
    var nearby by remember { mutableStateOf(emptyList<String>()) }
    LifecycleResumeEffect(Unit) {
        location = readLocation(context)
        nearby = nearbyNetworks(context)
        onPauseOrDispose {}
    }
    val permission = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        location = readLocation(context)
        nearby = nearbyNetworks(context)
    }
    val background = rememberLauncherForActivityResult(RequestPermission()) { location = readLocation(context) }

    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val close = { scope.launch { state.hide() }.invokeOnCompletion { onDismiss() } }
    val names = (listOfNotNull(current.ssid) + nearby).filter { it !in chosen }.distinct()

    // Before Android 11 the sheet's own window does not know about the navigation bar.
    val bars = WindowInsets.navigationBars
    ModalBottomSheet(onDismiss, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        }
        LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 24.dp)) {
            item {
                val add = { name: String -> if (name.isNotBlank() && name.trim() !in chosen) chosen = chosen + name.trim() }
                NameField(typed, { typed = it }) { add(typed); typed = "" }
            }
            items(chosen, { "chosen-$it" }) { name -> NetworkRow(name, true, if (name == current.ssid) stringResource(R.string.wifi_connected) else null) { chosen = chosen - name } }
            items(names, { "near-$it" }) { name -> NetworkRow(name, false, if (name == current.ssid) stringResource(R.string.wifi_connected) else null) { chosen = chosen + name } }
            item {
                Column(Modifier.padding(vertical = 12.dp)) {
                    LocationNotice(
                        location, anyChosen = chosen.isNotEmpty(),
                        onAllow = { permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                        onAllowAlways = { if (Build.VERSION.SDK_INT >= 29) background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                        onSwitchOn = { context.openOrElse(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) {} },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().windowInsetsPadding(bars).padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton({ close() }) { Text(stringResource(R.string.action_cancel)) }
            Button({ onSave((chosen + typed.trim()).filter { it.isNotEmpty() }.distinct()); close() }) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@Composable
private fun NameField(name: String, onChange: (String) -> Unit, add: () -> Unit) {
    OutlinedTextField(
        name, onChange, Modifier.fillMaxWidth().padding(vertical = 12.dp),
        label = { Text(stringResource(R.string.wifi_name)) },
        supportingText = { Text(stringResource(R.string.wifi_name_help)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
        trailingIcon = { if (name.isNotBlank()) IconButton(add) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.wifi_add)) } },
    )
}

@Composable
private fun NetworkRow(name: String, checked: Boolean, note: String?, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(checked, role = Role.Checkbox) { onToggle() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Checkbox(checked, null)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private enum class LocationAccess { DENIED, SWITCHED_OFF, WHILE_OPEN, ALWAYS }

/** Android treats the name of a Wi-Fi network as a location, and hides it from apps without that permission. */
@Composable
private fun LocationNotice(access: LocationAccess, anyChosen: Boolean, onAllow: () -> Unit, onAllowAlways: () -> Unit, onSwitchOn: () -> Unit) {
    val icon = painterResource(R.drawable.ic_shield)
    when {
        access == LocationAccess.DENIED -> Notice(stringResource(R.string.wifi_location_text), Tone.NEUTRAL, title = stringResource(R.string.wifi_location_title), icon = icon) {
            TextButton(onAllow) { Text(stringResource(R.string.wifi_location_allow)) }
        }
        access == LocationAccess.SWITCHED_OFF -> Notice(stringResource(R.string.wifi_location_off), Tone.NEUTRAL, icon = icon) {
            TextButton(onSwitchOn) { Text(stringResource(R.string.wifi_location_switch_on)) }
        }
        access == LocationAccess.WHILE_OPEN && anyChosen -> Notice(stringResource(R.string.wifi_background_text), Tone.WARNING, title = stringResource(R.string.wifi_background_title), icon = icon) {
            TextButton(onAllowAlways) { Text(stringResource(R.string.action_continue)) }
        }
    }
}

private fun readLocation(context: Context): LocationAccess = when {
    !context.isGranted(Manifest.permission.ACCESS_FINE_LOCATION) -> LocationAccess.DENIED
    !LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java)) -> LocationAccess.SWITCHED_OFF
    Build.VERSION.SDK_INT >= 29 && !context.isGranted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> LocationAccess.WHILE_OPEN
    else -> LocationAccess.ALWAYS
}

/** What Android found in its last scan. Strongest first. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
private fun nearbyNetworks(context: Context): List<String> {
    if (!context.isGranted(Manifest.permission.ACCESS_FINE_LOCATION)) return emptyList()
    val wifi = context.applicationContext.getSystemService(WifiManager::class.java) ?: return emptyList()
    return wifi.scanResults.sortedByDescending { it.level }.mapNotNull { it.SSID?.takeIf(String::isNotBlank) }.distinct()
}
