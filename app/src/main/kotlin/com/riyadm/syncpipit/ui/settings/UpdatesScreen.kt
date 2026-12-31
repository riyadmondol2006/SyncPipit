package com.riyadm.syncpipit.ui.settings

import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.BuildConfig
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.theme.status
import com.riyadm.syncpipit.ui.theme.tabular
import com.riyadm.syncpipit.update.CheckResult
import com.riyadm.syncpipit.update.UpdateFailure
import com.riyadm.syncpipit.update.UpdateManager
import com.riyadm.syncpipit.update.UpdateState
import java.time.Instant
import java.time.format.DateTimeParseException

@Composable
fun UpdatesScreen(nav: Navigator) {
    val manager = UpdateManager.get(LocalContext.current)
    val state by manager.state.collectAsStateWithLifecycle()
    val available by manager.available.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (manager.state.value is UpdateState.Idle) manager.check() }

    SettingsScreen(stringResource(R.string.update_title), nav::back) { settings ->
        val updates = settings.value.updates
        val update = available
        item { Status(state, available, updates.lastCheck, manager, Modifier.pipitItem()) }
        if (update != null) {
            item { ReleaseCard(update, state, updates.wifiOnlyDownload, updates.skippedVersion == update.release.version.toString(), manager, Modifier.pipitItem()) }
        }
        item {
            Section(null, Modifier.pipitItem()) {
                SwitchRow(
                    stringResource(R.string.update_auto), updates.autoCheck, { on -> settings.update { it.copy(updates = it.updates.copy(autoCheck = on)) } },
                    summary = stringResource(R.string.update_auto_summary),
                )
                SwitchRow(
                    stringResource(R.string.update_wifi_only), updates.wifiOnlyDownload,
                    { on -> settings.update { it.copy(updates = it.updates.copy(wifiOnlyDownload = on)) } },
                )
            }
            FootNote(stringResource(R.string.update_note), Modifier.pipitItem().padding(top = 8.dp))
        }
    }
}

/** The installed version and the outcome of the last check. */
@Composable
private fun Status(state: UpdateState, available: CheckResult.Available?, lastCheck: Long, manager: UpdateManager, modifier: Modifier) {
    val result = (state as? UpdateState.Checked)?.result
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.update_installed), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.headlineMedium.tabular)
            Row(
                Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    state is UpdateState.Checking -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    result is CheckResult.UpToDate -> Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.size(20.dp), tint = MaterialTheme.status.success)
                }
                Text(
                    when {
                        state is UpdateState.Checking -> stringResource(R.string.update_checking)
                        available != null -> stringResource(R.string.update_newer, available.release.version.toString())
                        result is CheckResult.UpToDate -> stringResource(R.string.update_current)
                        result is CheckResult.NoRelease -> stringResource(R.string.update_no_release)
                        result is CheckResult.RateLimited -> stringResource(R.string.update_rate_limited, DateUtils.formatDateTime(LocalContext.current, result.until, DateUtils.FORMAT_SHOW_TIME))
                        result is CheckResult.Offline -> stringResource(R.string.update_offline)
                        result is CheckResult.Unusable -> stringResource(R.string.update_unusable)
                        lastCheck > 0 -> stringResource(R.string.update_checked, dayAndTime(lastCheck))
                        else -> stringResource(R.string.update_never_checked)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val busy = state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Verifying || state is UpdateState.Installing
            OutlinedButton(manager::check, Modifier.padding(top = 12.dp), enabled = !busy) { Text(stringResource(R.string.update_check)) }
        }
    }
}

@Composable
private fun ReleaseCard(update: CheckResult.Available, state: UpdateState, wifiOnly: Boolean, skipped: Boolean, manager: UpdateManager, modifier: Modifier) {
    val context = LocalContext.current
    var confirmMobile by rememberSaveable { mutableStateOf(false) }
    val start = { if (wifiOnly && manager.onMeteredNetwork()) confirmMobile = true else manager.downloadAndInstall() }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.version_number, update.release.version.toString()), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                val facts = listOfNotNull(releaseDate(update.release.publishedAt), sizeText(update.apk.size).takeIf { update.apk.size > 0 })
                Text(facts.joinToString(stringResource(R.string.list_separator)), style = MaterialTheme.typography.bodyMedium)
                when (state) {
                    is UpdateState.Downloading -> Progress(state, manager)
                    is UpdateState.Verifying -> Text(stringResource(R.string.update_verifying))
                    is UpdateState.Installing -> Text(stringResource(R.string.update_installing))
                    else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val label = when (state) {
                            is UpdateState.Failed -> R.string.update_retry
                            is UpdateState.NeedsPermission -> R.string.update_install_ready
                            else -> R.string.update_install
                        }
                        // What is downloaded already costs no mobile data.
                        Button(if (state is UpdateState.NeedsPermission) manager::downloadAndInstall else start) { Text(stringResource(label)) }
                        if (!skipped) TextButton({ manager.skip(update.release.version) }) { Text(stringResource(R.string.update_skip), color = MaterialTheme.colorScheme.onTertiaryContainer) }
                    }
                }
                if (skipped) Text(stringResource(R.string.update_skipped), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (state is UpdateState.NeedsPermission) PermissionNotice(manager)
        if (state is UpdateState.Failed) Notice(failureText(state.failure), Tone.ERROR, icon = painterResource(R.drawable.ic_error))
        if (update.release.notes.isNotEmpty()) {
            Section(stringResource(R.string.update_notes)) {
                ReleaseNotes(update.release.notes, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                if (update.release.pageUrl.isNotEmpty()) TextButton({ context.openUrl(update.release.pageUrl) }, Modifier.padding(start = 4.dp)) { Text(stringResource(R.string.update_page)) }
            }
        }
    }
    if (confirmMobile) {
        ConfirmDialog(
            stringResource(R.string.update_mobile_title), stringResource(R.string.update_mobile_text, sizeText(update.apk.size)),
            stringResource(R.string.update_mobile_confirm), manager::downloadAndInstall, { confirmMobile = false },
        )
    }
}

@Composable
private fun Progress(state: UpdateState.Downloading, manager: UpdateManager) {
    val fraction = if (state.total > 0) state.done.toFloat() / state.total else 0f
    LinearWavyProgressIndicator({ fraction }, Modifier.fillMaxWidth().padding(vertical = 4.dp), trackColor = MaterialTheme.colorScheme.surface)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.update_progress, sizeText(state.done), sizeText(state.total)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.tabular)
        TextButton(manager::cancel) { Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.onTertiaryContainer) }
    }
}

/** The file is already verified; the installation continues as soon as the user is back with the permission. */
@Composable
private fun PermissionNotice(manager: UpdateManager) {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(asked) {
        if (asked && context.packageManager.canRequestPackageInstalls()) manager.downloadAndInstall()
        onPauseOrDispose {}
    }
    Notice(stringResource(R.string.update_permission), Tone.WARNING, icon = painterResource(R.drawable.ic_shield)) {
        TextButton({
            asked = true
            context.openOrElse(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())) {
                context.openOrElse(Intent(Settings.ACTION_SECURITY_SETTINGS)) {}
            }
        }) { Text(stringResource(R.string.action_allow)) }
    }
}

@Composable
private fun failureText(failure: UpdateFailure) = stringResource(
    when (failure) {
        UpdateFailure.DOWNLOAD -> R.string.update_error_download
        UpdateFailure.STORAGE_FULL -> R.string.update_error_storage
        UpdateFailure.NO_DIGEST -> R.string.update_error_no_digest
        UpdateFailure.DIGEST -> R.string.update_error_digest
        UpdateFailure.NOT_GENUINE -> R.string.update_error_signature
        UpdateFailure.NOT_NEWER -> R.string.update_error_not_newer
        UpdateFailure.INSTALL_CANCELLED -> R.string.update_error_cancelled
        UpdateFailure.INSTALL_BLOCKED -> R.string.update_error_blocked
        UpdateFailure.INSTALL_CONFLICT -> R.string.update_error_conflict
        UpdateFailure.INSTALL -> R.string.update_error_install
    },
)

@Composable
private fun releaseDate(iso: String): String? {
    val context = LocalContext.current
    return remember(iso) {
        try {
            DateUtils.formatDateTime(context, Instant.parse(iso).toEpochMilli(), DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

/** GitHub release notes, reduced to headings, bullets and plain text. */
@Composable
private fun ReleaseNotes(markdown: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        plainNotes(markdown).forEach { line ->
            when (line.kind) {
                NoteKind.HEADING -> Text(line.text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp).semantics { heading() })
                NoteKind.BULLET -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("•", style = MaterialTheme.typography.bodyMedium)
                    Text(line.text, style = MaterialTheme.typography.bodyMedium)
                }
                NoteKind.TEXT -> Text(line.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
