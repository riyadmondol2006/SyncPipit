package com.riyadm.syncpipit.ui.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class PinAttemptsTest {
    @Test fun `first four tries are free, then the wait doubles up to an hour`() {
        val seconds = (0..14).map { PinAttempts.delayMillis(it) / 1000 }
        assertEquals(listOf<Long>(0, 0, 0, 0, 0, 30, 60, 120, 240, 480, 960, 1920, 3600, 3600, 3600), seconds)
        assertEquals(3_600_000L, PinAttempts.delayMillis(Int.MAX_VALUE))
    }

    @Test fun `wait counts down and ends`() {
        val attempts = (1..5).fold(PinAttempts()) { a, _ -> a.failed(1_000) }
        assertEquals(30_000, attempts.waitMillis(1_000))
        assertEquals(10_000, attempts.waitMillis(21_000))
        assertEquals(0, attempts.waitMillis(31_000))
        assertEquals(0, attempts.waitMillis(900_000))
    }

    @Test fun `restarting the device does not end the wait, nor make it longer`() {
        val attempts = PinAttempts(5, 500_000_000).afterRestart(20_000)
        assertEquals(30_000, attempts.waitMillis(20_000))
        assertEquals(0, attempts.waitMillis(50_000))
    }
}
