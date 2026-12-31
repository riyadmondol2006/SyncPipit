package com.riyadm.syncpipit.sync.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.PairHold
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.sync.Notifier
import com.riyadm.syncpipit.sync.R

/** Channels are public so the updater can post to [CHANNEL_UPDATES]. */
class SyncNotifications(private val context: Context) : Notifier {
    private val manager = NotificationManagerCompat.from(context)
    private val res = context.resources

    /** Names follow the app language, so this runs at every start. */
    fun createChannels() = manager.createNotificationChannelsCompat(
        listOf(
            channel(CHANNEL_SYNCING, R.string.sync_channel_syncing, R.string.sync_channel_syncing_about, NotificationManagerCompat.IMPORTANCE_LOW),
            channel(CHANNEL_WATCHING, R.string.sync_channel_watching, R.string.sync_channel_watching_about, NotificationManagerCompat.IMPORTANCE_MIN),
            channel(CHANNEL_RESULTS, R.string.sync_channel_results, R.string.sync_channel_results_about, NotificationManagerCompat.IMPORTANCE_LOW),
            channel(CHANNEL_PROBLEMS, R.string.sync_channel_problems, R.string.sync_channel_problems_about, NotificationManagerCompat.IMPORTANCE_DEFAULT),
            channel(CHANNEL_UPDATES, R.string.sync_channel_updates, R.string.sync_channel_updates_about, NotificationManagerCompat.IMPORTANCE_LOW),
        ),
    )

    private fun channel(id: String, name: Int, about: Int, importance: Int) =
        NotificationChannelCompat.Builder(id, importance).setName(context.getString(name)).setDescription(context.getString(about)).setShowBadge(id == CHANNEL_PROBLEMS).build()

    // --- Service --------------------------------------------------------------------------------------------------

    internal fun syncing(state: SyncState, pairName: String?): Notification {
        val total = state.filesTotal
        val text = when (state.phase) {
            SyncPhase.IDLE -> context.getString(R.string.sync_phase_starting)
            SyncPhase.WAKING_SERVER -> context.getString(R.string.sync_phase_waking)
            SyncPhase.SCANNING_DEVICE, SyncPhase.SCANNING_REMOTE, SyncPhase.COMPARING -> context.getString(R.string.sync_phase_looking)
            SyncPhase.CANCELLING -> context.getString(R.string.sync_phase_stopping)
            SyncPhase.TRANSFERRING, SyncPhase.CLEANING_UP -> when {
                total == 0 -> context.getString(R.string.sync_phase_looking)
                state.bytesPerSecond > 0 -> res.getQuantityString(R.plurals.sync_progress_speed, total, state.filesDone, total, Formatter.formatShortFileSize(context, state.bytesPerSecond))
                else -> res.getQuantityString(R.plurals.sync_progress, total, state.filesDone, total)
            }
        }
        return builder(CHANNEL_SYNCING, state.pairId)
            .setContentTitle(pairName?.let { context.getString(R.string.sync_syncing_pair, it) } ?: context.getString(R.string.sync_syncing))
            .setContentText(text)
            .setSubText(state.queued.size.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.sync_waiting_pairs, it, it) })
            .apply {
                when {
                    state.bytesTotal > 0 -> setProgress(1000, (state.bytesDone * 1000 / state.bytesTotal).toInt().coerceIn(0, 1000), false)
                    total > 0 -> setProgress(total, state.filesDone, false)
                    else -> setProgress(0, 0, true)
                }
            }
            .addAction(0, context.getString(R.string.sync_action_stop), service(SyncService.ACTION_STOP))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
    }

    internal fun watching(folders: Int): Notification = builder(CHANNEL_WATCHING, null)
        .setContentTitle(if (folders > 0) res.getQuantityString(R.plurals.sync_watching_folders, folders, folders) else context.getString(R.string.sync_waiting_title))
        .setContentText(context.getString(if (folders > 0) R.string.sync_watching_text else R.string.sync_waiting_text))
        .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
        .build()

    // --- Results and problems -------------------------------------------------------------------------------------

    override fun held(pair: FolderPair, hold: PairHold) {
        val text = when (hold.reason) {
            HoldReason.MASS_DELETE -> res.getQuantityString(R.plurals.sync_held_deletes, hold.deletes, hold.deletes)
            HoldReason.SOURCE_EMPTY -> context.getString(R.string.sync_held_empty)
            HoldReason.NOT_REVIEWED -> context.getString(R.string.sync_held_review)
        }
        post(pair.id, ID_HELD, builder(CHANNEL_PROBLEMS, pair.id).setContentTitle(context.getString(R.string.sync_held_title, pair.name)).long(text).build())
    }

    override fun conflicts(pair: FolderPair, count: Int) = post(
        pair.id, ID_CONFLICTS,
        builder(CHANNEL_PROBLEMS, pair.id).setContentTitle(res.getQuantityString(R.plurals.sync_conflicts_title, count, count))
            .long(context.getString(R.string.sync_conflicts_text, pair.name)).build(),
    )

    override fun changed(run: SyncRun) {
        val parts = listOfNotNull(
            run.uploaded.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.sync_uploaded, it, it) },
            run.downloaded.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.sync_downloaded, it, it) },
            (run.deletedLocal + run.deletedRemote).takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.sync_deleted, it, it) },
        )
        post(run.pairId, ID_CHANGED, builder(CHANNEL_RESULTS, run.pairId).setContentTitle(context.getString(R.string.sync_done_title, run.pairName)).long(parts.joinToString(", ")).build())
    }

    override fun failed(run: SyncRun, problem: SyncError?) {
        val title = if (run.result == RunResult.PARTIAL) res.getQuantityString(R.plurals.sync_partial_title, run.failed, run.failed, run.pairName) else context.getString(R.string.sync_failed_title, run.pairName)
        post(run.pairId, ID_FAILED, builder(CHANNEL_PROBLEMS, run.pairId).setContentTitle(title).long(context.getString(explain(problem?.kind))).setOnlyAlertOnce(true).build())
    }

    override fun solved(pairId: String) {
        manager.cancel(pairId, ID_FAILED)
        manager.cancel(pairId, ID_STALE)
        manager.cancel(pairId, ID_HELD)
    }

    override fun stale(pair: FolderPair, days: Int) = post(
        pair.id, ID_STALE,
        builder(CHANNEL_PROBLEMS, pair.id).setContentTitle(context.getString(R.string.sync_stale_title, pair.name))
            .long(res.getQuantityString(R.plurals.sync_stale_text, days, days)).build(),
    )

    private fun explain(kind: ErrorKind?): Int = when (kind) {
        ErrorKind.NO_NETWORK -> R.string.sync_error_no_network
        ErrorKind.HOST_NOT_FOUND, ErrorKind.TIMEOUT -> R.string.sync_error_unreachable
        ErrorKind.SIGN_IN_EXPIRED -> R.string.sync_error_sign_in
        ErrorKind.ACCESS_DENIED -> R.string.sync_error_denied
        ErrorKind.QUOTA_FULL -> R.string.sync_error_quota
        ErrorKind.DEVICE_FULL -> R.string.sync_error_device_full
        ErrorKind.RATE_LIMITED -> R.string.sync_error_rate
        ErrorKind.LOCAL_FOLDER_MISSING -> R.string.sync_error_local_missing
        ErrorKind.REMOTE_FOLDER_MISSING -> R.string.sync_error_remote_missing
        ErrorKind.LOCAL_NOT_WRITABLE -> R.string.sync_error_not_writable
        ErrorKind.STORAGE_PERMISSION -> R.string.sync_error_permission
        ErrorKind.CERTIFICATE, ErrorKind.HOST_KEY -> R.string.sync_error_identity
        ErrorKind.SERVER_ERROR -> R.string.sync_error_server
        else -> R.string.sync_error_other
    }

    // --- Plumbing -------------------------------------------------------------------------------------------------

    private fun builder(channel: String, pairId: String?) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_stat_pipit)
        .setColor(ContextCompat.getColor(context, R.color.sync_notification))
        .setContentIntent(openApp(pairId))
        .setAutoCancel(true)

    private fun NotificationCompat.Builder.long(text: String) = setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))

    private fun openApp(pairId: String?): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        if (pairId != null) intent.putExtra(EXTRA_PAIR_ID, pairId)
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // Extras do not make two intents different, so each pair needs its own request code.
        return PendingIntent.getActivity(context, pairId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun service(action: String) =
        PendingIntent.getService(context, action.hashCode(), Intent(context, SyncService::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    @SuppressLint("MissingPermission") // checked in the first line; lint does not follow it
    private fun post(tag: String, id: Int, notification: Notification) {
        if (!allowed()) return
        manager.notify(tag, id, notification)
    }

    private fun allowed() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val CHANNEL_SYNCING = "syncing"
        const val CHANNEL_WATCHING = "watching"
        const val CHANNEL_RESULTS = "results"
        const val CHANNEL_PROBLEMS = "problems"
        const val CHANNEL_UPDATES = "updates"

        /** Set on the launch intent when a notification about one pair is tapped. */
        const val EXTRA_PAIR_ID = "com.riyadm.syncpipit.PAIR_ID"

        internal const val ID_SYNCING = 1
        internal const val ID_WATCHING = 2
        private const val ID_HELD = 10
        private const val ID_CONFLICTS = 11
        private const val ID_CHANGED = 12
        private const val ID_FAILED = 13
        private const val ID_STALE = 14
    }
}
