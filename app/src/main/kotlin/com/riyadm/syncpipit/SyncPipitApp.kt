package com.riyadm.syncpipit

import android.app.Application
import android.content.Intent
import com.riyadm.syncpipit.sync.SyncHost

open class SyncPipitApp : Application(), SyncHost {
    private val real by lazy { RealContainer(this) }

    /** Everything the UI may use. */
    open val container: AppContainer get() = real

    /** Alarms, services and boot always work on the real thing, whatever a debug build shows. */
    override val syncController get() = real.sync

    override fun onCreate() {
        super.onCreate()
        // The sync runtime arms its alarms and folder watches as soon as it exists, also when no screen is opened.
        AppFeatures.start(this, real)
    }

    /** Called with the intent that opens the main screen, before [container] is read. Debug builds use it to pick sample data. */
    open fun onLaunch(intent: Intent) = Unit
}
