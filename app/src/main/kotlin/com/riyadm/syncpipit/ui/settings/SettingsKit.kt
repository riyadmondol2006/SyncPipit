package com.riyadm.syncpipit.ui.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.net.toUri
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** The current settings and the way to change them. Changes are saved even if the screen closes at once. */
class SettingsEditor(val value: AppSettings, private val save: ((AppSettings) -> AppSettings) -> Unit) {
    fun update(change: (AppSettings) -> AppSettings) = save(change)
}

/** Null until the settings are read. */
@Composable
fun rememberSettingsEditor(): SettingsEditor? {
    val app = LocalApp.current
    val settings by app.settings.settings.collectAsStateWithLifecycle(null)
    return settings?.let { value ->
        SettingsEditor(value) { change ->
            appScope.launch {
                app.settings.update(change)
                app.sync.reschedule()
            }
        }
    }
}

/** [PipitScreen] for a page of settings. */
@Composable
fun SettingsScreen(title: String, onBack: () -> Unit, content: LazyListScope.(SettingsEditor) -> Unit) {
    val editor = rememberSettingsEditor()
    PipitScreen(title, onBack = onBack) { if (editor != null) content(editor) }
}

/** At the end of a row that leads somewhere. */
@Composable
fun RowIcon(icon: Int) = Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** An explanation below the group it belongs to. */
@Composable
fun FootNote(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A row that opens a list to pick one of [options] from. */
@Composable
fun <T> ChoiceRow(
    title: String,
    value: T,
    options: List<T>,
    label: @Composable (T) -> String,
    onChange: (T) -> Unit,
    modifier: Modifier = Modifier,
    icon: Painter? = null,
    enabled: Boolean = true,
    dialogText: String? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    PipitRow(title, modifier, label(value), icon, enabled, onClick = { open = true })
    if (open) ChoiceDialog(title, value, if (value in options) options else options + value, label, { open = false; onChange(it) }, { open = false }, dialogText)
}

@Composable
fun <T> ChoiceDialog(
    title: String,
    value: T?,
    options: List<T>,
    label: @Composable (T) -> String,
    onChoose: (T) -> Unit,
    onDismiss: () -> Unit,
    text: String? = null,
    extra: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                if (text != null) Text(text, Modifier.padding(bottom = 8.dp))
                options.forEach { option -> RadioLine(label(option), option == value, onClick = { onChoose(option) }) }
                extra?.invoke()
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun RadioLine(text: String, selected: Boolean, modifier: Modifier = Modifier, summary: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RadioButton(selected, null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** [ChoiceRow] for amounts: common values, plus any other number typed in. [unit] is what one typed step stands for. */
@Composable
fun AmountRow(
    title: String,
    value: Long,
    presets: List<Long>,
    label: @Composable (Long) -> String,
    customLabel: String,
    unit: Long,
    onChange: (Long) -> Unit,
    enabled: Boolean = true,
    range: LongRange = 1L..1_000_000L,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    PipitRow(title, summary = label(value), enabled = enabled, onClick = { open = true })
    if (open) {
        ChoiceDialog(title, value, if (value in presets) presets else (presets + value).sorted(), label, { open = false; onChange(it) }, { open = false }) {
            TextButton({ open = false; typing = true }) { Text(stringResource(R.string.settings_other_value)) }
        }
    }
    if (typing) {
        InputDialog(
            title = title,
            label = customLabel,
            initial = if (value > 0) (value / unit).toString() else "",
            confirm = stringResource(R.string.action_save),
            keyboard = KeyboardType.Number,
            isValid = { text -> text.toLongOrNull() in range },
            onConfirm = { typing = false; onChange(it.toLong() * unit) },
            onDismiss = { typing = false },
        )
    }
}

/** One text field with the keyboard already open. */
@Composable
fun InputDialog(
    title: String,
    label: String,
    initial: String,
    confirm: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    text: String? = null,
    supporting: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    monospace: Boolean = false,
    isValid: (String) -> Boolean = { it.isNotBlank() },
) {
    var input by rememberSaveable { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (text != null) Text(text, Modifier.padding(bottom = 12.dp))
                OutlinedTextField(
                    input,
                    { input = it },
                    Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text(label) },
                    supportingText = supporting?.let { { Text(it) } },
                    singleLine = true,
                    textStyle = if (monospace) MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onDone = { if (isValid(input.trim())) onConfirm(input.trim()) }),
                )
            }
        },
        confirmButton = { TextButton({ onConfirm(input.trim()) }, enabled = isValid(input.trim())) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    dismiss: String = stringResource(R.string.action_cancel),
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            val colors = if (destructive) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.textButtonColors()
            TextButton({ onDismiss(); onConfirm() }, colors = colors) { Text(confirm) }
        },
        dismissButton = { TextButton(onDismiss) { Text(dismiss) } },
    )
}

/** A command or code to copy. Always left to right; long lines scroll. */
@Composable
fun CodeBox(code: String, modifier: Modifier = Modifier, copyLabel: String = stringResource(R.string.action_copy), secret: Boolean = false) {
    val context = LocalContext.current
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 12.dp, top = 10.dp, bottom = 10.dp)) {
                Text(code, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr), softWrap = false)
            }
        }
        IconButton({ context.copyText(code, secret) }) { Icon(painterResource(R.drawable.ic_copy), copyLabel, Modifier.size(20.dp)) }
    }
}

fun Context.copyText(text: String, secret: Boolean = false) {
    val clip = ClipData.newPlainText(getString(R.string.app_name), text)
    if (secret) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
        }
    }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    // Android 13 and later show their own confirmation.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
}

/** Opens [url] in the browser; without one the address is copied instead. */
fun Context.openUrl(url: String) = openOrElse(Intent(Intent.ACTION_VIEW, url.toUri())) {
    copyText(url)
    Toast.makeText(this, R.string.no_browser, Toast.LENGTH_LONG).show()
}

/** Starts [intent]; system settings pages do not exist on every device. */
fun Context.openOrElse(intent: Intent, fallback: () -> Unit) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        fallback()
    } catch (_: SecurityException) {
        fallback()
    }
}
