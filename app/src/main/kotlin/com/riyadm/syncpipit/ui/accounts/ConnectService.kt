package com.riyadm.syncpipit.ui.accounts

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
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(R.string.connect_channel))
                .setDescription(getString(R.string.connect_channel_description))
                .build(),
        )
        val back = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(com.riyadm.syncpipit.sync.R.drawable.ic_stat_pipit)
            .setContentTitle(getString(R.string.connect_notification_title, intent?.getStringExtra(SERVICE).orEmpty()))
            .setContentText(getString(R.string.connect_notification_text))
            .setContentIntent(back)
            .setOngoing(true)
            .build()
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

        /** Android ends the app if a service that was just started is stopped before it could show its notification. */
        fun stop() {
            wanted = false
            running?.stopSelf()
        }
    }
}
