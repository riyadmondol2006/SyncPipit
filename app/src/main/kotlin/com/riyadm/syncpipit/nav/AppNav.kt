package com.riyadm.syncpipit.nav

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEvent
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.ui.accounts.accountEntries
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.Messages
import com.riyadm.syncpipit.ui.components.windowWidth
import com.riyadm.syncpipit.ui.main.mainEntries
import com.riyadm.syncpipit.ui.main.shell.TabItems
import com.riyadm.syncpipit.ui.main.shell.Tabs
import com.riyadm.syncpipit.ui.main.shell.TabsScreen
import com.riyadm.syncpipit.ui.main.shell.TwoPaneStrategy
import com.riyadm.syncpipit.ui.settings.settingsEntries
import kotlinx.coroutines.flow.MutableStateFlow

/** From here the tabs move from the bottom to a rail at the side. */
private val RailFrom = 600.dp
private val TwoPanesFrom = 840.dp

/** The whole app: back stack, tabs, screen transitions and the message bar. */
@Composable
fun AppNav(container: AppContainer, settings: AppSettings, requested: MutableStateFlow<Route?>) {
    val stack = rememberNavBackStack(if (settings.onboardingDone) Route.Home else Route.Onboarding)
    val nav = remember(stack) { Navigator(stack) }
    val messages: Messages = viewModel { Messages() }
    val pairs by container.pairs.pairs.collectAsStateWithLifecycle(emptyList())

    val request by requested.collectAsStateWithLifecycle()
    LaunchedEffect(request) {
        val route = request ?: return@LaunchedEffect
        requested.value = null
        // Nothing may jump past the introduction.
        if (stack.first() == Route.Onboarding) return@LaunchedEffect
        if (route in Tabs.routes) nav.reset(route) else nav.open(route)
    }

    val width = windowWidth()
    val rail = width >= RailFrom && stack.first() in Tabs.routes
    val screens = remember(nav) {
        entryProvider<NavKey> {
            mainEntries(nav)
            accountEntries(nav)
            settingsEntries(nav)
        }
    }

    CompositionLocalProvider(LocalApp provides container, LocalMessages provides messages) {
        NavigationSuiteScaffold(
            navigationItems = { if (rail) TabItems(nav, NavigationSuiteType.WideNavigationRailCollapsed) },
            navigationSuiteType = if (rail) NavigationSuiteType.WideNavigationRailCollapsed else NavigationSuiteType.None,
            navigationItemVerticalArrangement = Arrangement.Center,
        ) {
            val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
            NavDisplay(
                backStack = stack,
                onBack = nav::back,
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
                sceneStrategies = listOf(TwoPaneStrategy(enabled = width >= TwoPanesFrom && pairs.isNotEmpty()), SinglePaneSceneStrategy()),
                transitionSpec = { push(forward) },
                popTransitionSpec = { pop(forward) },
                predictivePopTransitionSpec = { edge -> peek(edge) },
                entryProvider = { key ->
                    // The tabs share one entry, so changing tab keeps their scroll positions and is not a screen change.
                    if (key in Tabs.routes) {
                        NavEntry(key, contentKey = "tabs", metadata = TwoPaneStrategy.list(isList = key == Route.Folders)) {
                            TabsScreen(nav, screens, swipe = settings.swipeTabs && width < TwoPanesFrom, bottomBar = !rail)
                        }
                    } else {
                        screens(key)
                    }
                },
            )
        }
    }
}

private fun push(forward: Int): ContentTransform =
    slideInHorizontally(tween(220)) { forward * it / 12 } + fadeIn(tween(180)) togetherWith fadeOut(tween(120))

private fun pop(forward: Int): ContentTransform =
    fadeIn(tween(180)) togetherWith slideOutHorizontally(tween(200)) { forward * it / 12 } + fadeOut(tween(150))

/** Follows the finger: the screen slides off its predecessor, which lies still below. A fade would show both at once. */
private fun peek(edge: Int): ContentTransform {
    val away = if (edge == NavigationEvent.EDGE_RIGHT) -1 else 1
    return EnterTransition.None togetherWith slideOutHorizontally(tween(220, easing = LinearEasing)) { away * it }
}
