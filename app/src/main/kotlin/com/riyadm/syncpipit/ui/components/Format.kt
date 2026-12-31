package com.riyadm.syncpipit.ui.components

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.riyadm.syncpipit.R
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.delay

/** Powers of 1000, the way Android's own storage screens count. */
enum class SizeUnit(@StringRes val text: Int) {
    BYTE(R.string.fmt_bytes), KB(R.string.fmt_kb), MB(R.string.fmt_mb), GB(R.string.fmt_gb), TB(R.string.fmt_tb), PB(R.string.fmt_pb),
}

data class SizeParts(val number: String, val unit: SizeUnit)

fun sizeParts(bytes: Long, locale: Locale): SizeParts {
    var value = bytes.coerceAtLeast(0).toDouble()
    var unit = 0
    // 999.5 would round up to "1000", which belongs to the next unit.
    while (value >= 999.5 && unit < SizeUnit.entries.lastIndex) {
        value /= 1000
        unit++
    }
    val number = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = if (value < 99.95) 1 else 0 }.format(value)
    return SizeParts(number, SizeUnit.entries[unit])
}

sealed interface Ago {
    data object Now : Ago
    data class Minutes(val count: Int) : Ago
    data class Hours(val count: Int) : Ago
    data class Days(val count: Int) : Ago

    /** Too far away for a distance to mean anything. */
    data object Date : Ago
}

internal fun roundingFor(ms: Long): Long = when {
    ms < 3_600_000L -> 0
    ms < 23 * 3_600_000L -> 1_800_000L
    ms in 86_400_000L until 6 * 86_400_000L -> 43_200_000L
    else -> 0
}

/** Distance between two moments, ignoring direction. */
fun distance(from: Long, to: Long): Ago {
    val minutes = kotlin.math.abs(to - from) / 60_000
    return when {
        minutes < 1 -> Ago.Now
        minutes < 60 -> Ago.Minutes(minutes.toInt())
        minutes < 24 * 60 -> Ago.Hours((minutes / 60).toInt())
        minutes < 7 * 24 * 60 -> Ago.Days((minutes / (24 * 60)).toInt())
        else -> Ago.Date
    }
}

/** The two largest non-zero units, e.g. 1 h 12 min. */
data class DurationParts(val days: Long, val hours: Long, val minutes: Long, val seconds: Long) {
    companion object {
        fun of(ms: Long): DurationParts {
            val total = (ms.coerceAtLeast(0) + 500) / 1000
            return DurationParts(total / 86_400, total / 3_600 % 24, total / 60 % 60, total % 60)
        }
    }
}

/** Milliseconds until the transfer is done, or null while the speed says nothing yet. */
fun timeLeft(bytesDone: Long, bytesTotal: Long, bytesPerSecond: Long): Long? {
    if (bytesPerSecond <= 0 || bytesTotal <= 0) return null
    return (bytesTotal - bytesDone).coerceAtLeast(0) * 1000 / bytesPerSecond
}

/** Turns numbers and times into text for the current language, region and 12/24-hour setting. */
class Formats(private val res: Resources, private val locale: Locale, use24Hour: Boolean, private val zone: ZoneId = ZoneId.systemDefault()) {
    /** The digits of the language, as in every other number on the screen; java.time uses 0-9 unless told otherwise. */
    private val digits = DecimalStyle.of(locale)
    private val clock = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (use24Hour) "Hm" else "hm"), locale).withDecimalStyle(digits)
    private val clockSeconds =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (use24Hour) "Hms" else "hms"), locale).withDecimalStyle(digits)
    private val dayMonth = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale).withDecimalStyle(digits)
    private val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).withDecimalStyle(digits)
    private val number = NumberFormat.getIntegerInstance(locale)
    private val percent = NumberFormat.getPercentInstance(locale)

    fun count(value: Int): String = number.format(value)
    fun percent(fraction: Float): String = percent.format(fraction.coerceIn(0f, 1f))
    fun plural(@PluralsRes id: Int, count: Int): String = res.getQuantityString(id, count, count)

    fun size(bytes: Long): String = sizeParts(bytes, locale).let { res.getString(it.unit.text, it.number) }
    fun speed(bytesPerSecond: Long): String = res.getString(R.string.fmt_per_second, size(bytesPerSecond))

    /** Limits are set in binary steps; 20 MiB reads as "20 MB", not "21 MB". */
    fun limit(bytes: Long): String {
        val mib = bytes / (1024 * 1024)
        return if (mib >= 1024 && mib % 1024 == 0L) res.getString(R.string.fmt_gb, number.format(mib / 1024)) else res.getString(R.string.fmt_mb, number.format(mib))
    }

    fun ago(time: Long, now: Long): String = when (val d = distance(time, now)) {
        Ago.Now -> res.getString(R.string.fmt_just_now)
        is Ago.Minutes -> plural(R.plurals.fmt_minutes_ago, d.count)
        is Ago.Hours -> plural(R.plurals.fmt_hours_ago, d.count)
        is Ago.Days -> plural(R.plurals.fmt_days_ago, d.count)
        Ago.Date -> date(time)
    }

    /** Rounded to the nearest hour or day: "in 1 hour" for 1 h 59 min would be misleading. */
    fun until(time: Long, now: Long): String = when (val d = distance(now, time + roundingFor(time - now))) {
        Ago.Now -> res.getString(R.string.fmt_in_a_moment)
        is Ago.Minutes -> plural(R.plurals.fmt_in_minutes, d.count)
        is Ago.Hours -> plural(R.plurals.fmt_in_hours, d.count)
        is Ago.Days -> plural(R.plurals.fmt_in_days, d.count)
        Ago.Date -> date(time)
    }

    fun duration(ms: Long): String {
        val d = DurationParts.of(ms)
        return when {
            d.days > 0 -> pair(R.string.fmt_days_short, d.days, R.string.fmt_hours_short, d.hours)
            d.hours > 0 -> pair(R.string.fmt_hours_short, d.hours, R.string.fmt_minutes_short, d.minutes)
            d.minutes > 0 -> pair(R.string.fmt_minutes_short, d.minutes, R.string.fmt_seconds_short, d.seconds)
            else -> res.getString(R.string.fmt_seconds_short, number.format(d.seconds))
        }
    }

    /** Seconds in a countdown only add noise. */
    fun remaining(ms: Long): String =
        if (ms < 60_000) res.getString(R.string.fmt_under_a_minute_left) else res.getString(R.string.fmt_about_left, duration((ms + 59_999) / 60_000 * 60_000))

    private fun pair(@StringRes large: Int, a: Long, @StringRes small: Int, b: Long): String {
        val first = res.getString(large, number.format(a))
        return if (b == 0L) first else res.getString(R.string.fmt_two_units, first, res.getString(small, number.format(b)))
    }

    fun clock(time: Long): String = clock.format(at(time))
    fun clockSeconds(time: Long): String = clockSeconds.format(at(time))
    fun minuteOfDay(minutes: Int): String = clock.format(LocalTime.of(minutes / 60 % 24, minutes % 60))
    fun date(time: Long): String = date.format(at(time))
    fun dateTime(time: Long): String = res.getString(R.string.fmt_date_time, date(time), clock(time))
    fun dayOf(time: Long): LocalDate = at(time).toLocalDate()

    fun day(day: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(day, today)) {
        0L -> res.getString(R.string.fmt_today)
        1L -> res.getString(R.string.fmt_yesterday)
        in 2..300 -> dayMonth.format(day)
        else -> date.format(day)
    }

    private fun at(time: Long) = Instant.ofEpochMilli(time).atZone(zone)
}

@Composable
fun rememberFormats(): Formats {
    val resources = LocalResources.current
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val use24Hour = DateFormat.is24HourFormat(context)
    return remember(resources, locale, use24Hour) { Formats(resources, locale, use24Hour) }
}

/** The current time, refreshed while the screen is visible so "3 min ago" stays true. */
@Composable
fun rememberNow(everyMs: Long = 15_000): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(System.currentTimeMillis(), lifecycle, everyMs) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(everyMs)
            }
        }
    }
}
