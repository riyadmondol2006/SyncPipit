package com.riyadm.syncpipit.ui

import com.riyadm.syncpipit.ui.components.Ago
import com.riyadm.syncpipit.ui.components.DurationParts
import com.riyadm.syncpipit.ui.components.SizeParts
import com.riyadm.syncpipit.ui.components.SizeUnit
import com.riyadm.syncpipit.ui.components.distance
import com.riyadm.syncpipit.ui.components.sizeParts
import com.riyadm.syncpipit.ui.components.timeLeft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class FormatTest {
    private fun size(bytes: Long, locale: Locale = Locale.US) = sizeParts(bytes, locale)

    @Test fun `sizes use the largest unit that keeps the number at one or more`() {
        assertEquals(SizeParts("0", SizeUnit.BYTE), size(0))
        assertEquals(SizeParts("999", SizeUnit.BYTE), size(999))
        assertEquals(SizeParts("1", SizeUnit.KB), size(1000))
        assertEquals(SizeParts("1.2", SizeUnit.KB), size(1_234))
        assertEquals(SizeParts("48.2", SizeUnit.MB), size(48_200_000))
        assertEquals(SizeParts("482", SizeUnit.MB), size(482_300_000))
        assertEquals(SizeParts("4", SizeUnit.TB), size(4_000_000_000_000))
    }

    @Test fun `rounding never shows a thousand of a unit`() {
        assertEquals(SizeParts("999", SizeUnit.KB), size(999_400))
        assertEquals(SizeParts("1", SizeUnit.MB), size(999_500))
        assertEquals(SizeParts("1", SizeUnit.GB), size(999_999_999))
        assertEquals(SizeParts("100", SizeUnit.MB), size(99_960_000))
    }

    @Test fun `extreme and invalid sizes stay readable`() {
        assertEquals(SizeParts("0", SizeUnit.BYTE), size(-1))
        assertEquals(SizeUnit.PB, size(Long.MAX_VALUE).unit)
        assertEquals("9,223", size(Long.MAX_VALUE).number)
    }

    @Test fun `numbers follow the language`() {
        assertEquals("1,2", size(1_234, Locale.GERMANY).number)
        assertEquals("1,2", size(1_234, Locale.FRANCE).number)
    }

    @Test fun `distance ignores direction and switches unit at the boundary`() {
        val now = 1_800_000_000_000
        val minute = 60_000L
        assertEquals(Ago.Now, distance(now - minute + 1, now))
        assertEquals(Ago.Minutes(1), distance(now - minute, now))
        assertEquals(Ago.Minutes(1), distance(now, now + minute))
        assertEquals(Ago.Minutes(59), distance(now - 60 * minute + 1, now))
        assertEquals(Ago.Hours(1), distance(now - 60 * minute, now))
        assertEquals(Ago.Hours(23), distance(now - 24 * 60 * minute + 1, now))
        assertEquals(Ago.Days(1), distance(now - 24 * 60 * minute, now))
        assertEquals(Ago.Days(6), distance(now - 7 * 24 * 60 * minute + 1, now))
        assertEquals(Ago.Date, distance(now - 7 * 24 * 60 * minute, now))
    }

    @Test fun `durations round to whole seconds`() {
        assertEquals(DurationParts(0, 0, 0, 0), DurationParts.of(499))
        assertEquals(DurationParts(0, 0, 0, 1), DurationParts.of(500))
        assertEquals(DurationParts(0, 0, 3, 20), DurationParts.of(200_000))
        assertEquals(DurationParts(0, 1, 0, 0), DurationParts.of(3_599_600))
        assertEquals(DurationParts(2, 3, 4, 5), DurationParts.of(((2L * 24 + 3) * 3600 + 4 * 60 + 5) * 1000))
        assertEquals(DurationParts(0, 0, 0, 0), DurationParts.of(-5))
    }

    @Test fun `time left needs a speed and never goes negative`() {
        assertNull(timeLeft(0, 100, 0))
        assertNull(timeLeft(0, 0, 10))
        assertEquals(9_000L, timeLeft(10, 100, 10))
        assertEquals(0L, timeLeft(150, 100, 10))
    }
}
