package com.riyadm.syncpipit.ui.accounts

import androidx.compose.material3.Text
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.PipitScreen

/** Compile-time stand-in; the accounts module's own file replaces this one at merge. */
fun EntryProviderScope<NavKey>.accountEntries(nav: Navigator) {
    entry<Route.Onboarding> { PipitScreen("Onboarding") {} }
    entry<Route.Accounts> { PipitScreen("Accounts", onBack = nav::back) {} }
    entry<Route.AccountEditor> { PipitScreen("AccountEditor", onBack = nav::back) { item { Text(it.accountId) } } }
    entry<Route.ChooseProvider> { PipitScreen("ChooseProvider", onBack = nav::back) {} }
    entry<Route.Connect> { PipitScreen("Connect", onBack = nav::back) { item { Text(it.providerId) } } }
    entry<Route.Permissions> { PipitScreen("Permissions", onBack = nav::back) {} }
}
