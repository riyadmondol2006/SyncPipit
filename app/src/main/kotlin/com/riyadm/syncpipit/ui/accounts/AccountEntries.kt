package com.riyadm.syncpipit.ui.accounts

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.pipitItem

/** Compile-time stand-in; the accounts module's own file replaces this one at merge. */
fun EntryProviderScope<NavKey>.accountEntries(nav: Navigator) {
    entry<Route.Onboarding> {
        val app = LocalApp.current
        val messages = LocalMessages.current
        PipitScreen("Onboarding") {
            item {
                PipitRow("Continue", Modifier.pipitItem(), onClick = {
                    messages?.launch {
                        app.settings.update { it.copy(onboardingDone = true) }
                        nav.reset(Route.Home)
                    }
                })
            }
        }
    }
    entry<Route.Accounts> { PipitScreen("Accounts", onBack = nav::back) {} }
    entry<Route.AccountEditor> { PipitScreen("AccountEditor", onBack = nav::back) { item { Text(it.accountId) } } }
    entry<Route.ChooseProvider> { PipitScreen("ChooseProvider", onBack = nav::back) {} }
    entry<Route.Connect> { PipitScreen("Connect", onBack = nav::back) { item { Text(it.providerId) } } }
    entry<Route.Permissions> { PipitScreen("Permissions", onBack = nav::back) {} }
}
