package com.riyadm.syncpipit.nav

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Every destination. Screens receive ids, never objects, so they survive process death. */
@Serializable
sealed interface Route : NavKey {
    // Tabs
    @Serializable data object Home : Route
    @Serializable data object Activity : Route
    @Serializable data object Folders : Route
    @Serializable data object More : Route

    // Sync
    /** Null creates a new pair. */
    @Serializable data class PairEditor(val pairId: String? = null, val accountId: String? = null) : Route
    @Serializable data class PairDetail(val pairId: String) : Route
    @Serializable data class Preview(val pairId: String) : Route
    @Serializable data class RunDetail(val runId: Long) : Route
    @Serializable data object Conflicts : Route
    @Serializable data object Trash : Route

    // Accounts and setup
    @Serializable data object Onboarding : Route
    @Serializable data object Accounts : Route
    @Serializable data class AccountEditor(val accountId: String) : Route
    @Serializable data object ChooseProvider : Route
    @Serializable data class Connect(val providerId: String, val accountId: String? = null) : Route
    @Serializable data object Permissions : Route

    // Settings
    @Serializable data object SyncSettings : Route
    @Serializable data object ScheduleSettings : Route
    @Serializable data object SafetySettings : Route
    @Serializable data object NamePatterns : Route
    @Serializable data object Appearance : Route
    @Serializable data object Notifications : Route
    @Serializable data object Security : Route
    @Serializable data object Automation : Route
    @Serializable data object Backup : Route
    @Serializable data object Updates : Route
    @Serializable data object Support : Route
    @Serializable data object About : Route
    @Serializable data object Licenses : Route
}

/** The main activity is exported, so [extra] can hold anything. What is not one of our routes, or names none of the [services], is ignored. */
internal fun requestedRoute(extra: String?, services: Collection<String>): Route? = try {
    extra?.let { Json.decodeFromString(Route.serializer(), it) }?.takeIf { it !is Route.Connect || it.providerId in services }
} catch (_: IllegalArgumentException) { // includes SerializationException
    null
}

/** The back stack. [open] ignores a second tap on the destination already on top. */
class Navigator(private val stack: MutableList<NavKey>) {
    val current: NavKey? get() = stack.lastOrNull()

    /** The open tab, or onboarding. */
    val root: NavKey? get() = stack.firstOrNull()

    fun open(route: Route) {
        if (stack.lastOrNull() != route) stack.add(route)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Switches tab, or replaces everything after onboarding. */
    fun reset(route: Route) {
        stack.clear()
        stack.add(route)
    }

    /** Pops up to and including [route]'s type, then opens [then]. */
    fun replaceTop(then: Route) {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        stack.add(then)
    }
}
