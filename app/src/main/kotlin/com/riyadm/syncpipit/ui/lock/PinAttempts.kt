package com.riyadm.syncpipit.ui.lock

/**
 * Wrong tries since the last correct PIN. [lastFailure] is on the monotonic clock, so moving the device's date does not
 * shorten the wait.
 */
data class PinAttempts(val failures: Int = 0, val lastFailure: Long = 0) {

    fun failed(now: Long) = PinAttempts(failures + 1, now)

    /** The monotonic clock restarts at every boot; the wait then starts again. */
    fun afterRestart(now: Long) = if (lastFailure > now) copy(lastFailure = now) else this

    fun waitMillis(now: Long): Long {
        val delay = delayMillis(failures)
        return (lastFailure + delay - now).coerceIn(0, delay)
    }

    companion object {
        /** Nothing for the first four tries, then 30 s, doubling up to an hour. */
        fun delayMillis(failures: Int): Long =
            if (failures < 5) 0 else (30_000L shl (failures - 5).coerceAtMost(7)).coerceAtMost(3_600_000L)
    }
}
