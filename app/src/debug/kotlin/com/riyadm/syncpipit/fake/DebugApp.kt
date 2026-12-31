package com.riyadm.syncpipit.fake

import android.content.Intent
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.SyncPipitApp
import com.riyadm.syncpipit.core.model.ThemeMode

/**
 * Lets a debug build start on sample data:
 * `adb shell am start -S -n <package>/com.riyadm.syncpipit.MainActivity --ez fake true`, with `--ez empty true` for a fresh
 * install, `--es scene ok|mobile|syncing|some|many|swipe` for a certain situation and `--es theme light|dark|black`.
 */
class DebugApp : SyncPipitApp() {
    private var fake: FakeContainer? = null
    override val container: AppContainer get() = fake ?: super.container

    override fun onLaunch(intent: Intent) {
        val empty = intent.getBooleanExtra("empty", false)
        if (fake != null || !empty && !intent.getBooleanExtra("fake", false)) return
        val theme = intent.getStringExtra("theme")?.let { ThemeMode.valueOf(it.uppercase()) } ?: ThemeMode.SYSTEM
        fake = FakeContainer(cacheDir, empty, intent.getStringExtra("scene").orEmpty(), theme)
    }
}
