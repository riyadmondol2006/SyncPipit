package com.riyadm.syncpipit.widget

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.components.CircleIconButton
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProviders
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.appContainer
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.ThemeMode
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.shortcut.AppLinks
import com.riyadm.syncpipit.ui.theme.DarkColors
import com.riyadm.syncpipit.ui.theme.LightColors
import kotlinx.coroutines.flow.first

/** Narrower than this, the words between icon and button would shrink to an ellipsis. */
private val WITH_TEXT = 180.dp

/** Status and one button. */
class StatusWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 40.dp), DpSize(110.dp, 100.dp), DpSize(WITH_TEXT, 40.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) = provide(context) { StatusContent(it) }
}

/** Every folder pair with its own sync button. */
class PairsWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) = provide(context) { PairsContent(it) }
}

class StatusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StatusWidget()
}

class PairsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PairsWidget()
}

private suspend fun GlanceAppWidget.provide(context: Context, content: @Composable (Overview) -> Unit) {
    val container = context.appContainer
    val first = container?.overview()?.first()
    val settings = container?.settings?.current()
    provideContent {
        if (container != null && first != null && settings != null) Themed(container, settings) {
            val overview by container.overview().collectAsState(first)
            content(overview)
        }
    }
}

@Composable
private fun Themed(container: AppContainer, first: AppSettings, content: @Composable () -> Unit) {
    val settings by container.settings.settings.collectAsState(first)
    val own = when (settings.theme) {
        ThemeMode.SYSTEM -> ColorProviders(LightColors, DarkColors)
        ThemeMode.LIGHT -> ColorProviders(LightColors)
        ThemeMode.DARK, ThemeMode.BLACK -> ColorProviders(DarkColors)
    }
    val colors: ColorProviders = if (settings.dynamicColor && Build.VERSION.SDK_INT >= 31) GlanceTheme.colors else own
    GlanceTheme(colors, content)
}

@Composable
private fun StatusContent(overview: Overview) {
    val context = LocalContext.current
    val tall = LocalSize.current.height >= 100.dp
    val root = GlanceModifier.fillMaxSize().appWidgetBackground().background(GlanceTheme.colors.surface).cornerRadius(24.dp)
        .clickable(actionStartActivity(AppLinks.open(context, Route.Home)))
    if (tall) {
        Column(root.padding(16.dp)) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                StateIcon(overview.state, 28)
                Spacer(GlanceModifier.defaultWeight())
                SyncButton(overview, null)
            }
            Spacer(GlanceModifier.defaultWeight())
            StatusText(overview, 2)
        }
    } else {
        Row(root.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (LocalSize.current.width >= WITH_TEXT) {
                StateIcon(overview.state, 24)
                Column(GlanceModifier.defaultWeight().padding(horizontal = 10.dp)) { StatusText(overview, 1) }
            } else {
                Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) { StateIcon(overview.state, 32, overview.headline(context)) }
            }
            SyncButton(overview, null)
        }
    }
}

@Composable
private fun StatusText(overview: Overview, headlineLines: Int) {
    val context = LocalContext.current
    Text(
        overview.headline(context),
        style = TextStyle(GlanceTheme.colors.onSurface, 15.sp, FontWeight.Medium),
        maxLines = headlineLines,
    )
    val last = overview.lastSuccess?.let { context.getString(R.string.widget_last_sync, shortTime(context, it)) }
    if (last != null) Text(last, style = TextStyle(GlanceTheme.colors.onSurfaceVariant, 12.sp), maxLines = 1)
}

@Composable
private fun PairsContent(overview: Overview) {
    val context = LocalContext.current
    Column(GlanceModifier.fillMaxSize().appWidgetBackground().background(GlanceTheme.colors.surface).cornerRadius(24.dp)) {
        Row(
            GlanceModifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)
                .clickable(actionStartActivity(AppLinks.open(context, Route.Home))),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StateIcon(overview.state, 24)
            Column(GlanceModifier.defaultWeight().padding(horizontal = 12.dp)) { StatusText(overview, 1) }
            if (overview.pairs.isNotEmpty()) SyncButton(overview, null)
        }
        if (overview.pairs.isEmpty()) {
            Box(GlanceModifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                Text(context.getString(R.string.widget_empty), style = TextStyle(GlanceTheme.colors.onSurfaceVariant, 14.sp))
            }
        } else {
            LazyColumn(GlanceModifier.defaultWeight().padding(horizontal = 8.dp)) {
                items(overview.pairs, { it.id.hashCode().toLong() }) { PairRow(it, overview) }
            }
        }
    }
}

@Composable
private fun PairRow(line: PairLine, overview: Overview) {
    val context = LocalContext.current
    Column {
        Row(
            GlanceModifier.fillMaxWidth().background(GlanceTheme.colors.secondaryContainer).cornerRadius(16.dp).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                .clickable(actionStartActivity(AppLinks.open(context, Route.PairDetail(line.id)))),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(GlanceModifier.defaultWeight()) {
                Text(line.name, style = TextStyle(GlanceTheme.colors.onSecondaryContainer, 14.sp, FontWeight.Medium), maxLines = 1)
                val status = when {
                    line.state == OverviewState.OK && line.lastSuccess != null -> context.getString(R.string.widget_synced_at, shortTime(context, line.lastSuccess))
                    else -> context.getString(line.state.label)
                }
                Text(status, style = TextStyle(GlanceTheme.colors.onSurfaceVariant, 12.sp), maxLines = 1)
            }
            Spacer(GlanceModifier.width(8.dp))
            // A pair that is switched off keeps the height of the others.
            if (line.state != OverviewState.PAUSED) SyncButton(overview, line) else Spacer(GlanceModifier.height(44.dp))
        }
        Spacer(GlanceModifier.height(6.dp))
    }
}

/** For one pair, or for all of them when [line] is null. While syncing, the button stops the run. */
@Composable
private fun SyncButton(overview: Overview, line: PairLine?) {
    val context = LocalContext.current
    val running = if (line == null) overview.state == OverviewState.SYNCING else line.state == OverviewState.SYNCING
    val description = when {
        running -> context.getString(R.string.tile_stop)
        line != null -> context.getString(R.string.shortcut_sync_pair, line.name)
        else -> context.getString(R.string.tile_sync)
    }
    CircleIconButton(
        ImageProvider(if (running) R.drawable.ic_stop else R.drawable.ic_sync),
        description,
        actionRunCallback<SyncAction>(actionParametersOf(SyncAction.STOP to running, SyncAction.PAIR to line?.id.orEmpty())),
        GlanceModifier.size(if (line == null) 48.dp else 44.dp),
        backgroundColor = if (line == null) GlanceTheme.colors.primary else null,
        contentColor = if (line == null) GlanceTheme.colors.onPrimary else GlanceTheme.colors.onSecondaryContainer,
    )
}

@Composable
private fun StateIcon(state: OverviewState, size: Int, description: String? = null) {
    val icon = when (state) {
        OverviewState.OK -> R.drawable.ic_check_circle
        OverviewState.SYNCING -> R.drawable.ic_sync
        OverviewState.HELD, OverviewState.SIGN_IN -> R.drawable.ic_warning
        OverviewState.FAILED -> R.drawable.ic_error
        OverviewState.PAUSED, OverviewState.WAITING_FIRST_RUN -> R.drawable.ic_pause
        OverviewState.NO_PAIRS -> R.drawable.ic_folder
    }
    val tint = when (state) {
        OverviewState.FAILED -> GlanceTheme.colors.error
        OverviewState.OK, OverviewState.SYNCING -> GlanceTheme.colors.secondary
        else -> GlanceTheme.colors.onSurfaceVariant
    }
    Image(ImageProvider(icon), description, GlanceModifier.size(size.dp), colorFilter = ColorFilter.tint(tint))
}

class SyncAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val sync = context.appContainer?.sync ?: return
        val pair = parameters[PAIR].orEmpty()
        when {
            parameters[STOP] == true -> sync.cancel()
            pair.isEmpty() -> sync.syncNow()
            else -> sync.syncNow(listOf(pair))
        }
    }

    companion object {
        val STOP = ActionParameters.Key<Boolean>("stop")
        val PAIR = ActionParameters.Key<String>("pair")
    }
}
