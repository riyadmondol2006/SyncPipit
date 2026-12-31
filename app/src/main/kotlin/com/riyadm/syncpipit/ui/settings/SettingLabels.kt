package com.riyadm.syncpipit.ui.settings

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.NetworkChoice
import com.riyadm.syncpipit.core.model.Schedule
import com.riyadm.syncpipit.core.model.SyncOptions
import com.riyadm.syncpipit.core.model.ThemeMode
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Calendar
import java.util.Locale

const val MB = 1024L * 1024

@Composable
fun locale(): Locale = LocalConfiguration.current.locales[0]

@Composable
fun sizeText(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/** Size limits count in units of 1024, and are shown as the round number the user picked. */
@Composable
fun sizeLimitText(bytes: Long): String = when {
    bytes <= 0 -> stringResource(R.string.limit_none)
    bytes % (1024 * MB) == 0L -> stringResource(R.string.size_gb, (bytes / (1024 * MB)).toInt())
    else -> stringResource(R.string.size_mb, (bytes / MB).toInt())
}

@Composable
fun bandwidthText(kib: Long): String = when {
    kib <= 0 -> stringResource(R.string.limit_unlimited)
    kib % 1024 == 0L -> stringResource(R.string.speed_mb, (kib / 1024).toInt())
    else -> stringResource(R.string.speed_kb, kib.toInt())
}

@Composable
fun intervalText(minutes: Int): String = when {
    minutes % 60 == 0 -> pluralStringResource(R.plurals.every_hours, minutes / 60, minutes / 60)
    else -> pluralStringResource(R.plurals.every_minutes, minutes, minutes)
}

@Composable
fun scheduleText(schedule: Schedule): String = when (schedule) {
    Schedule.Manual -> stringResource(R.string.schedule_manual)
    is Schedule.Every -> intervalText(schedule.minutes)
    is Schedule.Weekly -> {
        val context = LocalContext.current
        val times = schedule.minutesOfDay.sorted()
        val shown = times.take(3).joinToString { timeText(context, it) } + if (times.size > 3) " +${times.size - 3}" else ""
        if (times.isEmpty() || schedule.days.isEmpty()) stringResource(R.string.schedule_no_time)
        else stringResource(R.string.schedule_days_at, daysText(schedule.days, locale()), shown)
    }
}

@Composable
private fun daysText(days: Set<Int>, locale: Locale): String =
    if (days.size == 7) stringResource(R.string.schedule_every_day)
    else weekDays(locale).filter { it.value in days }.joinToString { it.getDisplayName(TextStyle.SHORT, locale) }

/** Starts on the day the user's region starts its week with. */
fun weekDays(locale: Locale): List<DayOfWeek> {
    val first = WeekFields.of(locale).firstDayOfWeek
    return List(7) { first.plus(it.toLong()) }
}

fun timeText(context: Context, minuteOfDay: Int): String {
    val time = LocalTime.of(minuteOfDay / 60 % 24, minuteOfDay % 60)
    val calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, time.hour)
        set(Calendar.MINUTE, time.minute)
    }
    return DateFormat.getTimeFormat(context).format(calendar.time)
}

/** "Today, 14:30", "Tomorrow, 02:00", "Sat, 9 Jan, 02:00". */
@Composable
fun dayAndTime(time: Long): String {
    val context = LocalContext.current
    val clock = DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_TIME)
    return when {
        DateUtils.isToday(time) -> stringResource(R.string.today_at, clock)
        DateUtils.isToday(time - DateUtils.DAY_IN_MILLIS) -> stringResource(R.string.tomorrow_at, clock)
        DateUtils.isToday(time + DateUtils.DAY_IN_MILLIS) -> stringResource(R.string.yesterday_at, clock)
        else -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_SHOW_TIME)
    }
}

@Composable
fun networkText(options: SyncOptions): String =
    stringResource(if (options.network == NetworkChoice.WIFI_ONLY) R.string.network_wifi_only else R.string.network_any)

@Composable
fun themeText(mode: ThemeMode): String = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
        ThemeMode.BLACK -> R.string.theme_black
    },
)

@Composable
fun daysText(days: Int): String = pluralStringResource(R.plurals.days, days, days)
