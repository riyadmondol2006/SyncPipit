package com.riyadm.syncpipit.sync.watch

import com.riyadm.syncpipit.sync.fs.LocalFs

/**
 * Turns "something wrote to this file" into "this file is finished". A file is finished once its size and time stay the
 * same between two looks and its last change is a few seconds old. Not thread-safe.
 */
internal class SettledFiles<K>(private val look: (K) -> Look?, private val now: () -> Long) {
    data class Look(val size: Long, val time: Long)

    private val pending = LinkedHashMap<K, Look?>()
    val isEmpty get() = pending.isEmpty()

    /** A new change starts the wait over. */
    fun touched(key: K) {
        pending.remove(key)
        pending[key] = null
    }

    /** Files that are finished now; they are not reported again until they are touched again. Files that are gone are dropped. */
    fun take(): List<K> {
        val done = ArrayList<K>()
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val seen = look(entry.key)
            when {
                seen == null -> iterator.remove()
                seen == entry.value && !LocalFs.isSettling(seen.time, now()) -> {
                    done += entry.key
                    iterator.remove()
                }
                else -> entry.setValue(seen)
            }
        }
        return done
    }
}
