package com.riyadm.syncpipit

import android.app.Application
import android.content.Context
import com.riyadm.syncpipit.shortcut.PairShortcuts
import com.riyadm.syncpipit.ui.lock.AppLock
import com.riyadm.syncpipit.update.UpdateManager
import com.riyadm.syncpipit.widget.SurfaceUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** For widgets, tiles, workers and services, which have no composition to read [LocalApp] from. */
val Context.appContainer: AppContainer? get() = (applicationContext as? SyncPipitApp)?.container

/** Outlives screens, so that a change made just before leaving one is still saved. */
val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** Starts what works outside the main screens. Call once from [SyncPipitApp.onCreate], when the container is ready. */
object AppFeatures {
    fun start(app: Application, container: AppContainer) {
        AppLock.start(app, container)
        UpdateManager.get(app).start(container)
        SurfaceUpdater.start(app, container)
        PairShortcuts.start(app, container)
    }
}
