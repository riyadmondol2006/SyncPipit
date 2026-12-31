package com.riyadm.syncpipit.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.tile.SyncTileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Redraws widgets and the tile when something they show changes. */
object SurfaceUpdater {
    @OptIn(FlowPreview::class)
    fun start(context: Context, container: AppContainer) {
        val look = container.settings.settings.map { it.theme to it.dynamicColor }.distinctUntilChanged()
        appScope.launch(Dispatchers.Default) {
            combine(container.overview(), look, ::Pair).debounce(300).collect {
                StatusWidget().updateAll(context)
                PairsWidget().updateAll(context)
                SyncTileService.requestUpdate(context)
            }
        }
    }
}
