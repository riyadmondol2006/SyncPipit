package com.riyadm.syncpipit.ui.accounts

import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.riyadm.syncpipit.MainActivity
import com.riyadm.syncpipit.R

/**
 * Keeps the process alive while the user signs in in the browser. The engine waits there for the browser's answer; if
 * Android ended the process, the sign-in would lead nowhere.
 */
class ConnectService : Service() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = getString(R.string.connect_notification_title, intent?.getStringExtra(SERVICE).orEmpty())
        val notification = builder(this, title, getString(R.string.connect_notification_text)).setOngoing(true).setSilent(true).build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, ID, notification, type)
        running = this
        if (!wanted) stopSelf()
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ stopSelf() }, LIMIT_MS)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        running = null
        super.onDestroy()
    }

    /** Used on the main thread only. */
    companion object {
        private const val CHANNEL = "connect"
        private const val ID = 0x5551
        private const val SERVICE = "service"
        private const val LIMIT_MS = 15 * 60_000L

        private const val FINISHED_ID = 0x5552
        private var running: ConnectService? = null
        private var wanted = false

        fun start(context: Context, service: String) {
            wanted = true
            val intent = Intent(context, ConnectService::class.java).putExtra(SERVICE, service)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: IllegalStateException) {
                // The user left the app in the same moment. The sign-in usually works without the service, too.
                if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
            }
        }

        /** For browsers that stay in front after the sign-in. */
        @SuppressLint("MissingPermission")
        fun showFinished(context: Context, service: String) {
            val text = builder(context, context.getString(R.string.connect_finished_title, service), context.getString(R.string.connect_finished_text))
            val manager = NotificationManagerCompat.from(context)
            if (manager.areNotificationsEnabled()) manager.notify(FINISHED_ID, text.setAutoCancel(true).build())
        }

        fun clearFinished(context: Context) = NotificationManagerCompat.from(context).cancel(FINISHED_ID)

        private fun builder(context: Context, title: String, text: String): NotificationCompat.Builder {
            NotificationManagerCompat.from(context).createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName(context.getString(R.string.connect_channel))
                    .setDescription(context.getString(R.string.connect_channel_description))
                    .build(),
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(com.riyadm.syncpipit.sync.R.drawable.ic_stat_pipit)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        }

        /** Android ends the app if a service that was just started is stopped before it could show its notification. */
        fun stop() {
            wanted = false
            running?.stopSelf()
        }
    }
}
