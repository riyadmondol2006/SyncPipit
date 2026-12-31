package com.riyadm.syncpipit.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.NetworkChoice
import com.riyadm.syncpipit.core.model.SyncOptions

private const val MB = 1024L * 1024
private val SizeSteps = listOf(1 * MB, 5 * MB, 10 * MB, 20 * MB, 50 * MB, 100 * MB, 500 * MB, 1024 * MB, 5 * 1024 * MB)

/** When sync may run by itself: network rows for a [Section]. */
@Composable
fun NetworkOptions(options: SyncOptions, currentSsid: String?, onChange: (SyncOptions) -> Unit) {
    ChoiceRow(
        stringResource(R.string.opts_network),
        listOf(NetworkChoice.WIFI_ONLY to stringResource(R.string.opts_wifi_only), NetworkChoice.ANY to stringResource(R.string.opts_any_network)),
        options.network,
        { onChange(options.copy(network = it)) },
        icon = painterResource(R.drawable.ic_wifi),
    )
    SwitchRow(stringResource(R.string.opts_metered), options.allowMeteredWifi, { onChange(options.copy(allowMeteredWifi = it)) }, summary = stringResource(R.string.opts_metered_text))
    if (options.network == NetworkChoice.ANY) {
        SwitchRow(stringResource(R.string.opts_roaming), options.allowRoaming, { onChange(options.copy(allowRoaming = it)) })
        SwitchRow(stringResource(R.string.opts_slow), options.allowSlowMobile, { onChange(options.copy(allowSlowMobile = it)) }, summary = stringResource(R.string.opts_slow_text))
    }
    Networks(stringResource(R.string.opts_allowed_wifi), stringResource(R.string.opts_allowed_wifi_text), options.allowedSsids, currentSsid) {
        onChange(options.copy(allowedSsids = it))
    }
    Networks(stringResource(R.string.opts_blocked_wifi), stringResource(R.string.opts_blocked_wifi_text), options.blockedSsids, currentSsid) {
        onChange(options.copy(blockedSsids = it))
    }
}

@Composable
fun PowerOptions(options: SyncOptions, formats: Formats, onChange: (SyncOptions) -> Unit) {
    SwitchRow(stringResource(R.string.opts_charging), options.chargingOnly, { onChange(options.copy(chargingOnly = it)) }, icon = painterResource(R.drawable.ic_charging))
    if (!options.chargingOnly) {
        val levels = (listOf(0, 10, 20, 30, 50, 70) + options.minBatteryPercent).distinct().sorted()
            .map { it to if (it == 0) stringResource(R.string.opts_any_battery) else stringResource(R.string.opts_battery_above, formats.percent(it / 100f)) }
        ChoiceRow(stringResource(R.string.opts_battery), levels, options.minBatteryPercent, { onChange(options.copy(minBatteryPercent = it)) }, icon = painterResource(R.drawable.ic_battery))
    }
    SwitchRow(stringResource(R.string.opts_saver), options.pauseInBatterySaver, { onChange(options.copy(pauseInBatterySaver = it)) })
}

@Composable
fun SizeOptions(options: SyncOptions, formats: Formats, onChange: (SyncOptions) -> Unit) {
    SizeRow(stringResource(R.string.opts_max_upload), options.maxUploadWifi, formats, R.drawable.ic_upload) { onChange(options.copy(maxUploadWifi = it)) }
    SizeRow(stringResource(R.string.opts_max_download), options.maxDownloadWifi, formats, R.drawable.ic_download) { onChange(options.copy(maxDownloadWifi = it)) }
    if (options.network == NetworkChoice.WIFI_ONLY) return
    SwitchRow(stringResource(R.string.opts_mobile_same), options.mobileLimitsSameAsWifi, { onChange(options.copy(mobileLimitsSameAsWifi = it)) })
    if (!options.mobileLimitsSameAsWifi) {
        SizeRow(stringResource(R.string.opts_max_upload_mobile), options.maxUploadMobile, formats) { onChange(options.copy(maxUploadMobile = it)) }
        SizeRow(stringResource(R.string.opts_max_download_mobile), options.maxDownloadMobile, formats) { onChange(options.copy(maxDownloadMobile = it)) }
    }
}

@Composable
private fun SizeRow(title: String, bytes: Long, formats: Formats, icon: Int? = null, onChange: (Long) -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val custom = -1L
    val choices = listOf(0L to stringResource(R.string.opts_no_limit)) +
        (SizeSteps + bytes).filter { it > 0 }.distinct().sorted().map { it to stringResource(R.string.opts_up_to, formats.limit(it)) } +
        (custom to stringResource(R.string.sched_custom))
    ChoiceRow(title, choices, bytes, { if (it == custom) asking = true else onChange(it) }, icon = icon?.let { painterResource(it) })
    if (asking) {
        val range = stringResource(R.string.opts_size_range)
        TextDialog(
            title = title,
            label = stringResource(R.string.opts_size_label),
            confirm = stringResource(R.string.main_ok),
            onConfirm = { onChange(it.toLong() * MB) },
            onDismiss = { asking = false },
            help = range,
            number = true,
            problem = { text -> range.takeIf { text.toLongOrNull() !in 1L..1_000_000L } },
        )
    }
}

/** A list of Wi-Fi names as removable chips, with the network the phone is on one tap away. */
@Composable
private fun Networks(title: String, text: String, names: List<String>, current: String?, onChange: (List<String>) -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
            names.forEach { name ->
                InputChip(false, { onChange(names - name) }, { Text(name) }, trailingIcon = {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.opts_remove_wifi, name), Modifier.size(18.dp))
                })
            }
            if (current != null && current !in names) {
                AssistChip({ onChange(names + current) }, { Text(stringResource(R.string.opts_add_current, current)) }, leadingIcon = { Icon(painterResource(R.drawable.ic_wifi), null, Modifier.size(18.dp)) })
            }
            AssistChip({ adding = true }, { Text(stringResource(R.string.opts_add_wifi)) }, leadingIcon = { Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp)) })
        }
    }
    if (adding) {
        TextDialog(stringResource(R.string.opts_add_wifi), stringResource(R.string.opts_wifi_name), stringResource(R.string.main_add), { onChange((names + it).distinct()) }, { adding = false }, help = stringResource(R.string.opts_wifi_name_text))
    }
}
