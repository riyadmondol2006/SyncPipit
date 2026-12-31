package com.riyadm.syncpipit.ui.accounts

import android.content.ActivityNotFoundException
import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.contract.ConnectStep
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AuthKind
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FieldKind
import com.riyadm.syncpipit.core.model.ProviderField
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.settings.CodeBox
import com.riyadm.syncpipit.ui.settings.Expandable
import com.riyadm.syncpipit.ui.settings.PasswordField
import com.riyadm.syncpipit.ui.settings.RadioLine
import com.riyadm.syncpipit.ui.settings.Steps
import com.riyadm.syncpipit.ui.settings.openUrl
import com.riyadm.syncpipit.ui.theme.status

/** The form of a service, then the steps of the sign-in, all on one screen. */
@Composable
fun ConnectScreen(nav: Navigator, providerId: String, accountId: String?) {
    val app = LocalApp.current
    val context = LocalContext.current
    val activity = LocalActivity.current
    val spec = app.connector.provider(providerId)
    val model = viewModel(key = "connect $providerId $accountId") { ConnectModel(context.applicationContext, app, spec, accountId) }
    val step = model.step
    val connect = rememberConnect(model)

    LifecycleResumeEffect(Unit) {
        ConnectService.clearFinished(context)
        onPauseOrDispose {}
    }
    if (step is ConnectStep.OpenBrowser) LaunchedEffect(step) { openTab(activity ?: context, step.url) }
    // Back returns to the filled-in form first; only from there it leaves.
    BackHandler(enabled = step != null && step !is ConnectStep.Done, onBack = model::cancel)
    val leave = {
        nav.back()
        if (nav.current == Route.ChooseProvider) nav.back()
    }
    BackHandler(enabled = step is ConnectStep.Done, onBack = leave)

    val title = stringResource(if (accountId == null) R.string.connect_title else R.string.reconnect_title)
    PipitScreen(title, onBack = { if (step == null) nav.back() else if (step is ConnectStep.Done) leave() else model.cancel() }) {
        when (step) {
            null -> form(model, connect)
            ConnectStep.Working -> item { Working(Modifier.pipitItem()) }
            is ConnectStep.OpenBrowser -> item { InBrowser(step, spec, model::cancel, Modifier.pipitItem()) }
            is ConnectStep.ConfirmIdentity -> item { Identity(step, model::answer, Modifier.pipitItem()) }
            is ConnectStep.NeedsCode -> item { Code(step, model::answer, Modifier.pipitItem()) }
            is ConnectStep.Choose -> item { Choose(step, model::answer, Modifier.pipitItem()) }
            is ConnectStep.Done -> item { Done(step.account, accountId != null, model.moved, nav, leave, Modifier.pipitItem()) }
            is ConnectStep.Failed -> item { Failed(step.error, spec, connect, model::cancel, Modifier.pipitItem()) }
        }
    }
}

/** Checks the form and, for a server at home, asks for the permission that Android 17 requires. */
@Composable
private fun rememberConnect(model: ConnectModel): () -> Unit {
    val context = LocalContext.current
    // Refused or not: without it the connection fails with an error that explains what to do.
    val ask = rememberLauncherForActivityResult(RequestPermission()) { model.connect() }
    return {
        if (model.checkForm()) {
            val permission = localNetworkPermission
            if (permission != null && !context.isGranted(permission) && ProviderForm.isLocal(model.spec, model.values)) ask.launch(permission) else model.connect()
        }
    }
}

private fun openTab(context: Context, url: String) {
    try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, url.toUri())
    } catch (_: ActivityNotFoundException) {
        context.openUrl(url)
    }
}

// ---- Form ----

private fun LazyListScope.form(model: ConnectModel, onConnect: () -> Unit) {
    val spec = model.spec
    val browser = spec.auth == AuthKind.OAUTH || spec.auth == AuthKind.NEXTCLOUD_LOGIN && model.values["ui.login"] != "password"
    val visible = ProviderForm.visible(spec, model.values)
    val problems = if (model.showProblems) model.problems else emptyMap()
    val basic = visible.filter { !it.advanced }
    val advanced = visible.filter { it.advanced }

    if (spec.beta) item { Notice(stringResource(R.string.connect_beta, spec.displayName), Tone.NEUTRAL, Modifier.pipitItem(), icon = painterResource(R.drawable.ic_info)) }
    item {
        Column(Modifier.pipitItem().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ProviderMark(spec, size = 56.dp)
                Text(spec.displayName, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            }
            if (spec.auth == AuthKind.OAUTH) Text(stringResource(R.string.connect_oauth_text), style = MaterialTheme.typography.bodyLarge)
            basic.forEach { Field(it, model, problems[it.key]) }
        }
    }
    if (advanced.isNotEmpty()) {
        item {
            Section(null, Modifier.pipitItem()) {
                // Unfolds for a mistake in one of its fields, and for the switch that allows plain http.
                val needed = advanced.any { it.key in problems } || FieldProblem.UNENCRYPTED in problems.values
                Expandable(stringResource(R.string.connect_advanced), reveal = needed) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { advanced.forEach { Field(it, model, problems[it.key]) } }
                }
            }
        }
    }
    if (spec.supportsCustomClientId) item { OwnClient(model, Modifier.pipitItem()) }
    item {
        Column(Modifier.pipitItem()) {
            if (problems.isNotEmpty()) {
                Text(
                    stringResource(R.string.connect_check_fields), Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(onConnect, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(if (browser) R.string.connect_continue_browser else R.string.connect_action)) }
        }
    }
}

@Composable
private fun Field(field: ProviderField, model: ConnectModel, problem: FieldProblem?) {
    val value = model.values[field.key].orEmpty()
    val set = { new: String -> model.values[field.key] = new }
    val label = engineText(field.labelRes, field.key)
    val stored = model.existing != null && field.kind.isSecret && value.isEmpty()
    val help = if (stored) stringResource(R.string.connect_keep_secret) else field.helpRes?.let { engineText(it, "") }?.takeIf(String::isNotEmpty)
    val error = problem?.let { problemText(it) }
    when (field.kind) {
        FieldKind.PASSWORD -> PasswordField(value, set, label, help = help, error = error)
        FieldKind.TOGGLE -> SwitchRow(label, value == "true", { set(it.toString()) }, summary = help)
        FieldKind.CHOICE -> Choice(field, label, value, help, set)
        FieldKind.FILE -> KeyFile(label, value, help, error, set)
        FieldKind.TEXT, FieldKind.URL, FieldKind.HOST, FieldKind.PORT, FieldKind.MULTILINE_SECRET -> OutlinedTextField(
            value,
            // A pasted port may bring spaces along.
            { set(if (field.kind == FieldKind.PORT) it.filter(Char::isDigit).take(5) else it) },
            Modifier.fillMaxWidth(),
            label = { Text(label) },
            supportingText = (error ?: help)?.let { { Text(it) } },
            isError = error != null,
            singleLine = field.kind != FieldKind.MULTILINE_SECRET,
            minLines = if (field.kind == FieldKind.MULTILINE_SECRET) 4 else 1,
            maxLines = if (field.kind == FieldKind.MULTILINE_SECRET) 8 else 1,
            textStyle = MaterialTheme.typography.bodyLarge.let { if (field.kind == FieldKind.MULTILINE_SECRET) it.copy(fontFamily = FontFamily.Monospace) else it },
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                imeAction = if (field.kind == FieldKind.MULTILINE_SECRET) ImeAction.Default else ImeAction.Next,
                keyboardType = when (field.kind) {
                    FieldKind.PORT -> KeyboardType.Number
                    FieldKind.URL, FieldKind.HOST -> KeyboardType.Uri
                    // Stops keyboards from learning the key.
                    FieldKind.MULTILINE_SECRET -> KeyboardType.Password
                    else -> KeyboardType.Text
                },
            ),
        )
    }
}

@Composable
private fun problemText(problem: FieldProblem) = stringResource(
    when (problem) {
        FieldProblem.REQUIRED -> R.string.problem_required
        FieldProblem.BAD_PORT -> R.string.problem_port
        FieldProblem.BAD_HOST -> R.string.problem_host
        FieldProblem.BAD_URL -> R.string.problem_url
        FieldProblem.UNENCRYPTED -> R.string.problem_unencrypted
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Choice(field: ProviderField, label: String, value: String, help: String?, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = field.choices.find { it.first == value } ?: field.choices.first()
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            engineText(current.second, current.first), {}, Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            readOnly = true, singleLine = true, label = { Text(label) }, supportingText = help?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            field.choices.forEach { (id, text) -> DropdownMenuItem({ Text(engineText(text, id)) }, { onChange(id); open = false }) }
        }
    }
}

@Composable
private fun KeyFile(label: String, value: String, help: String?, error: String?, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) onChange(uri.toString()) }
    val name = remember(value) { if (value.isEmpty()) null else fileName(context, value) }
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ pick.launch(arrayOf("*/*")) }) { Text(stringResource(if (value.isEmpty()) R.string.key_file_choose else R.string.key_file_change)) }
            if (name != null) Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        }
        val note = error ?: help
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun fileName(context: Context, address: String): String =
    context.contentResolver.query(address.toUri(), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: address.substringAfterLast('/')

/** Optional everywhere; for Google Drive it is worth the ten minutes, so the reason and every step are spelled out. */
@Composable
private fun OwnClient(model: ConnectModel, modifier: Modifier) {
    val context = LocalContext.current
    val guide = ownClientGuide(model.spec.id)
    Section(null, modifier) {
        Expandable(stringResource(if (model.clientId.isEmpty()) R.string.own_client_title else R.string.own_client_active), initiallyOpen = model.clientId.isNotEmpty(), summary = guide.hint?.let { stringResource(it) }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(guide.reason), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    model.clientId, { model.clientId = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.own_client_id)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                )
                PasswordField(model.clientSecret, { model.clientSecret = it }, stringResource(R.string.own_client_secret))
                Text(stringResource(R.string.own_client_how), style = MaterialTheme.typography.titleSmall)
                Steps(stringResource(guide.steps))
                guide.redirect?.let {
                    Text(stringResource(R.string.own_client_redirect), style = MaterialTheme.typography.labelLarge)
                    CodeBox(it)
                }
                guide.scopes.takeIf { it.isNotEmpty() }?.let { scopes ->
                    Text(stringResource(R.string.own_client_scopes), style = MaterialTheme.typography.labelLarge)
                    CodeBox(scopes.joinToString("\n"))
                }
                guide.console?.let { url ->
                    TextButton({ context.openUrl(url) }) {
                        Text(stringResource(R.string.own_client_open, url.substringAfter("://").substringBefore('/')))
                    }
                }
            }
        }
    }
}

// ---- Steps ----

@Composable
private fun Working(modifier: Modifier) {
    Column(modifier.padding(vertical = 64.dp).semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Text(stringResource(R.string.connect_working), Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Icon, headline and text of one step, with its controls below. */
@Composable
private fun StepPage(icon: Int, title: String, text: String?, modifier: Modifier, tone: Tone = Tone.NEUTRAL, content: @Composable () -> Unit) {
    Column(modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val tint = if (tone == Tone.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        Icon(painterResource(icon), null, Modifier.size(40.dp), tint = tint)
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite })
        if (text != null) Text(text, style = MaterialTheme.typography.bodyLarge)
        content()
    }
}

@Composable
private fun InBrowser(step: ConnectStep.OpenBrowser, spec: ProviderSpec, onCancel: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    StepPage(R.drawable.ic_open_in, stringResource(R.string.browser_title), stringResource(R.string.browser_text, spec.displayName), modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ openTab(context, step.url) }) { Text(stringResource(R.string.browser_again)) }
            TextButton(onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
        Text(stringResource(R.string.browser_other), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CodeBox(step.url, copyLabel = stringResource(R.string.browser_copy), secret = true)
    }
}

@Composable
private fun Identity(step: ConnectStep.ConfirmIdentity, onAnswer: (String) -> Unit, modifier: Modifier) {
    var understood by rememberSaveable { mutableStateOf(false) }
    val title = if (step.changed) R.string.identity_changed_title else if (step.isSsh) R.string.identity_ssh_title else R.string.identity_cert_title
    val text = if (step.changed) stringResource(R.string.identity_changed_text, step.server) else stringResource(if (step.isSsh) R.string.identity_ssh_text else R.string.identity_cert_text, step.server)
    StepPage(if (step.changed) R.drawable.ic_warning else R.drawable.ic_shield, stringResource(title), text, modifier, if (step.changed) Tone.ERROR else Tone.NEUTRAL) {
        Column {
            Text(stringResource(R.string.identity_fingerprint), style = MaterialTheme.typography.labelLarge)
            SelectionContainer {
                Text(step.fingerprint, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace))
            }
        }
        if (step.changed) {
            Notice(stringResource(R.string.identity_changed_warning), Tone.ERROR, icon = painterResource(R.drawable.ic_error))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(understood, role = Role.Checkbox) { understood = it },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(understood, null)
                Text(stringResource(R.string.identity_changed_confirm))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (step.changed) {
                Button({ onAnswer("no") }) { Text(stringResource(R.string.identity_reject)) }
                TextButton({ onAnswer("yes") }, enabled = understood, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.identity_trust_new)) }
            } else {
                Button({ onAnswer("yes") }) { Text(stringResource(R.string.identity_trust)) }
                TextButton({ onAnswer("no") }) { Text(stringResource(R.string.action_cancel)) }
            }
        }
    }
}

@Composable
private fun Code(step: ConnectStep.NeedsCode, onAnswer: (String) -> Unit, modifier: Modifier) {
    var code by remember(step) { mutableStateOf("") }
    val send = { if (code.isNotBlank()) onAnswer(code.trim()) }
    StepPage(R.drawable.ic_key, stringResource(R.string.code_title), step.message.ifEmpty { stringResource(R.string.code_text) }, modifier) {
        OutlinedTextField(
            code, { code = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.code_field)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { send() }),
        )
        Button(send, enabled = code.isNotBlank()) { Text(stringResource(R.string.action_continue)) }
    }
}

@Composable
private fun Choose(step: ConnectStep.Choose, onAnswer: (String) -> Unit, modifier: Modifier) {
    var choice by rememberSaveable(step.title) { mutableStateOf(step.choices.firstOrNull()?.first) }
    StepPage(R.drawable.ic_folder_open, step.title.ifEmpty { stringResource(R.string.choose_drive) }, null, modifier) {
        Section(null) {
            Column(Modifier.selectableGroup().padding(horizontal = 16.dp)) { step.choices.forEach { (id, name) -> RadioLine(name, id == choice) { choice = id } } }
        }
        Button({ choice?.let(onAnswer) }, enabled = choice != null) { Text(stringResource(R.string.action_continue)) }
    }
}

@Composable
private fun Done(account: Account, reconnected: Boolean, moved: Boolean, nav: Navigator, onDone: () -> Unit, modifier: Modifier) {
    val spec = LocalApp.current.connector.provider(account.providerId)
    val setup = nav.isInOnboarding
    Column(modifier.padding(vertical = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            ProviderMark(spec, size = 72.dp)
            Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.align(Alignment.BottomEnd).size(28.dp), tint = MaterialTheme.status.success)
        }
        Text(
            stringResource(if (reconnected) R.string.done_reconnected else R.string.done_title, account.name),
            style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
        )
        if (account.subtitle.isNotEmpty()) Text(account.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (moved) Notice(stringResource(R.string.done_moved), Tone.WARNING, icon = painterResource(R.drawable.ic_folder))
        when {
            setup -> Button(onDone) { Text(stringResource(R.string.done_continue_setup)) }
            reconnected -> Button(onDone) { Text(stringResource(R.string.action_done)) }
            else -> {
                Text(stringResource(R.string.done_text), textAlign = TextAlign.Center)
                Button({ onDone(); nav.open(Route.PairEditor(accountId = account.id)) }) { Text(stringResource(R.string.done_create_pair)) }
                TextButton(onDone) { Text(stringResource(R.string.action_later)) }
            }
        }
    }
}

@Composable
private fun Failed(error: SyncError, spec: ProviderSpec, onRetry: () -> Unit, onEdit: () -> Unit, modifier: Modifier) {
    val requests = rememberAccessRequests()
    val access = rememberAccessState()
    StepPage(R.drawable.ic_error, stringResource(if (error.kind == ErrorKind.CANCELLED) R.string.failed_cancelled else R.string.failed_title), failureText(error.kind, spec), modifier, Tone.ERROR) {
        if (access.localNetwork == false) {
            Notice(stringResource(R.string.failed_local_network), Tone.WARNING, icon = painterResource(R.drawable.ic_lan)) {
                TextButton(requests.localNetwork) { Text(stringResource(R.string.action_allow)) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onRetry) { Text(stringResource(R.string.action_try_again)) }
            TextButton(onEdit) { Text(stringResource(R.string.failed_edit)) }
        }
        if (error.detail.isNotEmpty()) {
            Section(null) { Expandable(stringResource(R.string.failed_details)) { SelectionContainer { Text(error.detail, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)) } } }
        }
    }
}

/** Errors while connecting mean something else than during a sync: here the user has just typed the details. */
@Composable
private fun failureText(kind: ErrorKind, spec: ProviderSpec): String = when (kind) {
    ErrorKind.NO_NETWORK -> stringResource(R.string.failed_offline)
    ErrorKind.HOST_NOT_FOUND -> stringResource(if (spec.isLan) R.string.failed_host_lan else R.string.failed_host)
    ErrorKind.TIMEOUT -> stringResource(if (spec.isLan) R.string.failed_timeout_lan else R.string.failed_timeout)
    ErrorKind.SIGN_IN_EXPIRED, ErrorKind.ACCESS_DENIED -> stringResource(if (spec.auth == AuthKind.OAUTH) R.string.failed_denied_oauth else R.string.failed_denied)
    ErrorKind.CERTIFICATE -> stringResource(R.string.failed_certificate)
    ErrorKind.HOST_KEY -> stringResource(R.string.failed_host_key)
    ErrorKind.NOT_ENCRYPTED -> stringResource(R.string.failed_not_encrypted)
    ErrorKind.RATE_LIMITED -> stringResource(R.string.failed_rate_limited, spec.displayName)
    ErrorKind.REMOTE_FOLDER_MISSING -> stringResource(R.string.failed_folder)
    ErrorKind.SERVER_ERROR -> stringResource(R.string.failed_server, spec.displayName)
    ErrorKind.CANCELLED -> stringResource(R.string.failed_cancelled_text)
    else -> stringResource(R.string.failed_unknown)
}
