package com.riyadm.syncpipit.sync.service

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.sync.SyncEngine
import com.riyadm.syncpipit.sync.schedule.SyncWorker
import com.riyadm.syncpipit.sync.syncController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the process alive and tells the user why: while pairs sync, and while folders are watched or a pair waits for a
 * network or a charger. The work itself is the engine's; this service only follows its state.
 */
class SyncService : LifecycleService() {
    private lateinit var notifications: SyncNotifications
    private var engine: SyncEngine? = null
    private var follower: Job? = null
    private var lastStart = 0
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "syncpipit:sync").apply { setReferenceCounted(false) }
    }

    @Suppress("DEPRECATION") // its replacement works only while the screen is on
    private val wifiLock by lazy {
        applicationContext.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "syncpipit:sync").apply { setReferenceCounted(false) }
    }

    override fun onCreate() {
        super.onCreate()
        notifications = SyncNotifications(this)
        engine = syncController() as? SyncEngine
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lastStart = startId
        val engine = engine
        if (!show(engine) || engine == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        alive = true
        if (intent?.action == ACTION_STOP) engine.cancel()
        if (follower == null) {
            follower = lifecycleScope.launch { follow(engine) }
            lifecycleScope.launch { holdLocks(engine) }
        } else if (isIdle(engine)) {
            leave(engine)
        }
        return START_STICKY
    }

    /** Every start must be followed by this within seconds. False when the system does not allow it from the background. */
    private fun show(engine: SyncEngine?): Boolean {
        val syncing = engine == null || engine.busy.value > 0 || !engine.watching.value
        val state = engine?.state?.value
        val notification = if (syncing) {
            notifications.syncing(state ?: SyncState(), state?.pairId?.let { engine.pairName(it) })
        } else {
            notifications.watching(engine.watchedFolders)
        }
        val id = if (syncing) SyncNotifications.ID_SYNCING else SyncNotifications.ID_WATCHING
        return try {
            ServiceCompat.startForeground(this, id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            true
        } catch (e: IllegalStateException) { // ForegroundServiceStartNotAllowedException, which older versions do not have
            Log.w(TAG, "Not allowed to run in the foreground now", e)
            SyncWorker.runSoon(this)
            false
        }
    }

    private suspend fun follow(engine: SyncEngine) {
        combine(engine.state, engine.busy, engine.watching) { _, _, _ -> }.conflate().collect {
            if (isIdle(engine)) leave(engine) else show(engine)
            delay(UPDATE_EVERY_MS)
        }
    }

    private fun isIdle(engine: SyncEngine) = engine.busy.value == 0 && !engine.watching.value

    /** Work that arrives now either sees [alive] false and starts the service again, or is seen by the second look here. */
    private fun leave(engine: SyncEngine) {
        alive = false
        if (!isIdle(engine) || !stopSelfResult(lastStart)) alive = true
    }

    /** Only while a run is going on; watching needs neither. */
    private suspend fun holdLocks(engine: SyncEngine) {
        engine.state.map { it.running }.distinctUntilChanged().collectLatest { running ->
            if (!running) return@collectLatest release()
            wifiLock.acquire()
            while (true) {
                // Renewed in steps, so that a run that hangs cannot keep the device awake for ever after a crash.
                wakeLock.acquire(2 * RENEW_LOCK_MS)
                delay(RENEW_LOCK_MS)
            }
        }
    }

    private fun release() {
        if (wakeLock.isHeld) wakeLock.release()
        if (wifiLock.isHeld) wifiLock.release()
    }

    override fun onDestroy() {
        alive = false
        release()
        super.onDestroy()
        // Stopped by the system in the middle of a run: a job takes over, if it is allowed to run.
        if (engine?.let { !isIdle(it) } == true) SyncWorker.runSoon(this)
    }

    companion object {
        internal const val ACTION_STOP = "com.riyadm.syncpipit.sync.STOP"
        private const val TAG = "SyncService"
        private const val UPDATE_EVERY_MS = 1_000L
        private const val RENEW_LOCK_MS = 5 * 60_000L

        @Volatile
        internal var alive = false
            private set

        /** Android 12 and later refuse this from the background, unless battery optimisation is off for the app or an exact alarm just fired. */
        internal fun start(context: Context, orInJob: Boolean) {
            if (alive) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, SyncService::class.java))
            } catch (e: IllegalStateException) {
                Log.i(TAG, "The service may not start now: ${e.message}")
                if (orInJob) SyncWorker.runSoon(context)
            }
        }
    }
}
