package com.riyadm.syncpipit.sync.run

import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.plan.Action
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/** Errors that the next file would only run into again. */
internal val ErrorKind.stopsRun: Boolean
    get() = when (this) {
        ErrorKind.NO_NETWORK, ErrorKind.HOST_NOT_FOUND, ErrorKind.SIGN_IN_EXPIRED, ErrorKind.QUOTA_FULL, ErrorKind.DEVICE_FULL,
        ErrorKind.STORAGE_PERMISSION, ErrorKind.LOCAL_FOLDER_MISSING, ErrorKind.CERTIFICATE, ErrorKind.HOST_KEY,
        ErrorKind.NOT_ENCRYPTED, ErrorKind.CANCELLED,
        -> true
        else -> false
    }

/** A file turned out different from what the plan was based on. The next run looks at it again. */
internal class SkipFile(val reason: SkipReason) : Exception()

/** This file does not fit on the device. Smaller ones may, and uploads need no room at all. */
internal class NoRoom(val detail: String) : Exception(detail)

internal val Action.isDelete get() = this is Action.DeleteLocal || this is Action.DeleteRemote

/** Works through [items] in order, at most [width] at a time. The first exception stops all of them. */
internal suspend fun <T> inParallel(items: List<T>, width: Int, block: suspend (T) -> Unit) = coroutineScope {
    val next = AtomicInteger()
    repeat(minOf(width, items.size)) {
        launch {
            while (true) block(items.getOrNull(next.getAndIncrement()) ?: break)
        }
    }
}
