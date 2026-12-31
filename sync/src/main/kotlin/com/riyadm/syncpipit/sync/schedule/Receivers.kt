package com.riyadm.syncpipit.sync.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.riyadm.syncpipit.sync.SyncEngine
import com.riyadm.syncpipit.sync.async
import com.riyadm.syncpipit.sync.syncController

/** The time of the next scheduled run has come. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val engine = context.syncController() as? SyncEngine ?: return
        async { engine.tick() }
    }

    companion object {
        /** Exact where the user allows it, otherwise within the system's idea of soon. */
        internal fun arm(context: Context, at: Long?) {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val alarm = PendingIntent.getBroadcast(context, 0, Intent(context, AlarmReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            if (at == null) return alarms.cancel(alarm)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                try {
                    return alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
                } catch (_: SecurityException) {
                    // Withdrawn between the check and the call.
                }
            }
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
        }
    }
}

/** Alarms do not survive a restart, an update or a changed clock. Creating the process already set up the engine again. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val engine = context.syncController() as? SyncEngine ?: return
        async { engine.tick() }
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
