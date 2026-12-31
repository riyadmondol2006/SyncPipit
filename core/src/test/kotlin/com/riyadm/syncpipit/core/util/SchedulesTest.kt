package com.riyadm.syncpipit.core.util

import com.riyadm.syncpipit.core.model.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SchedulesTest {
    private val dhaka = ZoneId.of("Asia/Dhaka")
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun at(text: String, zone: ZoneId = dhaka) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    @Test fun manual() = assertNull(ScheduleCalculator.next(Schedule.Manual, null, 0, dhaka))

    @Test fun `interval counts from the last run`() {
        val now = at("2026-12-31T10:00")
        assertEquals(now, ScheduleCalculator.next(Schedule.Every(60), null, now, dhaka))
        assertEquals(at("2026-12-31T10:30"), ScheduleCalculator.next(Schedule.Every(60), at("2026-12-31T09:30"), now, dhaka))
    }

    @Test fun `a clock set back does not block sync`() {
        val now = at("2026-12-31T10:00")
        assertEquals(now, ScheduleCalculator.next(Schedule.Every(60), at("2027-06-01T00:00"), now, dhaka))
        val weekly = Schedule.Weekly((1..7).toSet(), listOf(11 * 60))
        assertEquals(at("2026-12-31T11:00"), ScheduleCalculator.next(weekly, at("2027-06-01T00:00"), now, dhaka))
    }

    @Test fun `weekly picks the next chosen day and time`() {
        // 2026-12-31 is a Thursday.
        val schedule = Schedule.Weekly(setOf(4, 6), listOf(20 * 60, 8 * 60))
        val now = at("2026-12-31T10:00")
        assertEquals(at("2026-12-31T20:00"), ScheduleCalculator.next(schedule, null, now, dhaka))
        assertEquals(at("2027-01-02T08:00"), ScheduleCalculator.next(schedule, at("2026-12-31T20:00"), at("2026-12-31T20:01"), dhaka))
        assertEquals("one day a week, just missed", at("2027-01-07T08:00"),
            ScheduleCalculator.next(Schedule.Weekly(setOf(4), listOf(8 * 60)), null, now, dhaka))
    }

    @Test fun `a missed slot is overdue`() {
        val schedule = Schedule.Weekly((1..7).toSet(), listOf(3 * 60))
        assertEquals(at("2026-12-31T03:00"), ScheduleCalculator.next(schedule, at("2026-12-30T03:00"), at("2026-12-31T10:00"), dhaka))
    }

    @Test fun `summer time gap still runs once`() {
        val schedule = Schedule.Weekly(setOf(7), listOf(2 * 60 + 30))
        assertEquals(at("2026-03-29T03:30", berlin), ScheduleCalculator.next(schedule, null, at("2026-03-29T00:00", berlin), berlin))
    }

    @Test fun `empty schedules never run`() {
        assertNull(ScheduleCalculator.next(Schedule.Weekly(emptySet(), listOf(60)), null, 0, dhaka))
        assertNull(ScheduleCalculator.next(Schedule.Weekly(setOf(1), emptyList()), null, 0, dhaka))
    }

    @Test fun `date folders`() {
        assertEquals("2026/12/31", DateFolders.format("{yyyy}/{MM}/{dd}", at("2026-12-31T00:30"), dhaka))
        assertEquals("Phone/26-12", DateFolders.format("/Phone/{yy}-{MM}/", at("2026-12-31T00:30"), dhaka))
        assertTrue(DateFolders.isValid("{yyyy}/{MM}"))
        listOf("", "Photos", "{week}", "../{yyyy}", "{yyyy}//{MM}", "{yyyy", "a:{yyyy}").forEach { assertFalse(it, DateFolders.isValid(it)) }
    }
}
