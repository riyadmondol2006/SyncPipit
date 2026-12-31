package com.riyadm.syncpipit.ui.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.BuildConfig
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.pipitItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private val guide = listOf(
    R.string.guide_pairs to R.string.guide_pairs_text,
    R.string.guide_methods to R.string.guide_methods_text,
    R.string.guide_first to R.string.guide_first_text,
    R.string.guide_conflicts to R.string.guide_conflicts_text,
    R.string.guide_trash to R.string.guide_trash_text,
    R.string.guide_when to R.string.guide_when_text,
    R.string.guide_encryption to R.string.guide_encryption_text,
    R.string.guide_new_phone to R.string.guide_new_phone_text,
)

private val questions = listOf(
    R.string.faq_not_syncing to R.string.faq_not_syncing_text,
    R.string.faq_held to R.string.faq_held_text,
    R.string.faq_skipped to R.string.faq_skipped_text,
    R.string.faq_battery to R.string.faq_battery_text,
    R.string.faq_slow to R.string.faq_slow_text,
    R.string.faq_drive to R.string.faq_drive_text,
    R.string.faq_sd to R.string.faq_sd_text,
    R.string.faq_android_data to R.string.faq_android_data_text,
    R.string.faq_photos to R.string.faq_photos_text,
    R.string.faq_uninstall to R.string.faq_uninstall_text,
)

@Composable
fun SupportScreen(nav: Navigator) {
    val context = LocalContext.current
    var sharing by rememberSaveable { mutableStateOf(false) }
    SettingsScreen(stringResource(R.string.support_title), nav::back) { settings ->
        item { Topics(stringResource(R.string.guide_title), guide, Modifier.pipitItem()) }
        item { Topics(stringResource(R.string.faq_title), questions, Modifier.pipitItem()) }
        item { MakerHelp(nav, Modifier.pipitItem()) }
        item {
            Section(stringResource(R.string.problem_title), Modifier.pipitItem()) {
                SwitchRow(
                    stringResource(R.string.logging), settings.value.loggingEnabled, { on -> settings.update { it.copy(loggingEnabled = on) } },
                    summary = stringResource(R.string.logging_summary), icon = painterResource(R.drawable.ic_description),
                )
                PipitRow(
                    stringResource(R.string.share_log), summary = stringResource(R.string.share_log_summary), icon = painterResource(R.drawable.ic_share),
                    onClick = { sharing = true },
                )
                PipitRow(
                    stringResource(R.string.report), summary = stringResource(R.string.report_summary), icon = painterResource(R.drawable.ic_bug),
                    onClick = { context.openUrl(reportUrl()) }, trailing = { RowIcon(R.drawable.ic_open_in) },
                )
            }
        }
    }
    if (sharing) ShareLogDialog { sharing = false }
}

@Composable
private fun Topics(title: String, topics: List<Pair<Int, Int>>, modifier: Modifier) {
    Section(title, modifier) { topics.forEach { (question, answer) -> Expandable(stringResource(question)) { Paragraphs(stringResource(answer)) } } }
}

@Composable
private fun Paragraphs(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        text.split('\n').forEach { Text(it.trim(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** [reveal] unfolds it from outside, for example to show what needs attention; the user can still fold it again. */
@Composable
fun Expandable(title: String, initiallyOpen: Boolean = false, summary: String? = null, reveal: Boolean = false, content: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    LaunchedEffect(reveal) { if (reveal) open = true }
    val state = stringResource(if (open) R.string.expanded else R.string.collapsed)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = state }.heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(painterResource(R.drawable.ic_expand), null, Modifier.rotate(if (open) 180f else 0f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedVisibility(open) { Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { content() } }
    }
}

/** Battery settings that Android has no common switch for. [names] match [Build.MANUFACTURER] and [Build.BRAND]. */
enum class PhoneMaker(val label: String, val steps: Int, vararg val names: String) {
    SAMSUNG("Samsung", R.string.maker_samsung, "samsung"),
    XIAOMI("Xiaomi, Redmi, POCO", R.string.maker_xiaomi, "xiaomi", "redmi", "poco"),
    ONEPLUS("OnePlus", R.string.maker_oneplus, "oneplus"),
    OPPO("OPPO, realme", R.string.maker_oppo, "oppo", "realme"),
    HUAWEI("Huawei, Honor", R.string.maker_huawei, "huawei", "honor"),
    VIVO("vivo, iQOO", R.string.maker_vivo, "vivo", "iqoo");

    companion object {
        fun of(manufacturer: String, brand: String): PhoneMaker? =
            listOf(brand, manufacturer).firstNotNullOfOrNull { name -> entries.find { name.lowercase() in it.names } }
    }
}

@Composable
private fun MakerHelp(nav: Navigator, modifier: Modifier) {
    val context = LocalContext.current
    val mine = remember { PhoneMaker.of(Build.MANUFACTURER, Build.BRAND) }
    Column(modifier) {
        Section(stringResource(R.string.maker_title)) {
            Text(
                if (mine != null) stringResource(R.string.maker_intro_known, mine.label) else stringResource(R.string.maker_intro),
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium,
            )
            (listOfNotNull(mine) + PhoneMaker.entries.filter { it != mine }).forEach { maker ->
                Expandable(maker.label, initiallyOpen = maker == mine) { Steps(stringResource(maker.steps)) }
            }
            FlowRow(Modifier.padding(horizontal = 8.dp)) {
                TextButton({ context.openOrElse(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())) {} }) { Text(stringResource(R.string.maker_app_settings)) }
                TextButton({ nav.open(Route.Permissions) }) { Text(stringResource(R.string.perm_title)) }
            }
        }
    }
}

/** One numbered step per line. */
@Composable
fun Steps(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        text.split('\n').map(String::trim).filter(String::isNotEmpty).forEachIndexed { index, step ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("%d.".format(index + 1), Modifier.widthIn(min = 20.dp), style = MaterialTheme.typography.bodyMedium)
                Text(step, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ShareLogDialog(onDismiss: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var redact by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_log)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.share_log_text))
                SwitchRow(stringResource(R.string.share_log_redact), redact, { redact = it }, summary = stringResource(R.string.share_log_redact_summary))
                if (failed) Text(stringResource(R.string.share_log_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                scope.launch {
                    try {
                        shareFile(context, copyForSharing(context, app, redact))
                        onDismiss()
                    } catch (_: IOException) {
                        failed = true
                    }
                    busy = false
                }
            }, enabled = !busy) { Text(stringResource(R.string.share_log_action)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Only this folder is open to the file provider. */
private suspend fun copyForSharing(context: Context, app: AppContainer, redact: Boolean): Uri {
    val log = app.sync.exportLog(redact)
    val copy = withContext(Dispatchers.IO) { log.copyTo(File(context.cacheDir, "shared/syncpipit-log.txt"), overwrite = true) }
    return FileProvider.getUriForFile(context, "${context.packageName}.log", copy)
}

private fun shareFile(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}

/** Opens the form with the facts that every report needs. The user sees them and sends the report themselves. */
private fun reportUrl(): String {
    val body = """
        **What happened**


        **What you expected**


        **Steps**
        1.

        ---
        SyncPipit ${BuildConfig.VERSION_NAME}
        Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})
        ${Build.MANUFACTURER} ${Build.MODEL}
    """.trimIndent()
    return "$REPO_URL/issues/new".toUri().buildUpon().appendQueryParameter("body", body).build().toString()
}
