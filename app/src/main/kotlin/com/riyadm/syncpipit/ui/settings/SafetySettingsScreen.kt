package com.riyadm.syncpipit.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.SafetySettings
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.pipitItem

@Composable
fun SafetySettingsScreen(nav: Navigator) {
    SettingsScreen(stringResource(R.string.safety_title), nav::back) { settings ->
        val safety = settings.value.safety
        fun change(change: (SafetySettings) -> SafetySettings) = settings.update { it.copy(safety = change(it.safety)) }
        item {
            Section(stringResource(R.string.guard_title), Modifier.pipitItem()) {
                SwitchRow(
                    stringResource(R.string.guard_switch), safety.massDeleteGuard, { on -> change { it.copy(massDeleteGuard = on) } },
                    summary = stringResource(R.string.guard_switch_summary),
                )
                ChoiceRow(
                    stringResource(R.string.guard_min), safety.minDeletes, listOf(1, 5, 10, 25, 50, 100, 500),
                    { pluralStringResource(R.plurals.at_least_files, it, it) }, { v -> change { it.copy(minDeletes = v) } }, enabled = safety.massDeleteGuard,
                )
                ChoiceRow(
                    stringResource(R.string.guard_percent), safety.deletePercent, listOf(5, 10, 20, 30, 50, 75),
                    { stringResource(R.string.at_least_percent, it) }, { v -> change { it.copy(deletePercent = v) } }, enabled = safety.massDeleteGuard,
                )
            }
            val note = if (safety.massDeleteGuard) {
                pluralStringResource(R.plurals.guard_note, safety.minDeletes, safety.minDeletes, safety.deletePercent)
            } else {
                stringResource(R.string.guard_note_off)
            }
            FootNote(note, Modifier.pipitItem().padding(top = 8.dp))
        }
        item {
            Section(stringResource(R.string.safety_trash_title), Modifier.pipitItem()) {
                SwitchRow(stringResource(R.string.trash_device), safety.localTrash, { on -> change { it.copy(localTrash = on) } }, summary = stringResource(R.string.trash_device_summary))
                SwitchRow(stringResource(R.string.trash_remote), safety.remoteTrash, { on -> change { it.copy(remoteTrash = on) } }, summary = stringResource(R.string.trash_remote_summary))
                ChoiceRow(
                    stringResource(R.string.trash_days), safety.trashDays, listOf(7, 14, 30, 60, 90, 180, 365), { daysText(it) },
                    { v -> change { it.copy(trashDays = v) } }, enabled = safety.localTrash || safety.remoteTrash,
                )
                PipitRow(stringResource(R.string.trash_open), summary = stringResource(R.string.trash_open_summary), onClick = { nav.open(Route.Trash) })
            }
            FootNote(stringResource(R.string.trash_note), Modifier.pipitItem().padding(top = 8.dp))
        }
        item {
            Section(stringResource(R.string.history_title), Modifier.pipitItem()) {
                ChoiceRow(
                    stringResource(R.string.history_days), settings.value.historyDays, listOf(7, 14, 30, 60, 90, 180, 365), { daysText(it) },
                    { v -> settings.update { it.copy(historyDays = v) } },
                )
            }
        }
    }
}
