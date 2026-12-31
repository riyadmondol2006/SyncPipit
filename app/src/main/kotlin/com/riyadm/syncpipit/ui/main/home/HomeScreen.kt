package com.riyadm.syncpipit.ui.main.home

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.container
import com.riyadm.syncpipit.ui.components.onContainer
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.components.rememberFormats
import com.riyadm.syncpipit.ui.components.rememberNow
import com.riyadm.syncpipit.ui.components.sentence
import com.riyadm.syncpipit.ui.main.common.ChangeCounts
import com.riyadm.syncpipit.ui.main.common.SplitScreen
import com.riyadm.syncpipit.ui.main.common.heldText
import com.riyadm.syncpipit.ui.main.common.icon
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.sentence
import com.riyadm.syncpipit.ui.main.common.short
import com.riyadm.syncpipit.ui.main.shell.ScrollUpOnReselect
import com.riyadm.syncpipit.ui.theme.tabular

private const val CardsBeforeFold = 3

@Composable
fun HomeScreen(nav: Navigator) {
    val app = LocalApp.current
    val model = viewModel { HomeModel(app) }
    val state by model.state.collectAsStateWithLifecycle()
    val formats = rememberFormats()
    val now by rememberNow()
    val list = rememberLazyListState()
    val mayNotify = notificationsAllowed()
    val syncNow = rememberSyncNow()
    ScrollUpOnReselect(Route.Home, list)

    val loaded = state
    if (loaded == null) {
        PipitScreen(stringResource(R.string.app_name)) { item { LoadingBox() } }
        return
    }
    val cards = loaded.attention + if (mayNotify || loaded.headline == Headline.NothingSetUp) emptyList() else listOf(Attention.Notifications)

    SplitScreen(
        title = stringResource(R.string.app_name),
        listState = list,
        lead = {
            Status(loaded, formats, now)
            if (loaded.sync.running) SyncProgress(loaded, formats)
            MainButton(loaded, nav, onSync = { syncNow(emptyList()) }, onStop = app.sync::cancel)
        },
        rest = {
            attention(cards, formats, now, nav)
            if (loaded.headline != Headline.NothingSetUp) lastRun(loaded, formats, now, nav)
            accounts(loaded.accounts, formats, nav)
        },
    )
}

@Composable
private fun LoadingBox() {
    Box(Modifier.fillMaxWidth().heightIn(min = 240.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/** Asked again on every return to the app, because the user changes it in the system settings. */
@Composable
private fun notificationsAllowed(): Boolean {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(context) {
        allowed = Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        onPauseOrDispose {}
    }
    return allowed
}

@Composable
private fun Status(state: HomeState, formats: Formats, now: Long) {
    val (tone, icon, title) = when (state.headline) {
        Headline.NothingSetUp -> Triple(Tone.NEUTRAL, R.drawable.ic_folder_open, R.string.home_nothing)
        Headline.Syncing -> Triple(Tone.ACCENT, R.drawable.ic_sync, R.string.home_syncing)
        Headline.NeedsAttention -> Triple(Tone.WARNING, R.drawable.ic_warning, R.string.home_attention)
        is Headline.Paused -> Triple(Tone.NEUTRAL, state.headline.by.icon, R.string.home_paused)
        Headline.FirstSync -> Triple(Tone.NEUTRAL, R.drawable.ic_schedule, R.string.home_first)
        Headline.UpToDate -> Triple(Tone.SUCCESS, R.drawable.ic_check, R.string.home_ok)
    }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.padding(bottom = 12.dp).size(56.dp).clip(MaterialTheme.shapes.medium).background(tone.container()),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(icon), null, Modifier.size(32.dp), tint = tone.onContainer()) }
        Text(
            stringResource(title),
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
        )
        statusLines(state, formats, now).forEach {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun statusLines(state: HomeState, formats: Formats, now: Long): List<String> = buildList {
    when (val headline = state.headline) {
        Headline.NothingSetUp -> add(stringResource(if (state.accounts.isEmpty()) R.string.home_nothing_text else R.string.home_no_pairs_text))
        Headline.Syncing -> {
            val pair = state.pairNames[state.sync.pairId]
            if (pair != null) add(pair.displayName())
        }
        Headline.NeedsAttention -> {
            val count = state.attention.count { it.urgent }
            add(pluralStringResource(R.plurals.home_attention_text, count, count))
        }
        is Headline.Paused -> add(stringResource(headline.by.sentence))
        Headline.FirstSync -> add(stringResource(R.string.home_first_text))
        Headline.UpToDate -> state.partlyWaiting?.let { (count, blocker) ->
            add(pluralStringResource(R.plurals.home_partly_waiting, count, count, stringResource(blocker.short)))
        }
    }
    if (state.headline == Headline.Syncing || state.headline == Headline.NothingSetUp) return@buildList
    val last = state.lastSuccess?.let { stringResource(R.string.home_last_sync, formats.ago(it, now)) }
    val next = state.nextRun?.takeIf { state.headline !is Headline.Paused }?.let {
        if (it <= now) stringResource(R.string.home_next_now) else stringResource(R.string.home_next, formats.until(it, now))
    }
    listOfNotNull(last, next).takeIf { it.isNotEmpty() }?.let { add(it.joinToString(" · ")) }
}

@Composable
private fun MainButton(state: HomeState, nav: Navigator, onSync: () -> Unit, onStop: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp)
    when {
        state.sync.running -> FilledTonalButton(onStop, modifier, enabled = state.sync.phase != com.riyadm.syncpipit.core.contract.SyncPhase.CANCELLING) {
            ButtonContent(R.drawable.ic_stop, stringResource(R.string.home_stop))
        }
        state.headline == Headline.NothingSetUp && state.accounts.isEmpty() ->
            Button({ nav.open(Route.ChooseProvider) }, modifier) { ButtonContent(R.drawable.ic_add, stringResource(R.string.home_add_account)) }
        state.headline == Headline.NothingSetUp ->
            Button({ nav.open(Route.PairEditor()) }, modifier) { ButtonContent(R.drawable.ic_add, stringResource(R.string.pair_create)) }
        else -> Button(onSync, modifier) { ButtonContent(R.drawable.ic_sync, stringResource(R.string.home_sync_now)) }
    }
}

@Composable
private fun ButtonContent(@DrawableRes icon: Int, text: String) {
    Icon(painterResource(icon), null, Modifier.size(ButtonDefaults.IconSize))
    Text(text, Modifier.padding(start = ButtonDefaults.IconSpacing), style = MaterialTheme.typography.titleMedium)
}

private fun LazyListScope.attention(cards: List<Attention>, formats: Formats, now: Long, nav: Navigator) {
    if (cards.isEmpty()) return
    item(key = "attention") {
        var all by rememberSaveable { mutableStateOf(false) }
        val shown = if (all) cards else cards.take(CardsBeforeFold)
        Column(Modifier.pipitItem(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.forEach { AttentionCard(it, formats, now, nav) }
            if (shown.size < cards.size) {
                val hidden = cards.size - shown.size
                TextButton({ all = true }, Modifier.align(Alignment.CenterHorizontally)) { Text(pluralStringResource(R.plurals.home_show_more, hidden, hidden)) }
            }
        }
    }
}

private class Card(val tone: Tone, @DrawableRes val icon: Int, val title: String, val text: String, val action: String, val go: () -> Unit)

@Composable
private fun AttentionCard(item: Attention, formats: Formats, now: Long, nav: Navigator) {
    val card = when (item) {
        Attention.StoragePermission -> Card(
            Tone.ERROR, R.drawable.ic_folder, stringResource(R.string.card_storage_title), stringResource(R.string.card_storage_text),
            stringResource(R.string.card_allow),
        ) { nav.open(Route.Permissions) }
        is Attention.SignIn -> Card(
            Tone.ERROR, R.drawable.ic_key, stringResource(R.string.card_sign_in_title, item.account.name), stringResource(R.string.card_sign_in_text),
            stringResource(R.string.card_reconnect),
        ) { nav.open(Route.Connect(item.account.providerId, item.account.id)) }
        is Attention.Held -> Card(
            Tone.WARNING, R.drawable.ic_shield, stringResource(R.string.card_held_title, item.pair.displayName()), heldText(item.pair.hold!!),
            stringResource(R.string.card_review),
        ) { nav.open(Route.Preview(item.pair.id)) }
        is Attention.NeedsReview -> Card(
            Tone.WARNING, R.drawable.ic_preview, stringResource(R.string.card_review_title, item.pair.displayName()), stringResource(R.string.card_review_text),
            stringResource(R.string.card_review),
        ) { nav.open(Route.Preview(item.pair.id)) }
        is Attention.Conflicts -> Card(
            Tone.WARNING, R.drawable.ic_conflict, pluralStringResource(R.plurals.card_conflicts_title, item.count, item.count),
            stringResource(R.string.card_conflicts_text), stringResource(R.string.card_choose),
        ) { nav.open(Route.Conflicts) }
        is Attention.Failed -> Card(
            Tone.ERROR, R.drawable.ic_sync_problem, stringResource(R.string.card_failed_title, item.pair.displayName()), failedText(item.run),
            stringResource(R.string.card_details),
        ) { nav.open(Route.RunDetail(item.run.id)) }
        is Attention.Stale -> Card(
            Tone.WARNING, R.drawable.ic_schedule, stringResource(R.string.card_stale_title, item.pair.displayName()),
            stringResource(R.string.card_stale_text, formats.ago(item.lastSuccess, now)), stringResource(R.string.card_see_why),
        ) { nav.open(Route.PairDetail(item.pair.id)) }
        Attention.Battery -> Card(
            Tone.NEUTRAL, R.drawable.ic_battery_alert, stringResource(R.string.card_battery_title), stringResource(R.string.card_battery_text),
            stringResource(R.string.card_allow),
        ) { nav.open(Route.Permissions) }
        Attention.Notifications -> Card(
            Tone.NEUTRAL, R.drawable.ic_notifications, stringResource(R.string.card_notifications_title), stringResource(R.string.card_notifications_text),
            stringResource(R.string.card_allow),
        ) { nav.open(Route.Permissions) }
    }
    Notice(card.text, card.tone, title = card.title, icon = painterResource(card.icon)) {
        // Solid in the card's own ink, so the way out is the strongest thing on the card.
        val colors = ButtonDefaults.buttonColors(card.tone.onContainer(), card.tone.container())
        Button(card.go, colors = colors) { Text(card.action) }
    }
}

@Composable
private fun failedText(run: SyncRun): String {
    val error = run.error
    return when {
        run.failed > 0 -> pluralStringResource(R.plurals.card_failed_files, run.failed, run.failed)
        error != null -> stringResource(error.kind.sentence)
        else -> stringResource(R.string.card_failed_text)
    }
}

private fun LazyListScope.lastRun(state: HomeState, formats: Formats, now: Long, nav: Navigator) {
    val run = state.lastRun ?: return
    item(key = "last-run") {
        Section(stringResource(R.string.home_recent), Modifier.pipitItem()) {
            Surface({ nav.open(Route.RunDetail(run.id)) }, color = androidx.compose.ui.graphics.Color.Transparent) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val name = state.pairNames[run.pairId]?.displayName() ?: run.pairName
                    Column {
                        Text(name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            formats.ago(run.endedAt ?: run.startedAt, now),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ChangeCounts(run, formats)
                }
            }
        }
    }
}

private fun LazyListScope.accounts(accounts: List<Account>, formats: Formats, nav: Navigator) {
    if (accounts.isEmpty()) return
    item(key = "accounts") {
        val app = LocalApp.current
        Section(stringResource(R.string.home_accounts), Modifier.pipitItem()) {
            accounts.forEach { account ->
                Surface({ nav.open(Route.AccountEditor(account.id)) }, color = androidx.compose.ui.graphics.Color.Transparent) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Icon(painterResource(app.connector.provider(account.providerId).group.icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(account.name, style = MaterialTheme.typography.bodyLarge)
                            Storage(account, formats)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Storage(account: Account, formats: Formats) {
    val quota = account.quota
    val used = quota?.used
    val total = quota?.total?.takeIf { it > 0 }
    val free = quota?.free ?: if (used != null && total != null) total - used else null
    val text = when {
        total != null && free != null -> stringResource(R.string.home_free_of, formats.size(free), formats.size(total))
        used != null -> stringResource(R.string.home_used, formats.size(used))
        free != null -> stringResource(R.string.home_free, formats.size(free))
        else -> stringResource(R.string.home_quota_unknown)
    }
    if (total != null && (used != null || free != null)) {
        val fraction = ((used ?: (total - free!!)).toFloat() / total).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { fraction },
            // The sentence below carries the numbers.
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
            color = if (fraction > 0.95f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            drawStopIndicator = {},
        )
    }
    Text(text, style = MaterialTheme.typography.bodyMedium.tabular, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
