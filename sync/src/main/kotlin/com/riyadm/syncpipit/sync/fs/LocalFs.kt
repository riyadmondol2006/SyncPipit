package com.riyadm.syncpipit.sync.fs

import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.plan.Entry
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException

/**
 * The device side of a folder pair. Paths are relative to its root.
 *
 * Calls block and belong on an I/O dispatcher. Every failure is a [SyncException]; nothing here ever overwrites or
 * deletes more than the one path it was asked to.
 */
internal interface LocalFs {
    /** False when the storage forgets modification times, as storage reached through the system picker does. */
    val keepsTimes: Boolean

    /**
     * Complete listing, or an exception. Files and folders that exist but must not be touched carry [Entry.blocked];
     * a missing root or an unmounted volume is an error, because an empty list would read as "everything was deleted".
     */
    suspend fun scan(recursive: Boolean): List<Entry>
    fun stat(path: String): Entry?

    /** Gives [block] a real file with the content and time of [path]. */
    suspend fun <T> reading(path: String, block: suspend (File) -> T): T

    /** A file outside the synced view for a download in progress. Hand it to [commit] or [discard]. */
    fun stage(path: String): File

    /** Moves a finished download into place, over an existing file if there is one, and returns what is there now. */
    fun commit(staged: File, path: String, time: Long): Entry
    fun discard(staged: File)

    fun makeDir(path: String)

    /** Fails when [to] exists. */
    fun move(from: String, to: String)
    fun delete(path: String)

    /** False when the folder still has something in it. */
    fun removeEmptyDir(path: String): Boolean

    /** Removes what an interrupted run left behind. Only while nothing else uses this pair. */
    fun cleanUp()

    /** Null when unknown. */
    fun freeBytes(): Long?

    /** Opens [path] for reading metadata such as EXIF. */
    fun open(path: String): java.io.InputStream

    /** The file on disk, when there is one, for the media index. */
    fun fileFor(path: String): File?

    companion object {
        /** A file touched more recently than this may still be being written. */
        const val SETTLE_MS = 3_000L

        fun isSettling(time: Long, now: Long) = now - time in 0 until SETTLE_MS
    }
}

/** Translates what the file system says into what the user can act on. */
internal fun Throwable.toSyncException(path: String, writing: Boolean): SyncException {
    if (this is SyncException) return this
    val text = generateSequence(this) { it.cause }.joinToString(" / ") { it.message.orEmpty() }
    val kind = when {
        "ENOSPC" in text || "No space left" in text || "EDQUOT" in text -> ErrorKind.DEVICE_FULL
        "ENAMETOOLONG" in text || "too long" in text || "EINVAL" in text || "Invalid argument" in text -> ErrorKind.INVALID_NAME
        "EFBIG" in text || "File too large" in text -> ErrorKind.FILE_TOO_LARGE
        this is SecurityException -> ErrorKind.STORAGE_PERMISSION
        writing && ("EROFS" in text || "Read-only" in text || "EACCES" in text || "EPERM" in text || "Permission denied" in text || "not permitted" in text || this is AccessDeniedException) ->
            ErrorKind.LOCAL_NOT_WRITABLE
        this is AccessDeniedException || "EACCES" in text || "Permission denied" in text -> ErrorKind.ACCESS_DENIED
        this is NoSuchFileException || this is FileNotFoundException || "ENOENT" in text -> ErrorKind.FILE_CHANGED
        writing && this is IOException -> ErrorKind.LOCAL_NOT_WRITABLE
        else -> ErrorKind.UNKNOWN
    }
    return SyncException(kind, "$path: ${message ?: javaClass.simpleName}", this)
}

internal inline fun <T> local(path: String, writing: Boolean, block: () -> T): T = try {
    block()
} catch (e: IOException) {
    throw e.toSyncException(path, writing)
} catch (e: SecurityException) {
    throw e.toSyncException(path, writing)
}
