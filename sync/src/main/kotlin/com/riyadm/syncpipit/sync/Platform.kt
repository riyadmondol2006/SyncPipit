package com.riyadm.syncpipit.sync

import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.contract.DeviceConditions
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.PairHold
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncRun
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** What the engine asks of Android. The engine itself stays free of it, so its decisions can be tested on a computer. */
internal interface Platform {
    val conditions: StateFlow<DeviceConditions>
    fun refreshConditions()

    /** Waits until the system lets this process use the network. Right after waking in the background it may not. */
    suspend fun awaitNetworkAccess()

    /** Makes the system keep the process while the engine is busy or watching: a service, or a job where a service may not start. */
    fun keepAlive()

    /** Wakes the app at [at], replacing an earlier alarm. Null removes it. */
    fun armAlarm(at: Long?)

    /** Wakes the app when these may have gone away, even if the process is gone by then. An empty set stops waiting. */
    fun waitFor(blockers: Set<Blocker>)

    /** Reports changed files of these pairs through [SyncEngine.filesChanged]. Replaces the previous list. */
    fun watch(pairs: List<FolderPair>, settings: AppSettings)
    fun automationChanged(enabled: Boolean)
    fun announce(run: SyncRun)

    /** For the system log: something failed that has no place in the activity list. */
    fun warn(what: String, error: Exception)
    val notifier: Notifier

    /** Root of the shared storage, or an exception when the app may not write there. */
    fun sharedStorage(): File
}

internal interface Notifier {
    fun held(pair: FolderPair, hold: PairHold)
    fun conflicts(pair: FolderPair, count: Int)
    fun changed(run: SyncRun)
    fun failed(run: SyncRun, problem: SyncError?)

    /** The pair works again. */
    fun solved(pairId: String)
    fun stale(pair: FolderPair, days: Int)
}
