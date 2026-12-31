package com.riyadm.syncpipit.ui.settings

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.core.contract.BackupException
import com.riyadm.syncpipit.core.contract.BackupProblem
import com.riyadm.syncpipit.core.contract.BackupSummary
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.IOException
import java.time.LocalDate

private const val MIN_PASSWORD = 8

sealed interface BackupState {
    data object Idle : BackupState
    data object Working : BackupState
    data class Saved(val withSignIns: Boolean) : BackupState
    data class Found(val file: Uri, val summary: BackupSummary, val wrongPassword: Boolean = false) : BackupState
    data class Restored(val summary: BackupSummary, val withSignIns: Boolean) : BackupState
    data class Failed(val reason: BackupProblem?) : BackupState
}

/** Keeps the chosen password while the system file picker is open. It is never written to the saved screen state. */
class BackupModel : ViewModel() {
    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state.asStateFlow()

    private class Export(val password: String?)

    private var export: Export? = null

    fun prepare(password: String?) {
        export = Export(password)
    }

    /** Runs to the end even if the screen closes, so no half-written file is left behind. */
    fun save(app: AppContainer, files: ContentResolver, target: Uri) {
        val export = export
        this.export = null
        _state.value = BackupState.Working
        appScope.launch {
            _state.value = try {
                // The process was restarted while the picker was open, and with it went the password.
                if (export == null) throw IOException("No export prepared")
                withContext(Dispatchers.IO) {
                    val out = files.openOutputStream(target, "wt") ?: throw IOException("Cannot write")
                    out.use { app.backup.export(it, export.password) }
                }
                BackupState.Saved(export.password != null)
            } catch (_: IOException) {
                // Best effort: not every place that can create a file can delete it.
                withContext(Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(files, target) } }
                BackupState.Failed(null)
            }
        }
    }

    fun inspect(app: AppContainer, files: ContentResolver, file: Uri) = read { BackupState.Found(file, files.open(file) { app.backup.inspect(it) }) }

    fun restore(app: AppContainer, files: ContentResolver, found: BackupState.Found, password: String?) = read {
        try {
            val summary = files.open(found.file) { app.backup.restore(it, password) }
            app.sync.reschedule()
            BackupState.Restored(summary, password != null)
        } catch (e: BackupException) {
            if (e.problem == BackupProblem.WRONG_PASSWORD) found.copy(wrongPassword = true) else throw e
        }
    }

    fun reset() {
        _state.value = BackupState.Idle
    }

    private fun read(block: suspend () -> BackupState) {
        _state.value = BackupState.Working
        appScope.launch {
            _state.value = try {
                block()
            } catch (e: BackupException) {
                BackupState.Failed(e.problem)
            } catch (_: IOException) {
                BackupState.Failed(null)
            } catch (_: SecurityException) {
                BackupState.Failed(null)
            }
        }
    }

    private suspend fun <T> ContentResolver.open(uri: Uri, block: suspend (java.io.InputStream) -> T): T = withContext(Dispatchers.IO) {
        (openInputStream(uri) ?: throw IOException("Cannot open")).use { block(it) }
    }
}

@Composable
fun BackupScreen(nav: Navigator) {
    val app = LocalApp.current
    val files = LocalContext.current.contentResolver
    val model = viewModel { BackupModel() }
    val state by model.state.collectAsStateWithLifecycle()
    var exporting by rememberSaveable { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(CreateDocument("application/json")) { target -> if (target != null) model.save(app, files, target) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { file -> if (file != null) model.inspect(app, files, file) }
    val idle = state != BackupState.Working

    SettingsScreen(stringResource(R.string.backup_title), nav::back) {
        item {
            Section(null, Modifier.pipitItem()) {
                PipitRow(
                    stringResource(R.string.backup_create), summary = stringResource(R.string.backup_create_summary),
                    icon = painterResource(R.drawable.ic_upload), enabled = idle, onClick = { exporting = true },
                )
                PipitRow(
                    stringResource(R.string.backup_restore), summary = stringResource(R.string.backup_restore_summary),
                    icon = painterResource(R.drawable.ic_restore), enabled = idle, onClick = { open.launch(arrayOf("*/*")) },
                )
            }
        }
        item { Outcome(state, nav, Modifier.pipitItem()) }
        item {
            Section(stringResource(R.string.backup_contents), Modifier.pipitItem()) {
                PipitRow(stringResource(R.string.backup_in_always), summary = stringResource(R.string.backup_in_always_summary), icon = painterResource(R.drawable.ic_check))
                PipitRow(stringResource(R.string.backup_in_password), summary = stringResource(R.string.backup_in_password_summary), icon = painterResource(R.drawable.ic_key))
                PipitRow(stringResource(R.string.backup_in_never), summary = stringResource(R.string.backup_in_never_summary), icon = painterResource(R.drawable.ic_close))
            }
        }
    }

    if (exporting) {
        ExportDialog({ exporting = false }) { password ->
            exporting = false
            model.prepare(password)
            create.launch("SyncPipit ${LocalDate.now()}.json")
        }
    }
    (state as? BackupState.Found)?.let { found ->
        RestoreDialog(found, model::reset) { password -> model.restore(app, files, found, password) }
    }
}

@Composable
private fun Outcome(state: BackupState, nav: Navigator, modifier: Modifier) {
    when (state) {
        BackupState.Idle, is BackupState.Found -> Unit
        BackupState.Working -> Row(modifier.padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            Text(stringResource(R.string.backup_working))
        }
        is BackupState.Saved -> Notice(
            stringResource(if (state.withSignIns) R.string.backup_saved_with else R.string.backup_saved_without), Tone.SUCCESS, modifier,
            stringResource(R.string.backup_saved), painterResource(R.drawable.ic_check_circle),
        )
        is BackupState.Restored -> Notice(
            stringResource(if (state.withSignIns) R.string.backup_restored_with else R.string.backup_restored_without), Tone.SUCCESS, modifier,
            stringResource(R.string.backup_restored), painterResource(R.drawable.ic_check_circle),
        ) {
            if (!state.withSignIns && state.summary.accounts > 0) TextButton({ nav.open(Route.Accounts) }) { Text(stringResource(R.string.backup_open_accounts)) }
            TextButton({ nav.reset(Route.Folders) }) { Text(stringResource(R.string.backup_open_pairs)) }
        }
        is BackupState.Failed -> Notice(
            stringResource(
                when (state.reason) {
                    BackupProblem.NOT_A_BACKUP -> R.string.backup_error_other
                    BackupProblem.DAMAGED -> R.string.backup_error_damaged
                    BackupProblem.NEWER_VERSION -> R.string.backup_error_newer
                    BackupProblem.WRONG_PASSWORD -> R.string.backup_error_password
                    null -> R.string.backup_error_file
                },
            ),
            Tone.ERROR, modifier, icon = painterResource(R.drawable.ic_error),
        )
    }
}

@Composable
private fun ExportDialog(onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    var withSignIns by rememberSaveable { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val valid = !withSignIns || password.length >= MIN_PASSWORD && password == repeat
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_create)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.selectableGroup()) {
                    RadioLine(stringResource(R.string.backup_with), withSignIns, summary = stringResource(R.string.backup_with_summary)) { withSignIns = true }
                    RadioLine(stringResource(R.string.backup_without), !withSignIns, summary = stringResource(R.string.backup_without_summary)) { withSignIns = false }
                }
                if (withSignIns) {
                    PasswordField(password, { password = it }, stringResource(R.string.backup_password), help = pluralStringResource(R.plurals.password_min, MIN_PASSWORD, MIN_PASSWORD))
                    PasswordField(
                        repeat, { repeat = it }, stringResource(R.string.backup_password_repeat),
                        error = stringResource(R.string.password_mismatch).takeIf { repeat.isNotEmpty() && !password.startsWith(repeat) },
                    )
                }
            }
        },
        confirmButton = { TextButton({ onConfirm(password.takeIf { withSignIns }) }, enabled = valid) { Text(stringResource(R.string.backup_choose_place)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun RestoreDialog(found: BackupState.Found, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    val summary = found.summary
    var password by remember { mutableStateOf("") }
    var skip by rememberSaveable { mutableStateOf(false) }
    val needsPassword = summary.includesSecrets && !skip
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_restore_question)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val contents = stringResource(
                    R.string.backup_found, dayAndTime(summary.createdAt),
                    pluralStringResource(R.plurals.accounts, summary.accounts, summary.accounts), pluralStringResource(R.plurals.pairs, summary.pairs, summary.pairs),
                )
                Text(contents)
                Text(stringResource(R.string.backup_restore_effect))
                if (needsPassword) {
                    PasswordField(
                        password, { password = it }, stringResource(R.string.backup_password),
                        error = stringResource(R.string.backup_error_password).takeIf { found.wrongPassword && password.isEmpty() },
                    )
                }
                if (summary.includesSecrets) TextButton({ skip = !skip }) { Text(stringResource(if (skip) R.string.backup_use_password else R.string.backup_skip_password)) }
            }
        },
        confirmButton = { TextButton({ onConfirm(password.takeIf { needsPassword }) }, enabled = !needsPassword || password.isNotEmpty()) { Text(stringResource(R.string.backup_restore_action)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** The text lives in plain memory only: Compose would write its usual text state to the saved screen state. */
@Composable
fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    help: String? = null,
    error: String? = null,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val state = remember { TextFieldState(value) }
    val change by rememberUpdatedState(onChange)
    val current by rememberUpdatedState(value)
    // From the first key on the field is ahead of [value]; writing that back would swallow what was typed meanwhile.
    var typed by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!typed && state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value) }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.drop(1).collect {
            if (it != current) typed = true
            change(it)
        }
    }
    OutlinedSecureTextField(
        state,
        modifier.fillMaxWidth(),
        label = { Text(label) },
        isError = error != null,
        supportingText = (error ?: help)?.let { { Text(it) } },
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        trailingIcon = {
            IconButton({ visible = !visible }) {
                Icon(painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility), stringResource(if (visible) R.string.password_hide else R.string.password_show))
            }
        },
    )
}
