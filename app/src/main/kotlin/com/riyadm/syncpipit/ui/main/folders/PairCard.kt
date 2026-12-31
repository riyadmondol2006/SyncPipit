package com.riyadm.syncpipit.ui.main.folders

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.Schedule
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.StatusPill
import com.riyadm.syncpipit.ui.components.isLargeText
import com.riyadm.syncpipit.ui.main.common.DevicePlace
import com.riyadm.syncpipit.ui.main.common.PairFacts
import com.riyadm.syncpipit.ui.main.common.PairStatus
import com.riyadm.syncpipit.ui.main.common.arrow
import com.riyadm.syncpipit.ui.main.common.displayName
import com.riyadm.syncpipit.ui.main.common.icon
import com.riyadm.syncpipit.ui.main.common.look
import com.riyadm.syncpipit.ui.main.common.remoteText
import com.riyadm.syncpipit.ui.main.common.text
import com.riyadm.syncpipit.ui.main.common.title

/** One folder pair: what goes where, how it is doing, and its switch. */
@Composable
fun PairCard(
    facts: PairFacts,
    status: PairStatus,
    formats: Formats,
    now: Long,
    selected: Boolean,
    lifted: Boolean,
    onOpen: () -> Unit,
    onEnable: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Drag handle and menu. */
    tools: @Composable () -> Unit,
) {
    val pair = facts.pair
    Surface(
        onOpen,
        modifier.fillMaxWidth().semantics { this.selected = selected },
        shape = MaterialTheme.shapes.large,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (lifted) BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary) else null,
        shadowElevation = if (lifted) 6.dp else 0.dp,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, bottom = 14.dp)) {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(pair.displayName(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                tools()
            }
            RoutePlaces(facts, Modifier.padding(end = 12.dp))
            Row(Modifier.padding(top = 12.dp, end = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                    status.look().let { StatusPill(it.text, it.tone, icon = painterResource(it.icon)) }
                    Text(timing(facts, status, formats, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val name = stringResource(R.string.pair_switch, pair.displayName())
                Switch(pair.enabled, onEnable, Modifier.semantics { contentDescription = name })
            }
        }
    }
}

/** Device on top, remote below, and the arrow between them pointing the way files travel. */
@Composable
fun RoutePlaces(facts: PairFacts, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val pair = facts.pair
    val device = DevicePlace.of(pair.localRoot)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.semantics(true) {}, Arrangement.spacedBy(2.dp)) {
        Place(if (device.storage == DevicePlace.Storage.REMOVABLE) R.drawable.ic_sd_card else R.drawable.ic_smartphone, device.text())
        Icon(painterResource(pair.method.arrow), stringResource(pair.method.title), Modifier.padding(start = 2.dp).size(16.dp), tint = quiet)
        val group = facts.account?.let { app.connector.provider(it.providerId).group }
        Place(group?.icon ?: R.drawable.ic_cloud_off, remoteText(facts.account, pair.remoteRoot))
    }
}

@Composable
private fun Place(icon: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
}

/** When it last worked and when it runs next. */
@Composable
fun timing(facts: PairFacts, status: PairStatus, formats: Formats, now: Long): String {
    val last = facts.lastSuccess?.let { stringResource(R.string.pair_last, formats.ago(it, now)) } ?: stringResource(R.string.pair_never)
    val next = facts.nextRun
    val coming = when {
        status !is PairStatus.UpToDate && status !is PairStatus.NeverSynced -> null
        next == null -> if (facts.pair.schedule == Schedule.Manual) stringResource(R.string.pair_manual_only) else null
        next <= now -> stringResource(R.string.home_next_now)
        else -> stringResource(R.string.home_next, formats.until(next, now))
    }
    return if (coming == null) last else last + (if (isLargeText()) "\n" else " · ") + coming
}
