package com.riyadm.syncpipit

import android.app.Application
import android.content.Intent

open class SyncPipitApp : Application() {
    /** Everything the UI may use. */
    open val container: AppContainer
        get() = error("The engine, data and sync modules are not wired up yet. Debug builds can start with --ez fake true.")

    /** Called with the intent that opens the main screen, before [container] is read. Debug builds use it to pick sample data. */
    open fun onLaunch(intent: Intent) = Unit
}
