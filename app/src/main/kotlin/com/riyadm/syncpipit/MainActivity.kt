package com.riyadm.syncpipit

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.core.model.ThemeMode
import com.riyadm.syncpipit.nav.AppNav
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.sync.service.SyncNotifications
import com.riyadm.syncpipit.ui.lock.LockGate
import com.riyadm.syncpipit.ui.theme.SyncPipitTheme
import com.riyadm.syncpipit.ui.theme.isDark
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class MainActivity : AppCompatActivity() {
    /** A screen asked for by a notification, widget or shortcut that has not been opened yet. */
    private val requested = MutableStateFlow<Route?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as SyncPipitApp
        app.onLaunch(intent)
        val container = app.container
        // After a restore the back stack already holds the requested screen.
        if (savedInstanceState == null) requested.value = routeIn(intent)

        var ready = false
        splash.setKeepOnScreenCondition { !ready }
        setContent {
            val loaded by container.settings.settings.collectAsStateWithLifecycle(null)
            val settings = loaded ?: return@setContent
            val dark = isDark(settings.theme)
            LaunchedEffect(dark) {
                val status = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                // Lists scroll behind the buttons of the navigation bar; both stay readable only with a veil between them.
                enableEdgeToEdge(status, SystemBarStyle.auto(LIGHT_VEIL, DARK_VEIL) { dark })
                ready = true
            }
            LaunchedEffect(settings.theme) { applyNightMode(settings.theme) }
            SyncPipitTheme(settings.theme, settings.dynamicColor) {
                LockGate(container) { AppNav(container, settings, requested) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Permissions may have changed while the user was in the system settings; Android does not announce that.
        (application as SyncPipitApp).container.sync.reschedule()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeIn(intent)?.let { requested.value = it }
    }

    /** Android draws the splash screen before any of our code runs; this tells it which colours to use next time. */
    private fun applyNightMode(theme: ThemeMode) {
        if (Build.VERSION.SDK_INT < 31) return
        getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (theme) {
                ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.DARK, ThemeMode.BLACK -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }

    companion object {
        private const val EXTRA_ROUTE = "com.riyadm.syncpipit.ROUTE"

        // The colours Android itself uses from version 10 on, and only where there are buttons.
        private val LIGHT_VEIL = Color.argb(0xe6, 0xff, 0xff, 0xff)
        private val DARK_VEIL = Color.argb(0x80, 0x1b, 0x1b, 0x1b)

        /** Opens the app on [route]. Routes only show screens; nothing is changed until the user confirms it there. */
        fun intent(context: Context, route: Route): Intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(EXTRA_ROUTE, Json.encodeToString(Route.serializer(), route))

        /** The activity is exported, so the extra can hold anything; what is not one of our routes is ignored. */
        private fun routeIn(intent: Intent): Route? {
            // Notifications about a sync only know its pair.
            val route = intent.getStringExtra(EXTRA_ROUTE) ?: return intent.getStringExtra(SyncNotifications.EXTRA_PAIR_ID)?.let(Route::PairDetail)
            return try {
                Json.decodeFromString(Route.serializer(), route)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
