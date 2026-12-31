package com.riyadm.syncpipit.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class Trigger { MANUAL, SCHEDULE, INSTANT, RETRY, AUTOMATION, PREVIEW }

@Serializable
enum class RunResult { RUNNING, SUCCESS, PARTIAL, FAILED, CANCELLED, HELD }

/** One pass over one folder pair. */
data class SyncRun(
    val id: Long,
    val pairId: String,
    val pairName: String,
    val trigger: Trigger,
    val startedAt: Long,
    val endedAt: Long? = null,
    val result: RunResult = RunResult.RUNNING,
    val uploaded: Int = 0,
    val downloaded: Int = 0,
    val deletedLocal: Int = 0,
    val deletedRemote: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    val conflicts: Int = 0,
    val bytesUp: Long = 0,
    val bytesDown: Long = 0,
    val error: SyncError? = null,
)

@Serializable
enum class EventType {
    RUN_STARTED, RUN_FINISHED, RUN_CANCELLED, RUN_SKIPPED,
    UPLOAD, DOWNLOAD, DELETE_LOCAL, DELETE_REMOTE, MOVE_LOCAL, MOVE_REMOTE, MKDIR_LOCAL, MKDIR_REMOTE,
    CONFLICT, SKIPPED, WARNING, ERROR, INFO;

    val isTransfer: Boolean get() = this == UPLOAD || this == DOWNLOAD
}

data class SyncEvent(
    val id: Long = 0,
    val runId: Long,
    val pairId: String,
    val time: Long,
    val type: EventType,
    val path: String = "",
    val size: Long = 0,
    val skip: SkipReason? = null,
    val error: SyncError? = null,
    /** Where the previous copy went, if it can be restored. */
    val trashPath: String? = null,
)

@Serializable
enum class SkipReason {
    EXCLUDED, HIDDEN, NOT_INCLUDED, TOO_LARGE, DUPLICATE_ON_REMOTE, CASE_COLLISION, INVALID_NAME, UNREADABLE,
    WAITING_TO_DELETE, CHANGING, CONFLICT_PENDING, SYMLINK, HELD,
}

@Serializable
enum class ErrorKind {
    NO_NETWORK, HOST_NOT_FOUND, TIMEOUT, SIGN_IN_EXPIRED, ACCESS_DENIED, QUOTA_FULL, DEVICE_FULL, RATE_LIMITED,
    LOCAL_FOLDER_MISSING, REMOTE_FOLDER_MISSING, LOCAL_NOT_WRITABLE, FILE_CHANGED, FILE_TOO_LARGE, INVALID_NAME,
    CERTIFICATE, HOST_KEY, NOT_ENCRYPTED, VERIFY_FAILED, STORAGE_PERMISSION, SERVER_ERROR, CANCELLED, TIMES_NOT_KEPT, UNKNOWN;

    /** Trying again later, unchanged, can succeed. */
    val transient: Boolean
        get() = this in setOf(NO_NETWORK, HOST_NOT_FOUND, TIMEOUT, RATE_LIMITED, SERVER_ERROR, FILE_CHANGED, VERIFY_FAILED)
}

/** [kind] drives the plain-language sentence and the suggested fix; [detail] is the raw engine text. */
@Serializable
data class SyncError(val kind: ErrorKind, val detail: String = "")

class SyncException(val error: SyncError, cause: Throwable? = null) : Exception(error.detail.ifEmpty { error.kind.name }, cause) {
    constructor(kind: ErrorKind, detail: String = "", cause: Throwable? = null) : this(SyncError(kind, detail), cause)
}

data class Conflict(
    val id: Long = 0,
    val pairId: String,
    val path: String,
    val localSize: Long,
    val localTime: Long,
    val remoteSize: Long,
    val remoteTime: Long,
    val detectedAt: Long,
)

enum class ConflictChoice { KEEP_DEVICE, KEEP_REMOTE, KEEP_BOTH }

/** A file that sync removed or replaced and that can still be brought back. */
data class TrashItem(
    val id: Long = 0,
    val pairId: String,
    val onDevice: Boolean,
    val originalPath: String,
    val trashPath: String,
    val size: Long,
    val removedAt: Long,
    val replaced: Boolean,
    /** Where the pair pointed at that time. It may lead elsewhere by now, or be gone. */
    val localRoot: String = "",
    val accountId: String = "",
    val remoteRoot: String = "",
)
