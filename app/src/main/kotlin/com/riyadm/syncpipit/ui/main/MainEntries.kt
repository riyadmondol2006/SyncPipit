package com.riyadm.syncpipit.ui.main

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.main.activity.ActivityScreen
import com.riyadm.syncpipit.ui.main.activity.RunDetailScreen
import com.riyadm.syncpipit.ui.main.editor.PairEditorScreen
import com.riyadm.syncpipit.ui.main.folders.FoldersScreen
import com.riyadm.syncpipit.ui.main.folders.PairDetailScreen
import com.riyadm.syncpipit.ui.main.home.HomeScreen
import com.riyadm.syncpipit.ui.main.review.ConflictsScreen
import com.riyadm.syncpipit.ui.main.review.PreviewScreen
import com.riyadm.syncpipit.ui.main.review.TrashScreen
import com.riyadm.syncpipit.ui.main.shell.TwoPaneStrategy
import com.riyadm.syncpipit.ui.settings.Guarded

/** Home, activity, folder pairs and everything about syncing them. */
fun EntryProviderScope<NavKey>.mainEntries(nav: Navigator) {
    entry<Route.Home> { HomeScreen(nav) }
    entry<Route.Activity> { ActivityScreen(nav) }
    entry<Route.Folders> { FoldersScreen(nav) }
    entry<Route.PairDetail>(metadata = TwoPaneStrategy.detail) { PairDetailScreen(it.pairId, nav) }
    entry<Route.PairEditor> { Guarded(it) { PairEditorScreen(it.pairId, it.accountId, nav) } }
    entry<Route.Preview> { Guarded(it) { PreviewScreen(it.pairId, nav) } }
    entry<Route.RunDetail> { RunDetailScreen(it.runId, nav) }
    entry<Route.Conflicts> { Guarded(it) { ConflictsScreen(nav) } }
    entry<Route.Trash> { Guarded(it) { TrashScreen(nav) } }
}
