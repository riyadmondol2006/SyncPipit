package com.riyadm.syncpipit.ui.accounts

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.settings.Guarded

/** Onboarding, permissions and everything about accounts. */
fun EntryProviderScope<NavKey>.accountEntries(nav: Navigator) {
    entry<Route.Onboarding> { OnboardingScreen(nav) }
    entry<Route.Accounts> { Guarded(it) { AccountsScreen(nav) } }
    entry<Route.AccountEditor> { Guarded(it) { AccountEditorScreen(nav, it.accountId) } }
    entry<Route.ChooseProvider> { Guarded(it) { ChooseProviderScreen(nav) } }
    entry<Route.Connect> { Guarded(it) { ConnectScreen(nav, it.providerId, it.accountId) } }
    entry<Route.Permissions> { Guarded(it) { PermissionsScreen(nav) } }
}
