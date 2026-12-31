package com.riyadm.syncpipit.sync.schedule

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.sync.SyncEngine
import com.riyadm.syncpipit.sync.service.SyncService
import com.riyadm.syncpipit.sync.syncController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * The safety net: wakes the engine when alarms are late, when awaited conditions are met, and when the media store
 * reports new files. If the service may not start, the run happens inside the job for as long as the system allows.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val engine = applicationContext.syncController() as? SyncEngine ?: return Result.success()
        try {
            engine.tick()
            if (tags.contains(MEDIA)) engine.reconcile()
            // With the service there, waiting here would only use up the job quota.
            if (!SyncService.alive) engine.busy.first { it == 0 }
        } catch (e: CancellationException) {
            if (!SyncService.alive) engine.suspendRun()
            throw e
        } finally {
            if (tags.contains(MEDIA)) watchMedia(applicationContext, again = true)
        }
        return Result.success()
    }

    companion object {
        private const val CHECK = "syncpipit.check"
        private const val RUN = "syncpipit.run"
        private const val WAIT = "syncpipit.wait"
        private const val MEDIA = "syncpipit.media"
        private const val WAIT_AGAIN_MINUTES = 10L

        internal fun checkRegularly(context: Context) = WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            CHECK, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS).build(),
        )

        /** Only needed from Android 12 on; before that the service can always start. */
        internal fun runSoon(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
            WorkManager.getInstance(context).enqueueUniqueWork(RUN, ExistingWorkPolicy.KEEP, request)
        }

        internal fun waitFor(context: Context, blockers: Set<Blocker>) {
            val manager = WorkManager.getInstance(context)
            if (blockers.isEmpty()) {
                manager.cancelUniqueWork(WAIT)
                return
            }
            val network = when {
                Blocker.WAITING_FOR_WIFI in blockers || Blocker.METERED_WIFI in blockers || Blocker.ACCOUNT_WIFI_ONLY in blockers -> NetworkType.UNMETERED
                Blocker.ROAMING in blockers -> NetworkType.NOT_ROAMING
                else -> NetworkType.CONNECTED
            }
            val constraints = Constraints.Builder().setRequiredNetworkType(network).setRequiresCharging(Blocker.NOT_CHARGING in blockers).build()
            // The system's idea of "met" is coarser than ours. The delay keeps that from becoming a loop.
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(constraints).setInitialDelay(WAIT_AGAIN_MINUTES, TimeUnit.MINUTES).build()
            manager.enqueueUniqueWork(WAIT, ExistingWorkPolicy.REPLACE, request)
        }

        /** Runs once when photos or videos change, so it has to be set up again every time. */
        internal fun watchMedia(context: Context, again: Boolean = false) {
            val constraints = Constraints.Builder()
                .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
                .setTriggerContentUpdateDelay(5, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(1, TimeUnit.MINUTES)
                .build()
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(constraints).addTag(MEDIA).build()
            WorkManager.getInstance(context).enqueueUniqueWork(MEDIA, if (again) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP, request)
        }

        internal fun stopWatchingMedia(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(MEDIA)
        }
    }
}
