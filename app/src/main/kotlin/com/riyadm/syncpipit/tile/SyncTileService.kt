package com.riyadm.syncpipit.tile

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.appContainer
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.widget.Overview
import com.riyadm.syncpipit.widget.OverviewState
import com.riyadm.syncpipit.widget.overview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/** Quick Settings: starts a sync, or stops the running one. */
class SyncTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        val container = appContainer ?: return
        scope.launch { container.overview().collect(::show) }
    }

    override fun onStopListening() = scope.coroutineContext.cancelChildren()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        val sync = appContainer?.sync ?: return
        if (sync.state.value.running) sync.cancel() else sync.syncNow()
    }

    private fun show(overview: Overview) {
        val tile = qsTile ?: return
        val running = overview.state == OverviewState.SYNCING
        val stopping = overview.phase == SyncPhase.CANCELLING
        tile.state = when {
            overview.state == OverviewState.NO_PAIRS || stopping -> Tile.STATE_UNAVAILABLE
            running -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.label = getString(if (running) R.string.tile_stop else R.string.tile_sync)
        tile.icon = Icon.createWithResource(this, if (running) R.drawable.ic_stop else R.drawable.ic_sync)
        val status = overview.headline(this)
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = status
        tile.contentDescription = getString(R.string.tile_description, tile.label, status)
        tile.updateTile()
    }

    companion object {
        fun requestUpdate(context: Context) = requestListeningState(context, component(context))
        fun component(context: Context) = ComponentName(context, SyncTileService::class.java)
    }
}
