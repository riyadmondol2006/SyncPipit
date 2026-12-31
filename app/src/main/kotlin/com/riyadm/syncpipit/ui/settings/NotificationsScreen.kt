package com.riyadm.syncpipit.ui.settings

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.NotificationSettings
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.ui.accounts.rememberAccessRequests
import com.riyadm.syncpipit.ui.accounts.rememberAccessState
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem

@Composable
fun NotificationsScreen(nav: Navigator) {
    val context = LocalContext.current
    val access = rememberAccessState()
    val request = rememberAccessRequests()
    var channels by remember { mutableStateOf(channels(context)) }
    LifecycleResumeEffect(Unit) {
        channels = channels(context)
        onPauseOrDispose {}
    }
    SettingsScreen(stringResource(R.string.notifications_title), nav::back) { settings ->
        val s = settings.value.notifications
        fun change(change: (NotificationSettings) -> NotificationSettings) = settings.update { it.copy(notifications = change(it.notifications)) }
        if (!access.notifications) {
            item {
                Notice(stringResource(R.string.notify_blocked), Tone.WARNING, Modifier.pipitItem(), icon = painterResource(R.drawable.ic_notifications)) {
                    TextButton(request.notifications) { Text(stringResource(R.string.action_allow)) }
                }
            }
        }
        item {
            Section(stringResource(R.string.notify_when), Modifier.pipitItem()) {
                SwitchRow(stringResource(R.string.notify_changes), s.onChanges, { on -> change { it.copy(onChanges = on) } }, summary = stringResource(R.string.notify_changes_summary))
                SwitchRow(stringResource(R.string.notify_errors), s.onErrors, { on -> change { it.copy(onErrors = on) } }, summary = stringResource(R.string.notify_errors_summary))
                ChoiceRow(
                    stringResource(R.string.notify_stale), s.staleDays, listOf(0, 1, 2, 3, 7, 14, 30),
                    { if (it == 0) stringResource(R.string.notify_stale_off) else stringResource(R.string.notify_stale_after, daysText(it)) },
                    { v -> change { it.copy(staleDays = v) } },
                    dialogText = stringResource(R.string.notify_stale_text),
                )
            }
            FootNote(stringResource(R.string.notify_always), Modifier.pipitItem().padding(top = 8.dp))
        }
        item {
            Section(stringResource(R.string.notify_system), Modifier.pipitItem()) {
                PipitRow(
                    stringResource(R.string.notify_system_all), summary = stringResource(R.string.notify_system_all_summary),
                    onClick = { context.openOrElse(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) {} },
                    trailing = { RowIcon(R.drawable.ic_open_in) },
                )
                channels.forEach { channel ->
                    val silent = channel.importance == NotificationManager.IMPORTANCE_NONE
                    PipitRow(
                        channel.name?.toString() ?: channel.id,
                        summary = if (silent) stringResource(R.string.notify_channel_off) else channel.description,
                        onClick = {
                            context.openOrElse(
                                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    .putExtra(Settings.EXTRA_CHANNEL_ID, channel.id),
                            ) {}
                        },
                    )
                }
            }
        }
    }
}

private fun channels(context: Context): List<NotificationChannelCompat> = NotificationManagerCompat.from(context).notificationChannelsCompat
