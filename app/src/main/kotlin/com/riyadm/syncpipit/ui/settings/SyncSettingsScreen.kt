package com.riyadm.syncpipit.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.NetworkChoice
import com.riyadm.syncpipit.core.model.RetryMode
import com.riyadm.syncpipit.core.model.SyncOptions
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.pipitItem

private val sizePresets = listOf(0L, 5 * MB, 10 * MB, 20 * MB, 50 * MB, 100 * MB, 500 * MB, 1024 * MB, 5 * 1024 * MB)
private val speedPresets = listOf(0L, 256, 512, 1024, 2 * 1024, 5 * 1024, 10 * 1024)

@Composable
fun SyncSettingsScreen(nav: Navigator) {
    SettingsScreen(stringResource(R.string.sync_title), nav::back) { settings ->
        val s = settings.value
        item {
            Section(null, Modifier.pipitItem()) {
                SwitchRow(
                    stringResource(R.string.autosync), s.autosync, { on -> settings.update { it.copy(autosync = on) } },
                    summary = stringResource(R.string.autosync_summary), icon = painterResource(R.drawable.ic_sync),
                )
            }
        }
        item {
            SyncOptionsEditor(s.syncOptions, { change -> settings.update { it.copy(syncOptions = change(it.syncOptions)) } }, Modifier.pipitItem())
        }
        item {
            Section(stringResource(R.string.transfers), Modifier.pipitItem()) {
                SwitchRow(stringResource(R.string.parallel_uploads), s.parallelUploads, { on -> settings.update { it.copy(parallelUploads = on) } }, summary = stringResource(R.string.parallel_uploads_summary))
                SwitchRow(stringResource(R.string.parallel_downloads), s.parallelDownloads, { on -> settings.update { it.copy(parallelDownloads = on) } })
                AmountRow(
                    stringResource(R.string.bandwidth_wifi), s.bandwidthWifiKib.toLong(), speedPresets, { bandwidthText(it) },
                    stringResource(R.string.speed_unit), 1, { v -> settings.update { it.copy(bandwidthWifiKib = v.toInt()) } }, range = 1L..1_000_000L,
                )
                AmountRow(
                    stringResource(R.string.bandwidth_mobile), s.bandwidthMobileKib.toLong(), speedPresets, { bandwidthText(it) },
                    stringResource(R.string.speed_unit), 1, { v -> settings.update { it.copy(bandwidthMobileKib = v.toInt()) } }, range = 1L..1_000_000L,
                )
            }
        }
        item {
            Section(stringResource(R.string.retry_title), Modifier.pipitItem()) {
                ChoiceRow(stringResource(R.string.retry_mode), s.retry, RetryMode.entries, { retryText(it) }, { v -> settings.update { it.copy(retry = v) } })
                val on = s.retry != RetryMode.NEVER
                ChoiceRow(
                    stringResource(R.string.retry_wait), s.retryWaitMinutes, listOf(1, 5, 10, 15, 30, 60),
                    { pluralStringResource(R.plurals.minutes, it, it) }, { v -> settings.update { it.copy(retryWaitMinutes = v) } }, enabled = on,
                )
                ChoiceRow(
                    stringResource(R.string.retry_max), s.retryMax, listOf(1, 2, 3, 5, 10),
                    { pluralStringResource(R.plurals.tries, it, it) }, { v -> settings.update { it.copy(retryMax = v) } }, enabled = on,
                )
            }
            FootNote(stringResource(R.string.retry_note), Modifier.pipitItem().padding(top = 8.dp))
        }
        item {
            Section(stringResource(R.string.manual_sync), Modifier.pipitItem()) {
                SwitchRow(
                    stringResource(R.string.warn_mobile), s.warnManualSyncOnMobile, { on -> settings.update { it.copy(warnManualSyncOnMobile = on) } },
                    summary = stringResource(R.string.warn_mobile_summary),
                )
            }
        }
    }
}

@Composable
private fun retryText(mode: RetryMode) = stringResource(
    when (mode) {
        RetryMode.ALWAYS -> R.string.retry_always
        RetryMode.AUTOSYNC_ONLY -> R.string.retry_autosync
        RetryMode.NEVER -> R.string.retry_never
    },
)

/** Internet, power and size conditions. Used for the app-wide set, and usable for a pair's own copy. */
@Composable
fun SyncOptionsEditor(options: SyncOptions, onChange: ((SyncOptions) -> SyncOptions) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        InternetSection(options, onChange)
        PowerSection(options, onChange)
        SizeSection(options, onChange)
    }
}

@Composable
private fun InternetSection(options: SyncOptions, onChange: ((SyncOptions) -> SyncOptions) -> Unit) {
    var picking by rememberSaveable { mutableStateOf<Boolean?>(null) }
    Section(stringResource(R.string.internet_title)) {
        Column(Modifier.selectableGroup().padding(horizontal = 16.dp)) {
            RadioLine(stringResource(R.string.network_wifi_only), options.network == NetworkChoice.WIFI_ONLY) { onChange { it.copy(network = NetworkChoice.WIFI_ONLY) } }
            RadioLine(stringResource(R.string.network_any), options.network == NetworkChoice.ANY) { onChange { it.copy(network = NetworkChoice.ANY) } }
        }
        SwitchRow(
            stringResource(R.string.metered_wifi), options.allowMeteredWifi, { on -> onChange { it.copy(allowMeteredWifi = on) } },
            summary = stringResource(R.string.metered_wifi_summary),
        )
        val mobile = options.network == NetworkChoice.ANY
        if (mobile) {
            SwitchRow(stringResource(R.string.slow_mobile), options.allowSlowMobile, { on -> onChange { it.copy(allowSlowMobile = on) } }, summary = stringResource(R.string.slow_mobile_summary))
            SwitchRow(stringResource(R.string.roaming), options.allowRoaming, { on -> onChange { it.copy(allowRoaming = on) } }, summary = stringResource(R.string.roaming_summary))
        }
        PipitRow(
            stringResource(R.string.wifi_allowed), summary = options.allowedSsids.joinToString().ifEmpty { stringResource(R.string.wifi_allowed_any) },
            onClick = { picking = true },
        )
        PipitRow(
            stringResource(R.string.wifi_blocked), summary = options.blockedSsids.joinToString().ifEmpty { stringResource(R.string.wifi_blocked_none) },
            onClick = { picking = false },
        )
    }
    picking?.let { allowed ->
        WifiPickerSheet(
            title = stringResource(if (allowed) R.string.wifi_allowed else R.string.wifi_blocked),
            selected = if (allowed) options.allowedSsids else options.blockedSsids,
            onSave = { names -> onChange { if (allowed) it.copy(allowedSsids = names) else it.copy(blockedSsids = names) } },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun PowerSection(options: SyncOptions, onChange: ((SyncOptions) -> SyncOptions) -> Unit) {
    Section(stringResource(R.string.power_title)) {
        SwitchRow(stringResource(R.string.charging_only), options.chargingOnly, { on -> onChange { it.copy(chargingOnly = on) } })
        ChoiceRow(
            stringResource(R.string.min_battery), options.minBatteryPercent, listOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90),
            { if (it == 0) stringResource(R.string.min_battery_any) else stringResource(R.string.min_battery_above, it) },
            { v -> onChange { it.copy(minBatteryPercent = v) } }, enabled = !options.chargingOnly,
        )
        SwitchRow(
            stringResource(R.string.battery_saver), options.pauseInBatterySaver, { on -> onChange { it.copy(pauseInBatterySaver = on) } },
            summary = stringResource(R.string.battery_saver_summary),
        )
    }
}

@Composable
private fun SizeSection(options: SyncOptions, onChange: ((SyncOptions) -> SyncOptions) -> Unit) {
    val unit = stringResource(R.string.size_unit)
    Section(stringResource(R.string.size_title)) {
        AmountRow(stringResource(R.string.size_upload_wifi), options.maxUploadWifi, sizePresets, { sizeLimitText(it) }, unit, MB, { v -> onChange { it.copy(maxUploadWifi = v) } })
        AmountRow(stringResource(R.string.size_download_wifi), options.maxDownloadWifi, sizePresets, { sizeLimitText(it) }, unit, MB, { v -> onChange { it.copy(maxDownloadWifi = v) } })
        SwitchRow(stringResource(R.string.size_same), options.mobileLimitsSameAsWifi, { on -> onChange { it.copy(mobileLimitsSameAsWifi = on) } })
        if (!options.mobileLimitsSameAsWifi) {
            AmountRow(stringResource(R.string.size_upload_mobile), options.maxUploadMobile, sizePresets, { sizeLimitText(it) }, unit, MB, { v -> onChange { it.copy(maxUploadMobile = v) } })
            AmountRow(stringResource(R.string.size_download_mobile), options.maxDownloadMobile, sizePresets, { sizeLimitText(it) }, unit, MB, { v -> onChange { it.copy(maxDownloadMobile = v) } })
        }
    }
    FootNote(stringResource(R.string.size_note), Modifier.padding(top = 0.dp))
}
