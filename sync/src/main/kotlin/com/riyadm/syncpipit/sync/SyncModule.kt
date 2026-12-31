package com.riyadm.syncpipit.sync

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.provider.Settings
import com.riyadm.syncpipit.core.contract.AccountRepository
import com.riyadm.syncpipit.core.contract.ActivityRepository
import com.riyadm.syncpipit.core.contract.BaselineRepository
import com.riyadm.syncpipit.core.contract.ConflictRepository
import com.riyadm.syncpipit.core.contract.PairRepository
import com.riyadm.syncpipit.core.contract.RemoteStorage
import com.riyadm.syncpipit.core.contract.SettingsRepository
import com.riyadm.syncpipit.core.contract.SyncController
import com.riyadm.syncpipit.core.contract.TrashRepository
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.sync.device.CaptureTime
import com.riyadm.syncpipit.sync.device.ConditionMonitor
import com.riyadm.syncpipit.sync.device.WakeOnLan
import com.riyadm.syncpipit.sync.fs.StorageAccess
import com.riyadm.syncpipit.sync.run.PairRunner
import com.riyadm.syncpipit.sync.run.RunnerDeps
import com.riyadm.syncpipit.sync.schedule.Ledger
import com.riyadm.syncpipit.sync.schedule.RunPlanner
import com.riyadm.syncpipit.sync.service.SyncNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.time.ZoneId

object SyncModule {
    /**
     * Creates and starts the engine. Call once, in Application.onCreate, and return the result from [SyncHost].
     *
     * [provider] tells which services keep deleted files and old versions themselves. Without it, or for an unknown id,
     * the app's own trash is used everywhere.
     */
    fun create(
        context: Context,
        accounts: AccountRepository,
        pairs: PairRepository,
        baseline: BaselineRepository,
        activity: ActivityRepository,
        conflicts: ConflictRepository,
        trash: TrashRepository,
        settings: SettingsRepository,
        remote: RemoteStorage,
        provider: (String) -> ProviderSpec? = { null },
    ): SyncController {
        val app = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runner = PairRunner(
            RunnerDeps(
                remote, pairs, baseline, activity, conflicts, trash,
                openFs = { StorageAccess.open(app, it) },
                provider = provider,
                wake = { WakeOnLan.send(it.macAddress, it.broadcastAddress, it.port) },
                captureTime = CaptureTime::read,
                mediaChanged = { files -> MediaScannerConnection.scanFile(app, files.map { it.path }.toTypedArray(), null, null) },
                deviceName = { Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL },
            ),
        )
        val platform = AndroidPlatform(app, scope, ConditionMonitor(app), SyncNotifications(app))
        val ledger = Ledger(app.getSharedPreferences("sync", Context.MODE_PRIVATE))
        val logs = LogExporter(File(app.filesDir, "logs"), File(app.cacheDir, "logs"), { describe(app) })
        val engine = SyncEngine(
            accounts, pairs, activity, conflicts, trash, settings, remote, runner, ledger,
            RunPlanner(ledger, System::currentTimeMillis, ZoneId::systemDefault), platform, logs, scope,
        )
        platform.engine = engine
        platform.start()
        engine.start()
        return engine
    }

    private fun describe(context: Context): String {
        val app = context.packageManager.getPackageInfo(context.packageName, 0)
        return "${context.packageName} ${app.versionName}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.firstOrNull()}"
    }
}
