package com.riyadm.syncpipit.ui.settings

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.lock.SettingsGate
import com.riyadm.syncpipit.ui.lock.isSettingsRoute

/** The "More" tab and everything below it. */
fun EntryProviderScope<NavKey>.settingsEntries(nav: Navigator) {
    entry<Route.More> { Guarded(it) { MoreScreen(nav) } }
    entry<Route.SyncSettings> { Guarded(it) { SyncSettingsScreen(nav) } }
    entry<Route.ScheduleSettings> { Guarded(it) { ScheduleSettingsScreen(nav) } }
    entry<Route.SafetySettings> { Guarded(it) { SafetySettingsScreen(nav) } }
    entry<Route.NamePatterns> { Guarded(it) { NamePatternsScreen(nav) } }
    entry<Route.Appearance> { Guarded(it) { AppearanceScreen(nav) } }
    entry<Route.Notifications> { Guarded(it) { NotificationsScreen(nav) } }
    entry<Route.Security> { Guarded(it) { SecurityScreen(nav) } }
    entry<Route.Automation> { Guarded(it) { AutomationScreen(nav) } }
    entry<Route.Backup> { Guarded(it) { BackupScreen(nav) } }
    entry<Route.Updates> { Guarded(it) { UpdatesScreen(nav) } }
    entry<Route.Support> { Guarded(it) { SupportScreen(nav) } }
    entry<Route.About> { Guarded(it) { AboutScreen(nav) } }
    entry<Route.Licenses> { Guarded(it) { LicensesScreen(nav) } }
}

@Composable
internal fun Guarded(route: Route, content: @Composable () -> Unit) {
    if (isSettingsRoute(route)) SettingsGate(content) else content()
}
