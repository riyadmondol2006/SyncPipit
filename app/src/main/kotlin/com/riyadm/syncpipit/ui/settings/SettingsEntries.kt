package com.riyadm.syncpipit.ui.settings

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.pipitItem

/** Compile-time stand-in; the settings module's own file replaces this one at merge. */
fun EntryProviderScope<NavKey>.settingsEntries(nav: Navigator) {
    entry<Route.More> {
        PipitScreen("More") {
            item { PipitRow("Previous copies", androidx.compose.ui.Modifier.pipitItem(), onClick = { nav.open(Route.Trash) }) }
            item { PipitRow("Conflicts", androidx.compose.ui.Modifier.pipitItem(), onClick = { nav.open(Route.Conflicts) }) }
        }
    }
}
