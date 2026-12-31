package com.riyadm.syncpipit.core.plan

import com.riyadm.syncpipit.core.model.SkipReason

/** One file or folder in a listing. [path] is relative to the pair root, '/' separated, no leading slash. */
data class Entry(
    val path: String,
    val isDir: Boolean,
    val size: Long = 0,
    /** Epoch milliseconds; 0 when the storage cannot tell. */
    val time: Long = 0,
    /** lower-case algorithm name -> hex digest, when the service returns it for free. */
    val hashes: Map<String, String> = emptyMap(),
    /** Set by the local scanner for files it found but must not touch (unreadable, still being written, symlink). */
    val blocked: SkipReason? = null,
)

/** What both sides looked like right after the last successful sync of a path. */
data class BaseEntry(
    val path: String,
    val isDir: Boolean,
    val localSize: Long = 0,
    val localTime: Long = 0,
    val remoteSize: Long = 0,
    /** Null until the first listing after an upload to a service that sets its own times. */
    val remoteTime: Long? = null,
    /** Remote path when it differs from [path] (date folders). */
    val remotePath: String? = null,
    val syncedAt: Long = 0,
    /** Source already removed by a "then delete" method. */
    val moved: Boolean = false,
)
