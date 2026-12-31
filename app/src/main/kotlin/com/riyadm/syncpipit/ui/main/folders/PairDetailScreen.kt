package com.riyadm.syncpipit.ui.main.folders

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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.NetworkChoice
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.plan.SyncPlanner
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.StatusPill
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.container
import com.riyadm.syncpipit.ui.components.onContainer
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.rememberFormats
import com.riyadm.syncpipit.ui.components.rememberNow
import com.riyadm.syncpipit.ui.components.scheduleText
import com.riyadm.syncpipit.ui.components.sentence
import com.riyadm.syncpipit.ui.main.common.Fact
import com.riyadm.syncpipit.ui.main.common.MethodDiagram
import com.riyadm.syncpipit.ui.main.common.PairFacts
import com.riyadm.syncpipit.ui.main.common.PairStatus
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.explanation
import com.riyadm.syncpipit.ui.main.common.heldText
import com.riyadm.syncpipit.ui.main.common.icon
import com.riyadm.syncpipit.ui.main.common.label
import com.riyadm.syncpipit.ui.main.common.look
import com.riyadm.syncpipit.ui.main.common.pairFacts
import com.riyadm.syncpipit.ui.main.common.sentence
import com.riyadm.syncpipit.ui.main.common.status
import com.riyadm.syncpipit.ui.main.common.title
import com.riyadm.syncpipit.ui.main.home.rememberSyncNow
import com.riyadm.syncpipit.ui.main.shell.LocalInSecondPane
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

private const val RUNS_SHOWN = 5

/** [facts] is null when the pair no longer exists. */
class PairDetailState(val facts: PairFacts?, val runs: List<SyncRun>, val previousCopies: Int, val settings: AppSettings)

class PairDetailModel(app: AppContainer, pairId: String) : ViewModel() {
    val state = combine(app.pairFacts(), app.activity.runs(pairId, RUNS_SHOWN), app.trash.items, app.settings.settings) { all, runs, trash, settings ->
        PairDetailState(all.find { it.pair.id == pairId }, runs, trash.count { it.pairId == pairId }, settings)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun PairDetailScreen(pairId: String, nav: Navigator) {
    val app = LocalApp.current
    val model = viewModel { PairDetailModel(app, pairId) }
    val loaded by model.state.collectAsStateWithLifecycle()
    val sync by app.sync.state.collectAsStateWithLifecycle()
    val formats = rememberFormats()
    val now by rememberNow()
    val syncNow = rememberSyncNow()
    val beside = LocalInSecondPane.current

    val state = loaded
    val facts = state?.facts
    PipitScreen(
        title = facts?.pair?.displayName().orEmpty(),
        onBack = if (beside) null else nav::back,
        spacing = 16.dp,
        actions = {
            if (facts != null) {
                IconButton({ nav.open(Route.PairEditor(pairId)) }) { Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.pair_edit)) }
                PairMenu(facts.pair, nav, onDeleted = nav::back)
            }
        },
    ) {
        if (state == null) {
            item { Box(Modifier.fillMaxWidth().heightIn(min = 240.dp), Alignment.Center) { CircularProgressIndicator() } }
            return@PipitScreen
        }
        if (facts == null) {
            item { EmptyState(painterResource(R.drawable.ic_folder), stringResource(R.string.pair_gone), stringResource(R.string.pair_gone_text)) }
            return@PipitScreen
        }
        val status = facts.status(sync)
        item(key = "status") { StatusBlock(facts, status, sync, formats, now, Modifier.pipitItem()) }
        problem(facts, status, nav)
        item(key = "buttons") {
            Row(Modifier.pipitItem(), Arrangement.spacedBy(8.dp)) {
                val tall = Modifier.weight(1f).heightIn(min = 52.dp)
                if (status == PairStatus.Syncing || status == PairStatus.Queued) {
                    FilledTonalButton(app.sync::cancel, tall, enabled = sync.phase != SyncPhase.CANCELLING) { Text(stringResource(R.string.home_stop)) }
                } else {
                    Button({ syncNow(listOf(pairId)) }, tall) { Text(stringResource(R.string.home_sync_now)) }
                }
                FilledTonalButton({ nav.open(Route.Preview(pairId)) }, tall) { Text(stringResource(R.string.pair_preview_short)) }
            }
        }
        item(key = "method") {
            Section(stringResource(R.string.pair_what), Modifier.pipitItem()) {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) {
                    RoutePlaces(facts)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        MethodDiagram(facts.pair.method, Modifier.padding(top = 2.dp))
                        Column {
                            Text(stringResource(facts.pair.method.title), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(facts.pair.method.explanation), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item(key = "rules") { Rules(facts, state.settings, formats, Modifier.pipitItem()) }
        history(state, formats, now, nav)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusBlock(facts: PairFacts, status: PairStatus, sync: SyncState, formats: Formats, now: Long, modifier: Modifier) {
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        status.look().let { StatusPill(it.text, it.tone, icon = painterResource(it.icon)) }
        if (status == PairStatus.Syncing) {
            Text(stringResource(sync.phase.label), style = MaterialTheme.typography.bodyLarge)
            val bar = MaterialTheme.colorScheme.tertiary
            val track = MaterialTheme.colorScheme.surfaceContainerHighest
            if (sync.bytesTotal > 0) {
                LinearWavyProgressIndicator({ sync.bytesDone.toFloat() / sync.bytesTotal }, Modifier.fillMaxWidth(), bar, track)
                Text(
                    stringResource(R.string.home_files_of, formats.count(sync.filesDone), formats.count(sync.filesTotal)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LinearWavyProgressIndicator(Modifier.fillMaxWidth(), bar, track)
            }
        } else {
            Text(timing(facts, status, formats, now), style = MaterialTheme.typography.bodyLarge)
            if (status is PairStatus.Waiting || status == PairStatus.Off) {
                facts.blockers.forEach { Text(stringResource(it.sentence), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

private fun LazyListScope.problem(facts: PairFacts, status: PairStatus, nav: Navigator) {
    if (!status.needsUser) return
    item(key = "problem") {
        val pair = facts.pair
        val (text, action, go) = when (status) {
            PairStatus.Held -> Triple(heldText(pair.hold!!), R.string.card_review) { nav.open(Route.Preview(pair.id)) }
            PairStatus.NeedsReview -> Triple(stringResource(R.string.card_review_text), R.string.card_review) { nav.open(Route.Preview(pair.id)) }
            PairStatus.SignIn -> Triple(stringResource(R.string.card_sign_in_text), R.string.card_reconnect) {
                facts.account?.let { nav.open(Route.Connect(it.providerId, it.id)) } ?: nav.open(Route.Accounts)
            }
            PairStatus.StoragePermission -> Triple(stringResource(R.string.card_storage_text), R.string.card_allow) { nav.open(Route.Permissions) }
            is PairStatus.Failed -> Triple(
                stringResource(status.run.error?.kind?.sentence ?: R.string.card_failed_text), R.string.card_details,
            ) { nav.open(Route.RunDetail(status.run.id)) }
            is PairStatus.Conflicts -> Triple(stringResource(R.string.card_conflicts_text), R.string.card_choose) { nav.open(Route.Conflicts) }
            PairStatus.Syncing, PairStatus.Queued, PairStatus.Off, is PairStatus.Waiting, PairStatus.NeverSynced, PairStatus.UpToDate -> return@item
        }
        val tone = status.look().tone
        Notice(text, tone, Modifier.pipitItem()) {
            Button(go, colors = androidx.compose.material3.ButtonDefaults.buttonColors(tone.onContainer(), tone.container())) { Text(stringResource(action)) }
        }
    }
}

@Composable
private fun Rules(facts: PairFacts, settings: AppSettings, formats: Formats, modifier: Modifier) {
    val pair = facts.pair
    val options = pair.options ?: settings.syncOptions
    Section(stringResource(R.string.pair_rules), modifier) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Fact(stringResource(R.string.pair_rule_schedule), scheduleText(pair.schedule ?: settings.schedule, formats))
            if (pair.instantUpload) Fact(stringResource(R.string.pair_rule_instant), stringResource(R.string.main_on))
            Fact(stringResource(R.string.pair_rule_network), stringResource(if (options.network == NetworkChoice.WIFI_ONLY) R.string.opts_wifi_only else R.string.opts_any_network))
            Fact(
                stringResource(R.string.pair_rule_power),
                when {
                    options.chargingOnly -> stringResource(R.string.pair_rule_charging)
                    options.minBatteryPercent > 0 -> stringResource(R.string.opts_battery_above, formats.percent(options.minBatteryPercent / 100f))
                    else -> stringResource(R.string.opts_any_battery)
                },
            )
            pair.dateFolderTemplate?.takeIf { SyncPlanner.supportsDateFolders(pair.method) }?.let { Fact(stringResource(R.string.pair_rule_dates), it) }
            val filters = pair.includePatterns.size + pair.excludePatterns.size
            if (filters > 0) Fact(stringResource(R.string.pair_rule_filters), formats.count(filters))
            if (pair.encryption != null) Fact(stringResource(R.string.pair_rule_encryption), stringResource(R.string.main_on))
        }
    }
}

private fun LazyListScope.history(state: PairDetailState, formats: Formats, now: Long, nav: Navigator) {
    if (state.runs.isEmpty() && state.previousCopies == 0) return
    item(key = "history") {
        Section(stringResource(R.string.pair_history), Modifier.pipitItem()) {
            state.runs.forEach { run ->
                PipitRow(
                    title = formats.ago(run.startedAt, now),
                    summary = runSummary(run, formats),
                    onClick = { nav.open(Route.RunDetail(run.id)) },
                    trailing = { run.look().let { StatusPill(it.text, it.tone, Modifier.padding(start = 0.dp)) } },
                )
            }
            if (state.previousCopies > 0) {
                PipitRow(
                    title = stringResource(R.string.trash_title),
                    summary = formats.plural(R.plurals.trash_count, state.previousCopies),
                    icon = painterResource(R.drawable.ic_restore),
                    onClick = { nav.open(Route.Trash) },
                    trailing = { Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                )
            }
        }
    }
}

/** "12 uploaded, 4 downloaded" */
@Composable
private fun runSummary(run: SyncRun, formats: Formats): String = listOfNotNull(
    run.uploaded.takeIf { it > 0 }?.let { formats.plural(R.plurals.sum_uploaded, it) },
    run.downloaded.takeIf { it > 0 }?.let { formats.plural(R.plurals.sum_downloaded, it) },
    (run.deletedLocal + run.deletedRemote).takeIf { it > 0 }?.let { formats.plural(R.plurals.sum_deleted, it) },
).joinToString().ifEmpty { stringResource(R.string.sum_nothing) }
