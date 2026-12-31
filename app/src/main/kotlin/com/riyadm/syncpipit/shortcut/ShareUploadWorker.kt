package com.riyadm.syncpipit.shortcut

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.appContainer
import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.contract.remote
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.plan.SyncFilter
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.core.util.ReservedNames
import com.riyadm.syncpipit.nav.Route
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Delivers the files of one [ShareJob]. Existing files are never replaced: a taken name gets a number. */
class ShareUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext.appContainer ?: return Result.failure()
        val job = inputData.getString(JOB)?.let { ShareJob.find(applicationContext, it) } ?: return Result.success()
        val destination = job.destination
        val count = inputData.getInt(COUNT, job.files.size)
        try {
            setForeground(info(destination, count))
        } catch (_: IllegalStateException) {
            // Started again while the app is in the background: works too, just with less priority.
        }
        val error = try {
            deliver(app, job, destination)
            null
        } catch (e: SyncException) {
            e.error
        } catch (e: IOException) {
            SyncError(ErrorKind.LOCAL_NOT_WRITABLE, e.message.orEmpty())
        }
        if (error != null && error.kind.transient && runAttemptCount < MAX_TRIES) return Result.retry()
        val left = job.files.size
        job.delete()
        showResult(destination, count, left)
        return if (left == 0) Result.success() else Result.failure()
    }

    private suspend fun deliver(app: AppContainer, job: ShareJob, destination: ShareDestination) {
        val pair = destination.pairId?.let { app.pairs.get(it) ?: throw SyncException(ErrorKind.LOCAL_FOLDER_MISSING, "Pair removed") }
        val filter = pair?.let { SyncFilter(it, app.settings.current()) }
        val folder = pair?.takeIf { it.method.uploads }?.localRoot?.takeIf { it.startsWith("/") }?.let(::File)?.takeIf(File::isDirectory)
        // Through the device folder where the pair would upload the file anyway: date folders and history then work as usual.
        val (local, direct) = job.files.partition { folder != null && filter?.check(it.name, false) == null }
        if (folder != null && local.isNotEmpty()) {
            local.forEach { putIntoFolder(it, folder) }
            app.sync.syncNow(listOf(pair.id))
        }
        if (direct.isEmpty()) return
        val accountId = pair?.accountId ?: destination.accountId.orEmpty()
        val account = app.accounts.get(accountId) ?: throw SyncException(ErrorKind.SIGN_IN_EXPIRED, "Account removed")
        val root = pair?.remote(account) ?: RemoteRoot(account, destination.folder)
        val taken = existing(app, root)
        direct.forEach { file ->
            val name = uniqueName(file.name) { it.lowercase() in taken }
            app.remote.upload(root, file, name)
            taken += name.lowercase()
            file.delete()
        }
    }

    /** Lower case, because many services treat "A.jpg" and "a.jpg" as the same file. */
    private suspend fun existing(app: AppContainer, root: RemoteRoot): MutableSet<String> = try {
        app.remote.list(root, recursive = false).mapTo(mutableSetOf()) { RelPath.name(it.path).lowercase() }
    } catch (e: SyncException) {
        // The upload creates the folder.
        if (e.error.kind == ErrorKind.REMOTE_FOLDER_MISSING) mutableSetOf() else throw e
    }

    /** Under a name that sync ignores until the file is complete. */
    private fun putIntoFolder(file: File, folder: File) {
        val target = File(folder, uniqueName(file.name) { File(folder, it).exists() })
        val part = File(folder, target.name + ReservedNames.PART_SUFFIX)
        try {
            file.copyTo(part, overwrite = true)
            if (!part.renameTo(target)) throw IOException("Cannot write to ${folder.name}")
        } finally {
            part.delete()
        }
        file.delete()
        MediaScannerConnection.scanFile(applicationContext, arrayOf(target.path), null, null)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val job = inputData.getString(JOB)?.let { ShareJob.find(applicationContext, it) }
        return info(job?.destination ?: ShareDestination(label = ""), inputData.getInt(COUNT, 1))
    }

    private fun info(destination: ShareDestination, count: Int): ForegroundInfo {
        val text = applicationContext.resources.getQuantityString(R.plurals.share_uploading, count, count, destination.label)
        val notification = builder(text).setOngoing(true).setProgress(0, 0, true).build()
        return ForegroundInfo(id.hashCode(), notification, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
    }

    @SuppressLint("MissingPermission")
    private fun showResult(destination: ShareDestination, count: Int, left: Int) {
        val resources = applicationContext.resources
        val done = count - left
        val text = if (left == 0) resources.getQuantityString(R.plurals.share_done, done, done, destination.label)
        else resources.getQuantityString(R.plurals.share_failed, left, left, destination.label)
        val open: PendingIntent = AppLinks.pendingOpen(applicationContext, destination.pairId?.let { Route.PairDetail(it) } ?: Route.Home)
        val manager = NotificationManagerCompat.from(applicationContext)
        if (manager.areNotificationsEnabled()) manager.notify(id.hashCode() + 1, builder(text).setContentIntent(open).setAutoCancel(true).build())
    }

    private fun builder(text: String): NotificationCompat.Builder {
        NotificationManagerCompat.from(applicationContext).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(applicationContext.getString(R.string.share_channel))
                .setDescription(applicationContext.getString(R.string.share_channel_description))
                .build(),
        )
        return NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(com.riyadm.syncpipit.sync.R.drawable.ic_stat_pipit)
            .setContentTitle(text)
    }

    companion object {
        private const val JOB = "job"
        private const val COUNT = "count"
        private const val CHANNEL = "share"
        private const val MAX_TRIES = 5

        fun enqueue(context: Context, job: ShareJob) {
            val request = OneTimeWorkRequestBuilder<ShareUploadWorker>()
                .setInputData(workDataOf(JOB to job.id, COUNT to job.files.size))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (job.destination.pairId == null) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
