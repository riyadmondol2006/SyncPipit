package com.riyadm.syncpipit.ui.lock

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R

const val MIN_PIN = 4
const val MAX_PIN = 12

/**
 * Full-size PIN entry. The PIN is held by the caller in plain memory only; it is never saved with the screen state.
 * [message] replaces [text] after a mistake.
 */
@Composable
fun PinScreen(
    title: String,
    text: String,
    pin: String,
    onPin: (String) -> Unit,
    submit: String,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    message: String? = null,
    enabled: Boolean = true,
    onBiometric: (() -> Unit)? = null,
    header: @Composable () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val keys = Modifier.focusRequester(focus).focusable().onKeyEvent { event ->
        if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val digit = event.utf16CodePoint.toChar()
        when {
            digit in '0'..'9' -> { if (pin.length < MAX_PIN) onPin(pin + digit); true }
            event.key == Key.Backspace -> { onPin(pin.dropLast(1)); true }
            event.key == Key.Enter || event.key == Key.NumPadEnter -> { if (pin.length >= MIN_PIN) onSubmit(); true }
            else -> false
        }
    }
    BoxWithConstraints(modifier.then(keys).fillMaxSize(), contentAlignment = Alignment.Center) {
        val sideBySide = maxWidth > maxHeight && maxHeight < 600.dp
        val prompt: @Composable () -> Unit = {
            Column(Modifier.widthIn(max = 360.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // On a short screen the button matters more than the picture.
                if (sideBySide || this@BoxWithConstraints.maxHeight >= 600.dp) header()
                Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                Text(
                    message ?: text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (message == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    // Room for two lines, so that a message does not move the keys under the finger.
                    modifier = Modifier.padding(top = 8.dp).heightIn(min = 40.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                PinDots(pin.length)
            }
        }
        val pad: @Composable (Dp) -> Unit = { key ->
            Column(Modifier.widthIn(max = 320.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Keys(pin, onPin, enabled, key, onBiometric)
                Button(onSubmit, Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 52.dp), enabled = enabled && pin.length >= MIN_PIN) { Text(submit) }
            }
        }
        if (sideBySide) {
            Row(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { prompt() }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { pad(((this@BoxWithConstraints.maxHeight - 130.dp) / 4).coerceIn(48.dp, 72.dp)) }
            }
        } else {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                prompt()
                Spacer(Modifier.height(24.dp))
                pad(((this@BoxWithConstraints.maxHeight - 340.dp) / 4).coerceIn(52.dp, 76.dp))
            }
        }
    }
}

@Composable
private fun PinDots(count: Int) {
    val description = pluralStringResource(R.plurals.lock_digits_entered, count, count)
    Row(
        Modifier.padding(top = 16.dp).height(16.dp).clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(maxOf(MIN_PIN, count)) { index ->
            val color = animateColorAsState(if (index < count) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.size(12.dp).clip(CircleShape).background(color.value))
        }
    }
}

@Composable
private fun Keys(pin: String, onPin: (String) -> Unit, enabled: Boolean, size: Dp, onBiometric: (() -> Unit)?) {
    val haptics = LocalHapticFeedback.current
    val gap = 12.dp
    fun add(digit: Char) {
        haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
        if (pin.length < MAX_PIN) onPin(pin + digit)
    }
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        for (row in listOf("123", "456", "789")) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) { row.forEach { digit -> DigitKey(digit, size, enabled) { add(digit) } } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            if (onBiometric != null) {
                IconKey(R.drawable.ic_fingerprint, stringResource(R.string.lock_use_biometrics), size, true, onBiometric)
            } else {
                Spacer(Modifier.size(size))
            }
            DigitKey('0', size, enabled) { add('0') }
            IconKey(R.drawable.ic_backspace, stringResource(R.string.lock_delete_digit), size, enabled && pin.isNotEmpty()) { onPin(pin.dropLast(1)) }
        }
    }
}

@Composable
private fun DigitKey(digit: Char, size: Dp, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick, Modifier.size(size), enabled, CircleShape, MaterialTheme.colorScheme.surfaceContainerHigh) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                "%d".format(digit.digitToInt()),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
            )
        }
    }
}

@Composable
private fun IconKey(icon: Int, label: String, size: Dp, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick, Modifier.size(size), enabled, CircleShape, MaterialTheme.colorScheme.surface) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), label, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f))
        }
    }
}
