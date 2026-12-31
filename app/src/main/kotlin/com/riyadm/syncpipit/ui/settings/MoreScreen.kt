package com.riyadm.syncpipit.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.BuildConfig
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.accounts.rememberAccessState
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.StatusPill
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.update.UpdateManager

@Composable
fun MoreScreen(nav: Navigator) {
    val app = LocalApp.current
    val settings = rememberSettingsEditor()?.value
    val accounts by app.accounts.accounts.collectAsStateWithLifecycle(emptyList())
    val update by UpdateManager.get(LocalContext.current).available.collectAsStateWithLifecycle()
    val access = rememberAccessState()

    PipitScreen(stringResource(R.string.more_title)) {
        if (settings == null) return@PipitScreen
        item {
            Section(stringResource(R.string.more_storage), Modifier.pipitItem()) {
                val broken = accounts.count { it.status == AccountStatus.SIGN_IN_REQUIRED }
                Entry(
                    nav, Route.Accounts, R.drawable.ic_cloud, stringResource(R.string.accounts_title),
                    if (accounts.isEmpty()) stringResource(R.string.more_accounts_none) else pluralStringResource(R.plurals.accounts_connected, accounts.size, accounts.size),
                    if (broken > 0) pluralStringResource(R.plurals.accounts_need_sign_in, broken, broken) else null,
                )
                val missing = access.missingCount
                Entry(
                    nav, Route.Permissions, R.drawable.ic_shield, stringResource(R.string.perm_title),
                    stringResource(if (missing == 0) R.string.more_permissions_ok else R.string.more_permissions_summary),
                    if (missing > 0) pluralStringResource(R.plurals.perm_missing, missing, missing) else null,
                )
            }
        }
        item {
            Section(stringResource(R.string.more_sync), Modifier.pipitItem()) {
                Entry(nav, Route.SyncSettings, R.drawable.ic_sync, stringResource(R.string.sync_title), syncSummary(settings))
                Entry(nav, Route.ScheduleSettings, R.drawable.ic_schedule, stringResource(R.string.schedule_title), scheduleText(settings.schedule))
                Entry(nav, Route.SafetySettings, R.drawable.ic_restore, stringResource(R.string.safety_title), safetySummary(settings))
                Entry(
                    nav, Route.NamePatterns, R.drawable.ic_filter, stringResource(R.string.patterns_title),
                    pluralStringResource(R.plurals.patterns_count, settings.excludePatterns.size, settings.excludePatterns.size),
                )
            }
        }
        item {
            Section(stringResource(R.string.more_app), Modifier.pipitItem()) {
                Entry(nav, Route.Appearance, R.drawable.ic_palette, stringResource(R.string.appearance_title), themeText(settings.theme))
                Entry(nav, Route.Notifications, R.drawable.ic_notifications, stringResource(R.string.notifications_title), notificationSummary(settings))
                Entry(nav, Route.Security, R.drawable.ic_lock, stringResource(R.string.security_title), securitySummary(settings))
                Entry(
                    nav, Route.Automation, R.drawable.ic_bolt, stringResource(R.string.automation_title),
                    stringResource(if (settings.automation.enabled) R.string.more_automation_on else R.string.more_automation_off),
                )
            }
        }
        item {
            Section(stringResource(R.string.more_care), Modifier.pipitItem()) {
                Entry(nav, Route.Backup, R.drawable.ic_backup, stringResource(R.string.backup_title), stringResource(R.string.more_backup))
                val version = update?.release?.version
                Entry(
                    nav, Route.Updates, R.drawable.ic_update, stringResource(R.string.update_title),
                    stringResource(R.string.version_number, BuildConfig.VERSION_NAME),
                    if (version != null) stringResource(R.string.update_badge, version.toString()) else null,
                    Tone.ACCENT,
                )
                Entry(nav, Route.Support, R.drawable.ic_help, stringResource(R.string.support_title), stringResource(R.string.more_support))
                Entry(nav, Route.About, R.drawable.ic_info, stringResource(R.string.about_title), stringResource(R.string.more_about))
            }
        }
    }
}

/**
 * [badge] is for something that needs the user; it takes the place of the arrow. In large type it goes below the text, which
 * would have no room beside it.
 */
@Composable
private fun Entry(nav: Navigator, route: Route, icon: Int, title: String, summary: String, badge: String? = null, tone: Tone = Tone.WARNING) {
    val large = LocalDensity.current.fontScale > 1.3f
    if (badge == null || !large) {
        PipitRow(
            title, summary = summary, icon = painterResource(icon), onClick = { nav.open(route) },
            trailing = { if (badge != null) StatusPill(badge, tone) else RowIcon(R.drawable.ic_chevron) },
        )
        return
    }
    Surface({ nav.open(route) }, color = Color.Transparent) {
        Column {
            PipitRow(title, summary = summary, icon = painterResource(icon), trailing = { RowIcon(R.drawable.ic_chevron) })
            StatusPill(badge, tone, Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp))
        }
    }
}

@Composable
private fun syncSummary(settings: AppSettings): String {
    val options = settings.syncOptions
    if (!settings.autosync) return stringResource(R.string.autosync_off)
    val parts = buildList {
        add(networkText(options))
        if (options.chargingOnly) add(stringResource(R.string.more_while_charging)) else if (options.minBatteryPercent > 0) add(stringResource(R.string.more_battery_above, options.minBatteryPercent))
    }
    return parts.joinToString(stringResource(R.string.list_separator))
}

@Composable
private fun safetySummary(settings: AppSettings): String {
    val safety = settings.safety
    return when {
        safety.localTrash || safety.remoteTrash -> stringResource(R.string.more_safety_trash, daysText(safety.trashDays))
        safety.massDeleteGuard -> stringResource(R.string.more_safety_guard)
        else -> stringResource(R.string.more_safety_off)
    }
}

@Composable
private fun notificationSummary(settings: AppSettings): String {
    val chosen = buildList {
        if (settings.notifications.onChanges) add(stringResource(R.string.more_notify_changes))
        if (settings.notifications.onErrors) add(stringResource(R.string.more_notify_errors))
        if (settings.notifications.staleDays > 0) add(stringResource(R.string.more_notify_stale))
    }
    return if (chosen.isEmpty()) stringResource(R.string.more_notify_none) else chosen.joinToString(stringResource(R.string.list_separator))
}

@Composable
private fun securitySummary(settings: AppSettings): String = stringResource(
    when {
        !settings.lock.enabled -> R.string.more_lock_off
        settings.lock.settingsOnly -> R.string.more_lock_settings
        else -> R.string.more_lock_on
    },
)
