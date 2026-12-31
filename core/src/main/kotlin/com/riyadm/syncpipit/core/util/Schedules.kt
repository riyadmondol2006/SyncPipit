package com.riyadm.syncpipit.core.util

import com.riyadm.syncpipit.core.model.Schedule
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

object ScheduleCalculator {
    /**
     * When a pair is due, in epoch ms. A value at or before [now] means it is overdue and should run as soon as conditions
     * allow. Null means never by itself.
     */
    fun next(schedule: Schedule, lastRun: Long?, now: Long, zone: ZoneId): Long? = when (schedule) {
        Schedule.Manual -> null
        is Schedule.Every -> {
            // A clock that was set back must not postpone sync until the old time comes round again.
            val last = lastRun?.takeIf { it <= now }
            if (last == null) now else last + schedule.minutes.coerceAtLeast(1) * 60_000L
        }
        is Schedule.Weekly -> weekly(schedule, minOf(lastRun ?: now, now), zone)
    }

    private fun weekly(schedule: Schedule.Weekly, after: Long, zone: ZoneId): Long? {
        val start = Instant.ofEpochMilli(after).atZone(zone)
        val times = schedule.minutesOfDay.filter { it in 0 until 24 * 60 }.sorted()
        if (times.isEmpty()) return null
        for (offset in 0L..7L) {
            val day = start.toLocalDate().plusDays(offset)
            if (day.dayOfWeek.value !in schedule.days) continue
            for (minute in times) {
                val at = ZonedDateTime.of(day, java.time.LocalTime.of(minute / 60, minute % 60), zone).toInstant().toEpochMilli()
                if (at > after) return at
            }
        }
        return null
    }
}
