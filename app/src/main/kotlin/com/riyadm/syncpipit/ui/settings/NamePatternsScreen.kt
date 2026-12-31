package com.riyadm.syncpipit.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.util.NamePattern
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.StatusPill
import com.riyadm.syncpipit.ui.components.pipitItem

@Composable
fun NamePatternsScreen(nav: Navigator) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var resetting by rememberSaveable { mutableStateOf(false) }
    SettingsScreen(stringResource(R.string.patterns_title), nav::back) { settings ->
        val patterns = settings.value.excludePatterns
        fun save(list: List<String>) = settings.update { it.copy(excludePatterns = list.distinct()) }
        item { FootNote(stringResource(R.string.patterns_intro), Modifier.pipitItem()) }
        item {
            Section(stringResource(R.string.patterns_list), Modifier.pipitItem()) {
                patterns.forEach { pattern ->
                    PatternRow(pattern, onEdit = { editing = pattern }, onDelete = { save(patterns - pattern) })
                }
                if (patterns.isEmpty()) {
                    Text(stringResource(R.string.patterns_empty), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(Modifier.padding(horizontal = 8.dp)) {
                    TextButton({ editing = "" }) {
                        Icon(painterResource(R.drawable.ic_add), null, Modifier.padding(end = 8.dp))
                        Text(stringResource(R.string.patterns_add))
                    }
                    if (patterns != AppSettings.DEFAULT_EXCLUDES) TextButton({ resetting = true }) { Text(stringResource(R.string.patterns_reset)) }
                }
            }
            editing?.let { old ->
                InputDialog(
                    title = stringResource(if (old.isEmpty()) R.string.patterns_add else R.string.patterns_edit),
                    label = stringResource(R.string.patterns_field),
                    initial = old,
                    confirm = stringResource(R.string.action_save),
                    supporting = stringResource(R.string.patterns_field_help),
                    monospace = true,
                    onConfirm = { new -> editing = null; save(if (old.isEmpty()) patterns + new else patterns.map { if (it == old) new else it }) },
                    onDismiss = { editing = null },
                )
            }
            if (resetting) {
                ConfirmDialog(
                    stringResource(R.string.patterns_reset_title), stringResource(R.string.patterns_reset_text), stringResource(R.string.patterns_reset),
                    { save(AppSettings.DEFAULT_EXCLUDES) }, { resetting = false },
                )
            }
        }
        item { Tester(patterns, Modifier.pipitItem()) }
        item { SyntaxHelp(Modifier.pipitItem()) }
    }
}

@Composable
private fun PatternRow(pattern: String, onEdit: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(pattern, Modifier.weight(1f), style = codeStyle())
        IconButton(onEdit) { Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.patterns_edit_named, pattern), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        IconButton(onDelete) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.patterns_remove_named, pattern), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun codeStyle() = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr)

/** Shows at once which pattern, if any, leaves out a given path. */
@Composable
fun Tester(patterns: List<String>, modifier: Modifier = Modifier) {
    var path by rememberSaveable { mutableStateOf("Trips/.thumbnails/beach.jpg") }
    val hit = remember(patterns, path) { path.trim().trim('/').takeIf { it.isNotEmpty() }?.let { text -> patterns.find { NamePattern.parse(it)?.matches(text) == true } } }
    Section(stringResource(R.string.patterns_test), modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                path, { path = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.patterns_test_path)) },
                textStyle = codeStyle(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions.Default,
            )
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                if (hit != null) {
                    StatusPill(stringResource(R.string.patterns_skipped_by, hit), Tone.WARNING, icon = painterResource(R.drawable.ic_filter))
                } else {
                    StatusPill(stringResource(R.string.patterns_synced), Tone.SUCCESS, icon = painterResource(R.drawable.ic_check))
                }
            }
        }
    }
}

@Composable
private fun SyntaxHelp(modifier: Modifier) {
    Section(stringResource(R.string.patterns_syntax), modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SyntaxLine("*.tmp", R.string.syntax_star)
            SyntaxLine("IMG_????.jpg", R.string.syntax_question)
            SyntaxLine("*.{jpg,png}", R.string.syntax_braces)
            SyntaxLine("part{1..80}.rar", R.string.syntax_range)
            SyntaxLine("[a-c]*", R.string.syntax_class)
            SyntaxLine("[!0-9]*", R.string.syntax_not_class)
            SyntaxLine("Cache", R.string.syntax_folder)
            SyntaxLine("/Private", R.string.syntax_anchor)
            SyntaxLine("Work/**/draft*", R.string.syntax_deep)
            SyntaxLine("\\[old\\]*", R.string.syntax_escape)
            Text(stringResource(R.string.syntax_case), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SyntaxLine(example: String, meaning: Int) {
    Column {
        Text(example, style = codeStyle())
        Text(stringResource(meaning), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
