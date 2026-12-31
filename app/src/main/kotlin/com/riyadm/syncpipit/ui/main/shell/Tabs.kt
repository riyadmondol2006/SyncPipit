package com.riyadm.syncpipit.ui.main.shell

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter

enum class Tab(val route: Route, @StringRes val label: Int, @DrawableRes val icon: Int, @DrawableRes val selectedIcon: Int) {
    HOME(Route.Home, R.string.tab_home, R.drawable.ic_home, R.drawable.ic_home_filled),
    ACTIVITY(Route.Activity, R.string.tab_activity, R.drawable.ic_history, R.drawable.ic_history_filled),
    FOLDERS(Route.Folders, R.string.tab_folders, R.drawable.ic_folder, R.drawable.ic_folder_filled),
    MORE(Route.More, R.string.tab_more, R.drawable.ic_more, R.drawable.ic_more_filled),
}

object Tabs {
    val routes: List<Route> = Tab.entries.map { it.route }

    /** Emits a tab's route when the user taps the tab that is already open. */
    internal val reselected = MutableSharedFlow<Route>(extraBufferCapacity = 1)
}

/** Large text would cut the four short labels off; their icons and TalkBack names carry the same meaning. */
private const val MaxLabelScale = 1.3f

/** The four destinations, for the bar or the rail. */
@Composable
fun TabItems(nav: Navigator, type: NavigationSuiteType) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(MaxLabelScale))) {
        Tab.entries.forEach { tab ->
            val selected = nav.root == tab.route
            NavigationSuiteItem(
                selected = selected,
                onClick = {
                    if (nav.current == tab.route) Tabs.reselected.tryEmit(tab.route) else nav.reset(tab.route)
                },
                icon = { Icon(painterResource(if (selected) tab.selectedIcon else tab.icon), null) },
                label = { Text(stringResource(tab.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationSuiteType = type,
            )
        }
    }
}

/**
 * All four tabs behind one back stack entry. Pages keep their scroll position while another tab is open, and Back returns to
 * Home before it leaves the app.
 */
@Composable
fun TabsScreen(nav: Navigator, screens: (NavKey) -> NavEntry<NavKey>, swipe: Boolean, bottomBar: Boolean) {
    val current = Tabs.routes.indexOf(nav.root).coerceAtLeast(0)
    val pager = rememberPagerState(current) { Tabs.routes.size }
    val currentNow = rememberUpdatedState(current)
    val fade = remember { Animatable(1f) }

    LaunchedEffect(current) {
        if (pager.currentPage == current && !pager.isScrollInProgress) return@LaunchedEffect
        if (swipe) {
            pager.animateScrollToPage(current)
        } else {
            fade.snapTo(0f)
            pager.scrollToPage(current)
            fade.animateTo(1f, tween(160))
        }
    }
    LaunchedEffect(swipe) {
        fade.snapTo(1f)
        // Only a finished swipe moves the selection; pages passed on the way to a tapped tab do not.
        if (swipe) snapshotFlow { pager.settledPage }.drop(1).filter { it != currentNow.value }.collect { nav.reset(Tabs.routes[it]) }
    }
    BackHandler(enabled = current != 0 && nav.current == nav.root) { nav.reset(Route.Home) }

    val type = if (bottomBar) NavigationSuiteType.ShortNavigationBarCompact else NavigationSuiteType.None
    NavigationSuiteScaffold(navigationItems = { if (bottomBar) TabItems(nav, type) }, navigationSuiteType = type) {
        HorizontalPager(pager, Modifier.graphicsLayer { alpha = fade.value }, userScrollEnabled = swipe, key = { it }) { page ->
            screens(Tabs.routes[page]).Content()
        }
    }
}

/** Tapping the open tab again scrolls its list back to the top. */
@Composable
fun ScrollUpOnReselect(route: Route, list: LazyListState) {
    LaunchedEffect(route, list) {
        Tabs.reselected.filter { it == route }.collect { list.animateScrollToItem(0) }
    }
}
