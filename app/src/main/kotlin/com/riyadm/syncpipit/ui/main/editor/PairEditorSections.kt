package com.riyadm.syncpipit.ui.main.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.PairEncryption
import com.riyadm.syncpipit.core.plan.SyncFilter
import com.riyadm.syncpipit.core.util.DateFolders
import com.riyadm.syncpipit.core.util.NamePattern
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.ui.components.ConfirmDialog
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.label
import com.riyadm.syncpipit.ui.theme.status
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private typealias Edit = ((FolderPair) -> FolderPair) -> Unit

@Composable
fun FileRules(pair: FolderPair, settings: AppSettings, edit: Edit) {
    SwitchRow(stringResource(R.string.files_hidden), pair.excludeHidden, { on -> edit { it.copy(excludeHidden = on) } }, summary = stringResource(R.string.files_hidden_text))
    SwitchRow(stringResource(R.string.files_subfolders), pair.excludeSubfolders, { on -> edit { it.copy(excludeSubfolders = on) } })
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp)) {
        Patterns(stringResource(R.string.files_exclude), stringResource(R.string.files_exclude_text), pair.excludePatterns) { new -> edit { it.copy(excludePatterns = new) } }
        Patterns(stringResource(R.string.files_include), stringResource(R.string.files_include_text), pair.includePatterns) { new -> edit { it.copy(includePatterns = new) } }
        Tester(pair, settings)
    }
}

@Composable
private fun Patterns(title: String, help: String, patterns: List<String>, onChange: (List<String>) -> Unit) {
    // What is still in the field counts, too: whoever presses Save without the plus sign means it.
    var typing by rememberSaveable { mutableStateOf("") }
    var added by rememberSaveable { mutableStateOf(patterns) }
    val update = { list: List<String>, text: String ->
        added = list
        typing = text
        onChange((list + text.trim()).filter { it.isNotEmpty() }.distinct())
    }
    val add = { update((added + typing.trim()).filter { it.isNotEmpty() }.distinct(), "") }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (added.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                added.forEach { pattern ->
                    InputChip(false, { update(added - pattern, typing) }, { Text(pattern) }, trailingIcon = {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.files_remove, pattern), Modifier.size(18.dp))
                    })
                }
            }
        }
        OutlinedTextField(
            value = typing,
            onValueChange = { update(added, it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.files_pattern)) },
            supportingText = { Text(help) },
            trailingIcon = if (typing.isBlank()) null else {
                { IconButton(add) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.main_add)) } }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions { add() },
        )
    }
}

/** Answers "would this file be synced?" with the very check the planner uses. */
@Composable
private fun Tester(pair: FolderPair, settings: AppSettings) {
    var path by rememberSaveable { mutableStateOf("") }
    val filter = remember(pair, settings) { SyncFilter(pair, settings) }
    val name = path.trim().trimStart('/')
    val skip = if (name.isEmpty()) null else filter.check(name, isDir = false)
    val by = if (skip == null) null else remember(pair, settings, name) { (settings.excludePatterns + pair.excludePatterns).find { NamePattern.parse(it)?.matches(name) == true } }
    OutlinedTextField(
        value = path,
        onValueChange = { path = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.files_test)) },
        placeholder = { Text(stringResource(R.string.files_test_hint)) },
        supportingText = {
            val result = when {
                name.isEmpty() -> stringResource(R.string.files_test_text)
                skip == null -> stringResource(R.string.files_test_synced)
                by != null -> stringResource(R.string.files_test_by, by)
                else -> stringResource(skip.label)
            }
            Text(
                result,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = when {
                    name.isEmpty() -> MaterialTheme.colorScheme.onSurfaceVariant
                    skip == null -> MaterialTheme.status.success
                    else -> MaterialTheme.status.warning
                },
            )
        },
        trailingIcon = if (name.isEmpty()) null else {
            { Icon(painterResource(if (skip == null) R.drawable.ic_check else R.drawable.ic_visibility_off), null) }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
    )
}

private val DatePresets = listOf("{yyyy}/{MM}", "{yyyy}/{MM}/{dd}", "{yyyy}", "{yyyy}-{MM}")

@Composable
fun DateFolderRules(pair: FolderPair, edit: Edit) {
    val template = pair.dateFolderTemplate
    SwitchRow(
        stringResource(R.string.dates_use),
        template != null,
        { on -> edit { it.copy(dateFolderTemplate = if (on) DatePresets.first() else null) } },
        summary = stringResource(R.string.dates_text),
    )
    if (template == null) return
    // Its own text for the same reason as the name field; a preset replaces it.
    var text by rememberSaveable { mutableStateOf(template) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val now = remember { System.currentTimeMillis() }
            DatePresets.forEach { preset ->
                FilterChip(template == preset, { text = preset; edit { it.copy(dateFolderTemplate = preset) } }, { Text(DateFolders.format(preset, now, ZoneId.systemDefault())) })
            }
        }
        val valid = DateFolders.isValid(template)
        OutlinedTextField(
            value = text,
            onValueChange = { new -> text = new; edit { it.copy(dateFolderTemplate = new) } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.dates_template)) },
            supportingText = { Text(if (valid) stringResource(R.string.dates_tokens, DateFolders.TOKENS.joinToString(" ") { "{$it}" }) else stringResource(R.string.find_date_folder)) },
            isError = !valid,
            singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        )
        if (valid) {
            val folder = remember(template) { DateFolders.format(template, System.currentTimeMillis(), ZoneId.systemDefault()) }
            Text(
                stringResource(R.string.dates_example, RelPath.join(RelPath.join(pair.remoteRoot, folder), "IMG_2041.jpg")),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun EncryptionRules(model: PairEditorModel, state: EditorState) {
    val pair = state.pair
    val encryption = pair.encryption
    var turningOff by rememberSaveable { mutableStateOf(false) }
    SwitchRow(
        stringResource(R.string.encryption_use),
        encryption != null,
        { on ->
            if (!on && state.original?.encryption != null) turningOff = true
            else model.edit { it.copy(encryption = if (on) state.original?.encryption ?: PairEncryption() else null) }
        },
        summary = stringResource(R.string.encryption_text),
    )
    if (turningOff) {
        ConfirmDialog(
            stringResource(R.string.encryption_off_title), stringResource(R.string.encryption_off_text), stringResource(R.string.encryption_off),
            { model.edit { it.copy(encryption = null) } }, { turningOff = false }, destructive = true,
        )
    }
    if (encryption == null) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
        Notice(stringResource(R.string.encryption_warning), Tone.WARNING, title = stringResource(R.string.encryption_warning_title), icon = painterResource(R.drawable.ic_warning))
        if (state.hasPassword) {
            Text(stringResource(R.string.encryption_set), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            if (state.original?.encryption != null) Text(stringResource(R.string.encryption_again), style = MaterialTheme.typography.bodyMedium)
            val shown = state.draft.attempted
            Password(model.password, stringResource(R.string.encryption_password), pluralStringResource(R.plurals.find_password_short, MIN_PASSWORD, MIN_PASSWORD), shown && state.findings.any { it.kind == Finding.Kind.PASSWORD_SHORT })
            val differs = state.findings.any { it.kind == Finding.Kind.PASSWORD_DIFFERENT } && (shown || model.passwordAgain.text.length >= model.password.text.length)
            Password(model.passwordAgain, stringResource(R.string.encryption_password_again), if (differs) stringResource(R.string.find_password_different) else null, differs)
        }
        Recovery(model, state)
    }
    SwitchRow(
        stringResource(R.string.encryption_names),
        encryption.encryptNames,
        { on -> model.edit { it.copy(encryption = PairEncryption(on)) } },
        summary = stringResource(if (state.original?.encryption == null) R.string.encryption_names_text else R.string.encryption_names_fixed),
        // Files already there have been named one way; the other way would not find them.
        enabled = state.original?.encryption == null,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Password(field: TextFieldState, label: String, help: String?, wrong: Boolean) {
    var visible by remember { mutableStateOf(false) }
    OutlinedSecureTextField(
        state = field,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = help?.let { { Text(it) } },
        isError = wrong,
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        trailingIcon = {
            IconButton({ visible = !visible }) {
                Icon(painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility), stringResource(if (visible) R.string.encryption_hide else R.string.encryption_show))
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
    )
}

/** Writes the password and what it belongs to into a file of the user's choice. */
@Composable
private fun Recovery(model: PairEditorModel, state: EditorState) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val messages = LocalMessages.current
    val pair = state.pair
    val done = stringResource(R.string.encryption_recovery_saved)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        messages?.launch(done) {
            val names = resources.getString(if (pair.encryption?.encryptNames == true) R.string.main_yes else R.string.main_no)
            val text = resources.getString(R.string.recovery_file, pair.displayName(), state.account?.name.orEmpty(), pair.remoteRoot, names, model.currentPassword().orEmpty())
            withContext(Dispatchers.IO) {
                // "wt" empties a file that is being replaced; the default mode can leave its old end behind.
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "No access to the chosen file" }.use { it.write(text.toByteArray()) }
            }
        }
    }
    val ready = state.hasPassword || state.findings.none { it.kind == Finding.Kind.PASSWORD_SHORT || it.kind == Finding.Kind.PASSWORD_DIFFERENT }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton({ launcher.launch(resources.getString(R.string.recovery_name, pair.displayName().replace('/', ' '))) }, enabled = ready) { Text(stringResource(R.string.encryption_recovery)) }
    }
    Text(stringResource(R.string.encryption_recovery_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
