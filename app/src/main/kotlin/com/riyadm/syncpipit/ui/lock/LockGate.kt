package com.riyadm.syncpipit.ui.lock

import android.app.Activity
import android.os.Build
import android.os.SystemClock
import android.text.format.DateUtils
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.LockSettings
import com.riyadm.syncpipit.nav.Route
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.WeakHashMap

/** Screens that "protect settings only" locks: everything that changes the setup or can remove files. */
fun isSettingsRoute(route: NavKey?): Boolean = when (route) {
    is Route -> when (route) {
        Route.Home, Route.Activity, Route.Folders, is Route.PairDetail, is Route.RunDetail,
        Route.Onboarding, Route.Support, Route.About, Route.Licenses -> false
        else -> true
    }
    else -> false
}

/**
 * Shows [content] when the app is unlocked, else the PIN screen. Wrap the whole UI in it.
 *
 * Locked content leaves the composition, dialogs included, and comes back with its saved state. "Settings only" protection
 * is not handled here: wrap each screen that [isSettingsRoute] names in a [SettingsGate].
 */
@Composable
fun LockGate(app: AppContainer = LocalApp.current, content: @Composable () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(app) { AppLock.start(context, app) }
    val settings by AppLock.settings.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.CREATED)
    val unlocked by AppLock.unlocked.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.CREATED)
    val lock = settings
    val holder = rememberSaveableStateHolder()
    RecentsPreview(hidden = lock == null || lock.enabled && !lock.settingsOnly)
    when {
        lock == null -> Surface(Modifier.fillMaxSize()) {}
        lock.enabled && !lock.settingsOnly && !unlocked -> LockScreen(app, lock)
        else -> holder.SaveableStateProvider("content") { content() }
    }
}

/** Asks for the PIN before one protected screen in "settings only" mode; status and "Sync now" stay usable. */
@Composable
fun SettingsGate(content: @Composable () -> Unit) {
    val settings by AppLock.settings.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.CREATED)
    val unlocked by AppLock.unlocked.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.CREATED)
    val lock = settings
    val holder = rememberSaveableStateHolder()
    if (lock != null && lock.enabled && lock.settingsOnly && !unlocked) LockScreen(LocalApp.current, lock) else holder.SaveableStateProvider("content") { content() }
}

/**
 * For actions that change the setup from a screen that stays open in "settings only" mode, such as switching a folder pair
 * off. Runs the action at once when unlocked, else after the PIN. Leaving the PIN screen drops the action.
 */
@Composable
fun rememberProtected(): (action: () -> Unit) -> Unit {
    val settings by AppLock.settings.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.CREATED)
    val unlocked by AppLock.unlocked.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.CREATED)
    var waiting by remember { mutableStateOf<(() -> Unit)?>(null) }
    val lock = settings
    val locked = lock != null && lock.enabled && lock.settingsOnly && !unlocked
    LaunchedEffect(locked) {
        if (!locked) {
            val action = waiting
            waiting = null
            action?.invoke()
        }
    }
    if (locked && waiting != null) {
        Dialog({ waiting = null }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            LockScreen(LocalApp.current, lock)
        }
    }
    return { action -> if (locked) waiting = action else action() }
}

@Composable
private fun LockScreen(app: AppContainer, lock: LockSettings) {
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val attempts by AppLock.attempts.collectAsStateWithLifecycle()
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var biometricMessage by remember { mutableStateOf<String?>(null) }
    var wait by remember { mutableLongStateOf(attempts.waitMillis(SystemClock.elapsedRealtime())) }

    SecureWindow(activity)
    LaunchedEffect(attempts) {
        while (true) {
            wait = attempts.waitMillis(SystemClock.elapsedRealtime())
            if (wait == 0L) break
            delay(minOf(wait, 1_000))
        }
    }

    val biometricTitle = stringResource(R.string.lock_title)
    val biometrics = lock.biometrics && activity is FragmentActivity && biometricSupport(activity) == BiometricSupport.READY
    val ask = {
        if (activity is FragmentActivity) askBiometric(activity, biometricTitle, AppLock::unlock) { biometricMessage = it }
    }
    if (biometrics) {
        var asked by remember { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) {
            if (!asked) {
                asked = true
                ask()
            }
            onPauseOrDispose {}
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        PinScreen(
            title = stringResource(if (lock.settingsOnly) R.string.lock_title_settings else R.string.lock_title),
            text = stringResource(R.string.lock_enter_pin),
            pin = pin,
            onPin = { pin = it; wrong = false; biometricMessage = null },
            submit = stringResource(R.string.lock_unlock),
            onSubmit = {
                if (!checking && wait == 0L) {
                    checking = true
                    scope.launch {
                        wrong = !AppLock.tryPin(app, pin)
                        pin = ""
                        checking = false
                    }
                }
            },
            modifier = Modifier.safeDrawingPadding(),
            message = when {
                wait > 0 -> stringResource(R.string.lock_wait, DateUtils.formatElapsedTime((wait + 999) / 1000))
                wrong -> stringResource(R.string.lock_wrong_pin)
                else -> biometricMessage
            },
            enabled = wait == 0L && !checking,
            onBiometric = if (biometrics) ask else null,
        ) {
            Box(Modifier.padding(bottom = 16.dp)) { Image(painterResource(R.drawable.pipit_mark), null, Modifier.size(64.dp)) }
        }
    }
}

/** No screenshots, screen sharing or recents preview while [activity] shows something secret. */
@Composable
fun SecureWindow(activity: Activity?) {
    DisposableEffect(activity) {
        activity?.let { secure(it, 1) }
        onDispose { activity?.let { secure(it, -1) } }
    }
}

/** How many parts of the screen want [activity] kept secret; one leaving must not expose the others. */
private val secrecy = WeakHashMap<Activity, Int>()

private fun secure(activity: Activity, change: Int) {
    val wanted = (secrecy[activity] ?: 0) + change
    secrecy[activity] = wanted
    if (wanted > 0) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

/** The recents screen would otherwise keep a picture of the unlocked app. */
@Composable
private fun RecentsPreview(hidden: Boolean) {
    val activity = LocalActivity.current ?: return
    if (Build.VERSION.SDK_INT >= 33) {
        LaunchedEffect(activity, hidden) { activity.setRecentsScreenshotEnabled(!hidden) }
    } else if (hidden) {
        // Older versions can only do this together with blocking screenshots.
        SecureWindow(activity)
    }
}
