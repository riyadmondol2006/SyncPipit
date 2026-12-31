package com.riyadm.syncpipit.ui.settings

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.LockSettings
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.lock.AppLock
import com.riyadm.syncpipit.ui.lock.BiometricSupport
import com.riyadm.syncpipit.ui.lock.PinScreen
import com.riyadm.syncpipit.ui.lock.SecureWindow
import com.riyadm.syncpipit.ui.lock.askBiometric
import com.riyadm.syncpipit.ui.lock.biometricSupport
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class PinTask { TURN_ON, CHANGE, TURN_OFF }

@Composable
fun SecurityScreen(nav: Navigator) {
    val app = LocalApp.current
    var task by rememberSaveable { mutableStateOf<PinTask?>(null) }
    val editor = rememberSettingsEditor()
    val current = task
    if (current != null && editor != null) {
        BackHandler { task = null }
        PinTaskScreen(current, { task = null }) { pin ->
            app.secrets.setPin(pin)
            AppLock.unlock()
            editor.update { s -> s.copy(lock = if (pin == null) LockSettings(timeoutSeconds = s.lock.timeoutSeconds) else s.lock.copy(enabled = true)) }
            task = null
        }
        return
    }
    SettingsScreen(stringResource(R.string.security_title), nav::back) { settings ->
        val lock = settings.value.lock
        fun change(change: (LockSettings) -> LockSettings) = settings.update { it.copy(lock = change(it.lock)) }
        item {
            Section(null, Modifier.pipitItem()) {
                SwitchRow(
                    stringResource(R.string.lock_switch), lock.enabled, { on -> task = if (on) PinTask.TURN_ON else PinTask.TURN_OFF },
                    summary = stringResource(R.string.lock_switch_summary), icon = painterResource(R.drawable.ic_lock),
                )
                if (lock.enabled) {
                    PipitRow(stringResource(R.string.lock_change_pin), icon = painterResource(R.drawable.ic_key), onClick = { task = PinTask.CHANGE })
                    BiometricRow(lock.biometrics) { on -> change { it.copy(biometrics = on) } }
                }
            }
        }
        if (lock.enabled) {
            item {
                Section(stringResource(R.string.lock_behaviour), Modifier.pipitItem()) {
                    ChoiceRow(
                        stringResource(R.string.lock_timeout), lock.timeoutSeconds, listOf(15, 30, 60, 120, 300, 600), { timeoutText(it) },
                        { v -> change { it.copy(timeoutSeconds = v) } },
                    )
                    SwitchRow(
                        stringResource(R.string.lock_settings_only), lock.settingsOnly, { on -> change { it.copy(settingsOnly = on) } },
                        summary = stringResource(R.string.lock_settings_only_summary),
                    )
                }
            }
            item { Notice(stringResource(R.string.lock_forgotten), Tone.WARNING, Modifier.pipitItem(), icon = painterResource(R.drawable.ic_warning)) }
        } else {
            item { FootNote(stringResource(R.string.lock_forgotten), Modifier.pipitItem()) }
        }
    }
}

@Composable
private fun timeoutText(seconds: Int) = when {
    seconds < 60 -> pluralStringResource(R.plurals.lock_after_seconds, seconds, seconds)
    else -> pluralStringResource(R.plurals.lock_after_minutes, seconds / 60, seconds / 60)
}

@Composable
private fun BiometricRow(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? FragmentActivity
    val support = remember { biometricSupport(context) }
    if (support == BiometricSupport.NONE || activity == null) return
    val title = stringResource(R.string.lock_biometric_confirm)
    var message by remember { mutableStateOf<String?>(null) }
    SwitchRow(
        stringResource(R.string.lock_biometrics),
        enabled && support == BiometricSupport.READY,
        { on -> if (on) askBiometric(activity, title, { message = null; onChange(true) }, { message = it }) else onChange(false) },
        summary = message ?: stringResource(if (support == BiometricSupport.READY) R.string.lock_biometrics_summary else R.string.lock_biometrics_none),
        icon = painterResource(R.drawable.ic_fingerprint),
        enabled = support == BiometricSupport.READY,
    )
}

/** Asks for the current PIN where one exists, then twice for a new one. [onDone] gets null when the lock was turned off. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PinTaskScreen(task: PinTask, onCancel: () -> Unit, onDone: suspend (String?) -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val attempts by AppLock.attempts.collectAsStateWithLifecycle()
    var verified by remember { mutableStateOf(task == PinTask.TURN_ON) }
    var first by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var wait by remember { mutableLongStateOf(0L) }
    LaunchedEffect(attempts, verified) {
        wait = 0
        while (!verified) {
            wait = attempts.waitMillis(android.os.SystemClock.elapsedRealtime())
            if (wait == 0L) break
            delay(minOf(wait, 1_000))
        }
    }
    SecureWindow(LocalActivity.current)

    fun submit() {
        val entered = pin
        pin = ""
        problem = null
        when {
            !verified -> scope.launch {
                busy = true
                if (AppLock.tryPin(app, entered)) { if (task == PinTask.TURN_OFF) onDone(null) else verified = true } else problem = R.string.lock_wrong_pin
                busy = false
            }
            first == null -> first = entered
            first == entered -> scope.launch {
                busy = true
                onDone(entered)
            }
            else -> {
                first = null
                problem = R.string.lock_mismatch
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onCancel) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_cancel)) } },
            )
        },
    ) { insets ->
        val title = when {
            !verified -> R.string.lock_enter_current
            first == null -> R.string.lock_choose_pin
            else -> R.string.lock_repeat_pin
        }
        val button = when {
            !verified && task == PinTask.TURN_OFF -> R.string.lock_turn_off
            !verified || first == null -> R.string.action_continue
            else -> R.string.lock_save_pin
        }
        PinScreen(
            title = stringResource(title),
            text = stringResource(if (!verified) R.string.lock_enter_current_text else R.string.lock_choose_text),
            pin = pin,
            onPin = { pin = it; problem = null },
            submit = stringResource(button),
            onSubmit = ::submit,
            modifier = Modifier.padding(insets),
            message = if (wait > 0) stringResource(R.string.lock_wait, DateUtils.formatElapsedTime((wait + 999) / 1000)) else problem?.let { stringResource(it) },
            enabled = !busy && wait == 0L,
        )
    }
}
