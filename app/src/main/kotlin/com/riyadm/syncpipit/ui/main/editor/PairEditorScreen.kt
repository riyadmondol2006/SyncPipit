package com.riyadm.syncpipit.ui.main.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.ConflictPolicy
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncMethod
import com.riyadm.syncpipit.core.model.SyncOptions
import com.riyadm.syncpipit.core.plan.SyncPlanner
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.ChoiceDialog
import com.riyadm.syncpipit.ui.components.ChoiceRow
import com.riyadm.syncpipit.ui.components.ConfirmDialog
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.NetworkOptions
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.PowerOptions
import com.riyadm.syncpipit.ui.components.ScheduleEditor
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SizeOptions
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.TextDialog
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.fileText
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.rememberFormats
import com.riyadm.syncpipit.ui.components.scheduleText
import com.riyadm.syncpipit.ui.main.common.DevicePlace
import com.riyadm.syncpipit.ui.main.common.deletesRemote
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.icon
import com.riyadm.syncpipit.ui.main.common.text
import kotlinx.coroutines.launch

private enum class Page { FORM, DEVICE_FOLDER, REMOTE_FOLDER, METHOD }

/** Creates a pair ([pairId] null) or changes one. */
@Composable
fun PairEditorScreen(pairId: String?, accountId: String?, nav: Navigator) {
    val app = LocalApp.current
    val context = LocalContext.current.applicationContext
    val model = viewModel { PairEditorModel(app, context, createSavedStateHandle(), pairId, accountId) }
    val loaded by model.state.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(Page.FORM) }
    val list = rememberLazyListState()
    val state = loaded
    if (state == null) {
        PipitScreen(stringResource(if (pairId == null) R.string.pair_new else R.string.pair_edit), onBack = nav::back) {
            item { Box(Modifier.fillMaxWidth().heightIn(min = 240.dp), Alignment.Center) { CircularProgressIndicator() } }
        }
        return
    }
    val toForm = { page = Page.FORM }
    val account = state.account
    when (if (account == null && page == Page.REMOTE_FOLDER) Page.FORM else page) {
        Page.DEVICE_FOLDER -> DeviceFolderPicker(
            model.folders, state.pair.localRoot, { nav.open(Route.Permissions) }, { path -> model.edit { it.copy(localRoot = path) }; toForm() }, toForm,
        )
        Page.REMOTE_FOLDER -> RemoteFolderPicker(account!!, state.pair.remoteRoot, { model.setRemote(it); toForm() }, toForm)
        Page.METHOD -> MethodPicker(state.pair.method, state.deviceWritable != false, { model.setMethod(it); toForm() }, toForm)
        Page.FORM -> Form(model, state, list, nav) { page = it }
    }
}

@Composable
private fun Form(model: PairEditorModel, state: EditorState, list: LazyListState, nav: Navigator, open: (Page) -> Unit) {
    val messages = LocalMessages.current
    val scope = rememberCoroutineScope()
    val formats = rememberFormats()
    var leaving by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val savedText = stringResource(R.string.editor_saved)

    val store = {
        if (!saving) {
            saving = true
            messages?.launch {
                try {
                    val pair = model.save()
                    when {
                        // Methods that can remove files start with a look at what they would do.
                        pair.method.needsReview && !pair.reviewed && pair.enabled -> nav.replaceTop(Route.Preview(pair.id))
                        state.original == null -> nav.replaceTop(Route.PairDetail(pair.id))
                        else -> nav.back()
                    }
                    messages.show(savedText)
                } finally {
                    saving = false
                }
            }
        }
    }
    val save = {
        model.markAttempted()
        when {
            state.findings.any { it.kind.blocking } -> scope.launch { list.animateScrollToItem(0) }
            state.findings.isNotEmpty() -> confirming = true
            else -> store()
        }
    }
    val leave = { if (state.changed) leaving = true else nav.back() }
    BackHandler(enabled = state.changed) { leaving = true }

    PipitScreen(
        title = stringResource(if (state.original == null) R.string.pair_new else R.string.pair_edit),
        onBack = leave,
        listState = list,
        spacing = 8.dp,
        bottomBar = { SaveBar(enabled = !saving && (state.changed || state.original == null), { save() }) },
    ) {
        val pair = state.pair
        val problems = state.findings.filter { state.draft.attempted || it.kind in shownAtOnce }
        if (problems.isNotEmpty()) item(key = "problems") { Problems(problems, Modifier.pipitItem()) }
        item(key = "name") { NameField(pair, model::edit, Modifier.pipitItem()) }
        item(key = "where") { Where(state, model, nav, open, Modifier.pipitItem()) }
        item(key = "how") { How(state, model::edit, formats, { open(Page.METHOD) }, Modifier.pipitItem()) }
        item(key = "when") { When(state, model::edit, formats, Modifier.pipitItem()) }
        more(model, state, formats)
    }

    if (leaving) {
        ConfirmDialog(
            title = stringResource(R.string.editor_discard_title),
            text = stringResource(R.string.editor_discard_text),
            confirm = stringResource(R.string.editor_discard),
            onConfirm = nav::back,
            onDismiss = { leaving = false },
            destructive = true,
            dismiss = stringResource(R.string.editor_keep),
        )
    }
    if (confirming) {
        ConfirmDialog(
            title = stringResource(R.string.editor_overlap_title),
            text = state.findings.map { it.text() }.joinToString("\n\n"),
            confirm = stringResource(R.string.editor_save_anyway),
            onConfirm = { store() },
            onDismiss = { confirming = false },
        )
    }
}

@Composable
private fun SaveBar(enabled: Boolean, onSave: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(
            // The button stays above the keyboard, so a name can be typed and saved in one go.
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(vertical = 12.dp),
            Alignment.Center,
        ) { Button(onSave, Modifier.pipitItem().heightIn(min = 52.dp), enabled) { Text(stringResource(R.string.main_save)) } }
    }
}

/** Not a missing field but a wrong combination; worth saying before the user presses Save. */
private val shownAtOnce = setOf(
    Finding.Kind.SAME_PAIR, Finding.Kind.DEVICE_READ_ONLY, Finding.Kind.MIRROR_DELETES_DEVICE, Finding.Kind.MIRROR_DELETES_REMOTE,
    Finding.Kind.SHARED_DEVICE, Finding.Kind.SHARED_REMOTE,
)

@Composable
private fun Finding.text(): String {
    val name = other?.displayName().orEmpty()
    return when (kind) {
        Finding.Kind.NO_DEVICE_FOLDER -> stringResource(R.string.find_no_device_folder)
        Finding.Kind.NO_ACCOUNT -> stringResource(R.string.find_no_account)
        Finding.Kind.NO_REMOTE_FOLDER -> stringResource(R.string.find_no_remote_folder)
        Finding.Kind.SAME_PAIR -> stringResource(R.string.find_same_pair, name)
        Finding.Kind.DEVICE_READ_ONLY -> stringResource(R.string.find_read_only)
        Finding.Kind.MIRROR_DELETES_DEVICE -> stringResource(R.string.find_mirror_device, name)
        Finding.Kind.MIRROR_DELETES_REMOTE -> stringResource(R.string.find_mirror_remote, name)
        Finding.Kind.PASSWORD_SHORT -> pluralStringResource(R.plurals.find_password_short, MIN_PASSWORD, MIN_PASSWORD)
        Finding.Kind.PASSWORD_DIFFERENT -> stringResource(R.string.find_password_different)
        Finding.Kind.BAD_DATE_FOLDER -> stringResource(R.string.find_date_folder)
        Finding.Kind.SHARED_DEVICE -> stringResource(R.string.find_shared_device, name)
        Finding.Kind.SHARED_REMOTE -> stringResource(R.string.find_shared_remote, name)
    }
}

@Composable
private fun Problems(findings: List<Finding>, modifier: Modifier) {
    val blocking = findings.any { it.kind.blocking }
    Notice(
        findings.map { it.text() }.joinToString("\n"),
        if (blocking) Tone.ERROR else Tone.WARNING,
        modifier,
        title = stringResource(if (blocking) R.string.editor_fix_first else R.string.editor_overlap_title),
        icon = painterResource(if (blocking) R.drawable.ic_error else R.drawable.ic_warning),
    )
}

@Composable
private fun NameField(pair: FolderPair, edit: ((FolderPair) -> FolderPair) -> Unit, modifier: Modifier) {
    // The field keeps its own text: writing through the model would make the cursor lag behind fast typing.
    var name by rememberSaveable { mutableStateOf(pair.name) }
    val suggestion = pair.copy(name = "").displayName()
    OutlinedTextField(
        value = name,
        onValueChange = { text -> name = text; edit { it.copy(name = text) } },
        modifier = modifier,
        label = { Text(stringResource(R.string.editor_name)) },
        supportingText = if (name.isBlank() && suggestion.isNotEmpty()) { { Text(stringResource(R.string.editor_name_empty, suggestion)) } } else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
    )
}

@Composable
private fun Where(state: EditorState, model: PairEditorModel, nav: Navigator, open: (Page) -> Unit, modifier: Modifier) {
    val app = LocalApp.current
    val pair = state.pair
    var choosingAccount by rememberSaveable { mutableStateOf(false) }
    val chevron: @Composable () -> Unit = { Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    Section(stringResource(R.string.editor_where), modifier) {
        PipitRow(
            stringResource(R.string.editor_device_folder),
            summary = if (pair.localRoot.isEmpty()) stringResource(R.string.editor_choose_folder) else DevicePlace.of(pair.localRoot).text(),
            icon = painterResource(R.drawable.ic_smartphone),
            onClick = { open(Page.DEVICE_FOLDER) },
            trailing = chevron,
        )
        val account = state.account
        PipitRow(
            stringResource(R.string.editor_account),
            summary = account?.name ?: stringResource(if (state.accounts.isEmpty()) R.string.editor_add_account else R.string.editor_choose_account),
            icon = painterResource(account?.let { app.connector.provider(it.providerId).group.icon } ?: R.drawable.ic_account),
            onClick = { if (state.accounts.isEmpty()) nav.open(Route.ChooseProvider) else choosingAccount = true },
            trailing = chevron,
        )
        PipitRow(
            stringResource(R.string.editor_remote_folder),
            summary = when {
                account == null -> stringResource(R.string.editor_account_first)
                !state.draft.remoteChosen -> stringResource(R.string.editor_choose_folder)
                pair.remoteRoot.isEmpty() -> stringResource(R.string.place_whole_account)
                else -> fileText(pair.remoteRoot)
            },
            icon = painterResource(R.drawable.ic_folder),
            enabled = account != null,
            onClick = { open(Page.REMOTE_FOLDER) },
            trailing = chevron,
        )
    }
    if (choosingAccount) {
        val add = ""
        ChoiceDialog(
            stringResource(R.string.editor_account),
            state.accounts.map { it.id to it.name } + (add to stringResource(R.string.editor_add_account)),
            pair.accountId.ifEmpty { null },
            { if (it == add) nav.open(Route.ChooseProvider) else model.setAccount(it) },
            { choosingAccount = false },
        )
    }
}

@Composable
private fun How(state: EditorState, edit: ((FolderPair) -> FolderPair) -> Unit, formats: Formats, onMethod: () -> Unit, modifier: Modifier) {
    val app = LocalApp.current
    val pair = state.pair
    val provider = state.account?.let { app.connector.provider(it.providerId) }
    Section(stringResource(R.string.editor_how), modifier) {
        Surface(onMethod, color = Color.Transparent) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                MethodSummary(pair.method)
                Text(stringResource(R.string.editor_change_method), Modifier.align(Alignment.End), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
            }
        }
        if (pair.method.movesSource) DeleteDelay(pair, edit, formats)
        if (pair.method == SyncMethod.TWO_WAY) {
            ChoiceRow(
                stringResource(R.string.editor_conflicts),
                listOf(
                    ConflictPolicy.KEEP_BOTH to stringResource(R.string.conflict_keep_both),
                    ConflictPolicy.NEWEST_WINS to stringResource(R.string.conflict_newest),
                    ConflictPolicy.DEVICE_WINS to stringResource(R.string.conflict_device),
                    ConflictPolicy.REMOTE_WINS to stringResource(R.string.conflict_remote),
                    ConflictPolicy.ASK to stringResource(R.string.conflict_ask),
                ),
                pair.conflictPolicy,
                { choice -> edit { it.copy(conflictPolicy = choice) } },
            )
        }
        if (pair.method != SyncMethod.UPLOAD_ONLY && pair.method != SyncMethod.DOWNLOAD_ONLY) {
            SwitchRow(stringResource(R.string.editor_empty_folders), pair.deleteEmptyFolders, { on -> edit { it.copy(deleteEmptyFolders = on) } }, summary = stringResource(R.string.editor_empty_folders_text))
        }
        if (pair.method.deletesRemote && provider?.supportsPermanentDelete == true) {
            SwitchRow(
                stringResource(R.string.editor_permanent),
                pair.permanentRemoteDelete,
                { on -> edit { it.copy(permanentRemoteDelete = on) } },
                summary = stringResource(R.string.editor_permanent_text, provider.displayName),
            )
        }
    }
}

@Composable
private fun DeleteDelay(pair: FolderPair, edit: ((FolderPair) -> FolderPair) -> Unit, formats: Formats) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val custom = -1
    val days = (0..7).toList() + pair.deleteDelayDays
    val choices = days.distinct().sorted().map { it to if (it == 0) stringResource(R.string.editor_delay_none) else formats.plural(R.plurals.editor_delay_days, it) }
    ChoiceRow(
        stringResource(R.string.editor_delay),
        choices + (custom to stringResource(R.string.sched_custom)),
        pair.deleteDelayDays,
        { choice -> if (choice == custom) asking = true else edit { it.copy(deleteDelayDays = choice) } },
    )
    if (asking) {
        val range = stringResource(R.string.editor_delay_range)
        TextDialog(
            stringResource(R.string.editor_delay), stringResource(R.string.editor_delay_label), stringResource(R.string.main_ok),
            { text -> edit { it.copy(deleteDelayDays = text.toInt()) } }, { asking = false },
            help = range, number = true, problem = { text -> range.takeIf { text.toIntOrNull() !in 0..365 } },
        )
    }
}

@Composable
private fun When(state: EditorState, edit: ((FolderPair) -> FolderPair) -> Unit, formats: Formats, modifier: Modifier) {
    val pair = state.pair
    Section(stringResource(R.string.editor_when), modifier) {
        SwitchRow(stringResource(R.string.editor_enabled), pair.enabled, { on -> edit { it.copy(enabled = on) } }, summary = stringResource(R.string.editor_enabled_text))
        if (pair.method.uploads) {
            SwitchRow(stringResource(R.string.editor_instant), pair.instantUpload, { on -> edit { it.copy(instantUpload = on) } }, summary = stringResource(R.string.editor_instant_text))
        }
        SwitchRow(
            stringResource(R.string.editor_global_schedule),
            pair.schedule == null,
            { on -> edit { it.copy(schedule = if (on) null else state.settings.schedule) } },
            summary = scheduleText(state.settings.schedule, formats),
        )
        pair.schedule?.let { own -> ScheduleEditor(own, formats) { new -> edit { it.copy(schedule = new) } } }
    }
}

/** Settings most pairs never need; each says what it is set to while closed. */
private fun LazyListScope.more(model: PairEditorModel, state: EditorState, formats: Formats) {
    val pair = state.pair
    val edit = model::edit
    item(key = "more") {
        Section(stringResource(R.string.editor_more), Modifier.pipitItem()) {
            Fold(stringResource(R.string.editor_files), filesSummary(pair, formats), R.drawable.ic_filter) { FileRules(pair, state.settings, edit) }
            if (SyncPlanner.supportsDateFolders(pair.method)) {
                Fold(stringResource(R.string.dates_title), pair.dateFolderTemplate ?: stringResource(R.string.main_off), R.drawable.ic_calendar) { DateFolderRules(pair, edit) }
            }
            Fold(
                stringResource(R.string.encryption_title),
                stringResource(if (pair.encryption == null) R.string.main_off else R.string.main_on),
                R.drawable.ic_lock,
                // Open while something in it still has to be filled in.
                force = state.draft.attempted && state.findings.any { it.kind == Finding.Kind.PASSWORD_SHORT || it.kind == Finding.Kind.PASSWORD_DIFFERENT },
            ) { EncryptionRules(model, state) }
            Fold(
                stringResource(R.string.editor_limits),
                stringResource(if (pair.options == null) R.string.editor_limits_default else R.string.editor_limits_own),
                R.drawable.ic_tune,
            ) { Limits(state, edit, formats) }
        }
    }
}

@Composable
private fun filesSummary(pair: FolderPair, formats: Formats): String {
    val patterns = pair.includePatterns.size + pair.excludePatterns.size
    return listOfNotNull(
        stringResource(if (pair.excludeHidden) R.string.files_hidden_out else R.string.files_hidden_in),
        if (pair.excludeSubfolders) stringResource(R.string.files_no_subfolders) else null,
        if (patterns > 0) formats.plural(R.plurals.files_patterns, patterns) else null,
    ).joinToString(" · ")
}

@Composable
private fun Limits(state: EditorState, edit: ((FolderPair) -> FolderPair) -> Unit, formats: Formats) {
    val app = LocalApp.current
    val conditions by app.sync.conditions.collectAsStateWithLifecycle()
    val own = state.pair.options
    SwitchRow(
        stringResource(R.string.editor_default_options),
        own == null,
        { on -> edit { it.copy(options = if (on) null else state.settings.syncOptions) } },
        summary = stringResource(R.string.editor_default_options_text),
    )
    if (own != null) {
        val change = { new: SyncOptions -> edit { it.copy(options = new) } }
        SwitchRow(stringResource(R.string.editor_autosync), own.autosync, { change(own.copy(autosync = it)) })
        NetworkOptions(own, conditions.ssid, change)
        PowerOptions(own, formats, change)
        SizeOptions(own, formats, change)
    }
}

/** A row that opens in place. [summary] tells what is inside while it is closed. */
@Composable
private fun Fold(title: String, summary: String, icon: Int, force: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(false) }
    val open = chosen || force
    val state = stringResource(if (open) R.string.main_expanded else R.string.main_collapsed)
    Column {
        PipitRow(
            title,
            Modifier.semantics { stateDescription = state },
            summary = if (open) null else summary,
            icon = painterResource(icon),
            onClick = { chosen = !chosen },
            trailing = { Icon(painterResource(R.drawable.ic_expand), null, Modifier.rotate(if (open) 180f else 0f), tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        )
        AnimatedVisibility(open, enter = fadeIn(tween(180)), exit = ExitTransition.None) { Column(Modifier.padding(bottom = 8.dp), content = content) }
    }
}
