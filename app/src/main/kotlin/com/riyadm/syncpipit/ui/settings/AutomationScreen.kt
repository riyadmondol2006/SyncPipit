package com.riyadm.syncpipit.ui.settings

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.drawable.Icon as SystemIcon
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.shortcut.PairShortcuts
import com.riyadm.syncpipit.tile.SyncTileService
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.widget.PairsWidgetReceiver
import com.riyadm.syncpipit.widget.StatusWidgetReceiver
import java.security.SecureRandom

/** The class that takes automation intents, in the :sync module. */
private const val RECEIVER = "com.riyadm.syncpipit.sync.AutomationReceiver"

/** What it sends after every run. */
private const val FINISHED = "com.riyadm.syncpipit.SYNC_FINISHED"

private enum class PairNames { NONE, OPTIONAL, REQUIRED }

private class AutomationAction(val name: String, val title: Int, val text: Int, val pairs: PairNames)

private val actions = listOf(
    AutomationAction("syncNow", R.string.automation_sync, R.string.automation_sync_text, PairNames.OPTIONAL),
    AutomationAction("cancelSync", R.string.automation_stop, R.string.automation_stop_text, PairNames.NONE),
    AutomationAction("enableAutosync", R.string.automation_on, R.string.automation_on_text, PairNames.OPTIONAL),
    AutomationAction("disableAutosync", R.string.automation_off, R.string.automation_off_text, PairNames.OPTIONAL),
    AutomationAction("enableFolderPair", R.string.automation_pair_on, R.string.automation_pair_on_text, PairNames.REQUIRED),
    AutomationAction("disableFolderPair", R.string.automation_pair_off, R.string.automation_pair_off_text, PairNames.REQUIRED),
)

@Composable
fun AutomationScreen(nav: Navigator) {
    val context = LocalContext.current
    val pairs by LocalApp.current.pairs.pairs.collectAsStateWithLifecycle(emptyList())
    var renewing by rememberSaveable { mutableStateOf(false) }
    SettingsScreen(stringResource(R.string.automation_title), nav::back) { settings ->
        val automation = settings.value.automation
        fun newSecret() = settings.update { it.copy(automation = it.automation.copy(secret = generateSecret())) }
        item { QuickAccess(pairs, Modifier.pipitItem()) }
        item {
            Section(stringResource(R.string.automation_apps), Modifier.pipitItem()) {
                SwitchRow(
                    stringResource(R.string.automation_switch), automation.enabled,
                    { on -> settings.update { it.copy(automation = it.automation.copy(enabled = on, secret = it.automation.secret.ifEmpty(::generateSecret))) } },
                    summary = stringResource(R.string.automation_switch_summary), icon = painterResource(R.drawable.ic_api),
                )
                if (automation.enabled && automation.secret.isNotEmpty()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.automation_secret), style = MaterialTheme.typography.labelLarge)
                        CodeBox(automation.secret, copyLabel = stringResource(R.string.automation_copy_secret), secret = true)
                        Text(stringResource(R.string.automation_secret_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton({ renewing = true }) { Text(stringResource(R.string.automation_renew)) }
                    }
                }
            }
            if (renewing) {
                ConfirmDialog(
                    stringResource(R.string.automation_renew_title), stringResource(R.string.automation_renew_text), stringResource(R.string.automation_renew),
                    ::newSecret, { renewing = false },
                )
            }
        }
        if (automation.enabled && automation.secret.isNotEmpty()) {
            item { Tasker(context.packageName, automation.secret, Modifier.pipitItem()) }
            item {
                Section(stringResource(R.string.automation_names), Modifier.pipitItem()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.automation_names_text), style = MaterialTheme.typography.bodyMedium)
                        CodeBox("folderPairs = Camera, Work*")
                    }
                }
            }
            item {
                Section(stringResource(R.string.automation_actions), Modifier.pipitItem()) {
                    val example = pairs.firstOrNull()?.name ?: stringResource(R.string.automation_example_pair)
                    actions.forEach { action -> ActionHelp(action, context.packageName, automation.secret, example) }
                }
            }
            item {
                Section(stringResource(R.string.automation_answer), Modifier.pipitItem()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.automation_answer_text), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.automation_finished), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.automation_finished_text), style = MaterialTheme.typography.bodyMedium)
                        CodeBox(FINISHED)
                    }
                }
            }
        }
    }
}

/** Widgets, the Quick Settings tile and shortcuts, each added with one tap where Android allows it. */
@Composable
private fun QuickAccess(pairs: List<FolderPair>, modifier: Modifier) {
    val context = LocalContext.current
    val widgets = AppWidgetManager.getInstance(context)
    var choosing by rememberSaveable { mutableStateOf(false) }
    Section(stringResource(R.string.quick_title), modifier) {
        if (widgets.isRequestPinAppWidgetSupported) {
            PipitRow(
                stringResource(R.string.quick_status_widget), summary = stringResource(R.string.widget_status_description), icon = painterResource(R.drawable.ic_sync),
                onClick = { widgets.requestPinAppWidget(ComponentName(context, StatusWidgetReceiver::class.java), null, null) },
                trailing = { RowIcon(R.drawable.ic_add) },
            )
            PipitRow(
                stringResource(R.string.quick_pairs_widget), summary = stringResource(R.string.widget_pairs_description), icon = painterResource(R.drawable.ic_folder),
                onClick = { widgets.requestPinAppWidget(ComponentName(context, PairsWidgetReceiver::class.java), null, null) },
                trailing = { RowIcon(R.drawable.ic_add) },
            )
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val label = stringResource(R.string.tile_sync)
            PipitRow(
                stringResource(R.string.quick_tile), summary = stringResource(R.string.quick_tile_summary), icon = painterResource(R.drawable.ic_tune),
                onClick = {
                    context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                        SyncTileService.component(context), label, SystemIcon.createWithResource(context, R.drawable.ic_sync), context.mainExecutor,
                    ) {}
                },
                trailing = { RowIcon(R.drawable.ic_add) },
            )
        } else {
            PipitRow(stringResource(R.string.quick_tile), summary = stringResource(R.string.quick_tile_manual), icon = painterResource(R.drawable.ic_tune))
        }
        if (pairs.isNotEmpty() && PairShortcuts.isSupported(context)) {
            PipitRow(
                stringResource(R.string.quick_shortcut), summary = stringResource(R.string.quick_shortcut_summary), icon = painterResource(R.drawable.ic_bolt),
                onClick = { choosing = true }, trailing = { RowIcon(R.drawable.ic_add) },
            )
        }
    }
    if (choosing) {
        ChoiceDialog(
            stringResource(R.string.quick_shortcut), null, pairs, { it.name },
            { pair -> choosing = false; PairShortcuts.pin(context, pair) }, { choosing = false }, text = stringResource(R.string.quick_shortcut_choose),
        )
    }
}

@Composable
private fun Tasker(packageName: String, secret: String, modifier: Modifier) {
    Section(stringResource(R.string.automation_tasker), modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.automation_tasker_text), style = MaterialTheme.typography.bodyMedium)
            Labelled(R.string.automation_package, packageName)
            Labelled(R.string.automation_class, RECEIVER)
            Labelled(R.string.automation_extras, "secret:$secret", secret = true)
        }
    }
}

@Composable
private fun Labelled(label: Int, value: String, secret: Boolean = false) {
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    CodeBox(value, secret = secret)
}

@Composable
private fun ActionHelp(action: AutomationAction, packageName: String, secret: String, pair: String) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(action.title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(action.text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CodeBox(action.name, copyLabel = stringResource(R.string.automation_copy_action))
        val names = if (action.pairs == PairNames.NONE) "" else " --es folderPairs " + shellQuote(pair.replace(',', '?'))
        CodeBox(
            "adb shell am broadcast -a ${action.name} -n $packageName/$RECEIVER --es secret $secret$names",
            copyLabel = stringResource(R.string.automation_copy_command), secret = true,
        )
        if (action.pairs == PairNames.OPTIONAL) {
            Text(stringResource(R.string.automation_optional), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Quoted twice: once for the computer's shell and once for the one on the device. */
internal fun shellQuote(text: String): String = "\"'" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("`", "\\`").replace("'", "'\\\\''") + "'\""

/** 128 bits, letters and digits only, so that it survives every shell and automation app. */
internal fun generateSecret(): String {
    val alphabet = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    val random = SecureRandom()
    return String(CharArray(24) { alphabet[random.nextInt(alphabet.length)] })
}
