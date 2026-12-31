package com.riyadm.syncpipit.sync

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.sync.device.ConditionMonitor
import com.riyadm.syncpipit.sync.fs.StorageAccess
import com.riyadm.syncpipit.sync.schedule.AlarmReceiver
import com.riyadm.syncpipit.sync.schedule.SyncWorker
import com.riyadm.syncpipit.sync.service.SyncNotifications
import com.riyadm.syncpipit.sync.service.SyncService
import com.riyadm.syncpipit.sync.watch.FolderWatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

internal class AndroidPlatform(
    private val context: Context,
    private val scope: CoroutineScope,
    private val monitor: ConditionMonitor,
    override val notifier: SyncNotifications,
) : Platform {
    lateinit var engine: SyncEngine
    private val watcher = FolderWatcher(scope, { pair, paths -> engine.filesChanged(pair, paths) }, { compare.tryEmit(Unit) })
    private var watchedPairs = 0
    private val compare = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var mediaObserver: ContentObserver? = null
    private var alarm: Long? = null
    private var waiting = emptySet<Blocker>()

    override val conditions get() = monitor.conditions
    override fun refreshConditions() = monitor.refresh()
    override suspend fun awaitNetworkAccess() = monitor.awaitNetworkAccess()

    fun start() {
        notifier.createChannels()
        // Before the engine starts: it must not take "not known yet" for "offline".
        monitor.start()
        scope.launch { SyncWorker.checkRegularly(context) }
        scope.launch {
            // Media changes come in bursts; compare once they pause.
            compare.collectLatest {
                delay(MEDIA_PAUSE_MS)
                engine.reconcile()
            }
        }
        scope.launch {
            while (true) {
                delay(COMPARE_EVERY_MS)
                if (watchedPairs > 0) compare.tryEmit(Unit)
            }
        }
    }

    /** Watching alone is not worth a job: the media trigger and the hourly check cover it until the service may start. */
    override fun keepAlive() = SyncService.start(context, orInJob = engine.busy.value > 0)

    override fun armAlarm(at: Long?) {
        if (at == alarm && at != null && at > System.currentTimeMillis()) return
        alarm = at
        AlarmReceiver.arm(context, at)
    }

    override fun waitFor(blockers: Set<Blocker>) {
        if (blockers == waiting) return
        waiting = blockers.toSet()
        SyncWorker.waitFor(context, blockers)
    }

    override fun watch(pairs: List<FolderPair>, settings: AppSettings) {
        watcher.watch(pairs, settings)
        val before = watchedPairs
        watchedPairs = pairs.size
        if (pairs.isEmpty()) {
            mediaObserver?.let(context.contentResolver::unregisterContentObserver)
            mediaObserver = null
            if (before > 0) SyncWorker.stopWatchingMedia(context)
        } else if (mediaObserver == null) {
            // Apps can save through the media store without the folder observers noticing.
            mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    compare.tryEmit(Unit)
                }
            }.also { context.contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, it) }
            SyncWorker.watchMedia(context)
            // What arrived while nobody was watching.
            compare.tryEmit(Unit)
        }
    }

    override fun automationChanged(enabled: Boolean) = context.packageManager.setComponentEnabledSetting(
        ComponentName(context, AutomationReceiver::class.java),
        if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP,
    )

    override fun announce(run: SyncRun) = context.sendBroadcast(AutomationReceiver.finished(run))

    override fun warn(what: String, error: Exception) {
        Log.w("SyncEngine", what, error)
    }

    override fun sharedStorage(): File {
        if (!StorageAccess.granted(context)) throw SyncException(ErrorKind.STORAGE_PERMISSION, "All files access is off")
        return Environment.getExternalStorageDirectory()
    }

    private companion object {
        const val MEDIA_PAUSE_MS = 5_000L
        const val COMPARE_EVERY_MS = 15 * 60_000L
    }
}
