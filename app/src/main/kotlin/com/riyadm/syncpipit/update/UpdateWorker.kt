package com.riyadm.syncpipit.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.riyadm.syncpipit.appContainer
import java.util.concurrent.TimeUnit

/** Looks for a new version once a day. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = applicationContext.appContainer?.settings?.current()?.updates ?: return Result.success()
        if (!settings.autoCheck || System.currentTimeMillis() - settings.lastCheck in 0 until MIN_INTERVAL) return Result.success()
        val result = UpdateManager.get(applicationContext).checkInBackground()
        return if (result is CheckResult.Offline && runAttemptCount < 3) Result.retry() else Result.success()
    }

    companion object {
        private const val NAME = "update-check"
        private const val MIN_INTERVAL = 20 * 3_600_000L

        fun schedule(context: Context, enabled: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!enabled) {
                work.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS, 6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
