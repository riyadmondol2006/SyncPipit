package com.riyadm.syncpipit.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.shortcut.AppLinks

internal class UpdateNotifier(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    fun showAvailable(version: AppVersion) {
        val skip = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, SkipUpdateReceiver::class.java).putExtra(SkipUpdateReceiver.VERSION, version.toString()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        show(
            builder(context.getString(R.string.update_notification_title, version.toString()), context.getString(R.string.update_notification_text))
                .setContentIntent(AppLinks.pendingOpen(context, Route.Updates))
                .addAction(0, context.getString(R.string.update_skip), skip),
        )
    }

    fun showReady(open: PendingIntent) = show(
        builder(context.getString(R.string.update_ready_title), context.getString(R.string.update_ready_text)).setContentIntent(open),
    )

    fun cancel() = manager.cancel(ID)

    private fun builder(title: String, text: String) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_update)
        .setContentTitle(title)
        .setContentText(text)
        .setAutoCancel(true)

    @SuppressLint("MissingPermission")
    private fun show(notification: NotificationCompat.Builder) {
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.update_channel))
                .setDescription(context.getString(R.string.update_channel_description))
                .build(),
        )
        if (manager.areNotificationsEnabled()) manager.notify(ID, notification.build())
    }

    private companion object {
        const val CHANNEL = "updates"
        const val ID = 0x5550
    }
}

class SkipUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(VERSION)?.let(AppVersion::parse)?.let(UpdateManager.get(context)::skip)
    }

    companion object {
        const val VERSION = "version"
    }
}
