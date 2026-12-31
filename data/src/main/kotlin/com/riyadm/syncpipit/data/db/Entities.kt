package com.riyadm.syncpipit.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.riyadm.syncpipit.core.model.Conflict
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.core.plan.BaseEntry

/** Accounts and pairs keep the model as JSON, so a new option needs no schema change; only queried fields get a column. */
@Entity(tableName = "accounts")
data class AccountRow(@PrimaryKey val id: String, val position: Int, val json: String)

@Entity(tableName = "pairs", indices = [Index("accountId")])
data class PairRow(
    @PrimaryKey val id: String,
    val accountId: String,
    val enabled: Boolean,
    val position: Int,
    /** What the stored baseline rows describe, see core.contract.baselineKey. */
    val baselineKey: String,
    val json: String,
)

@Entity(tableName = "baseline", primaryKeys = ["pairId", "path"])
data class BaselineRow(
    val pairId: String,
    val path: String,
    val isDir: Boolean,
    val localSize: Long,
    val localTime: Long,
    val remoteSize: Long,
    val remoteTime: Long?,
    val remotePath: String?,
    val syncedAt: Long,
    val moved: Boolean,
) {
    constructor(pairId: String, e: BaseEntry) :
        this(pairId, e.path, e.isDir, e.localSize, e.localTime, e.remoteSize, e.remoteTime, e.remotePath, e.syncedAt, e.moved)
}

@Entity(tableName = "cursors")
data class CursorRow(@PrimaryKey val pairId: String, val cursor: String)

@Entity(tableName = "runs", indices = [Index("pairId"), Index("startedAt")])
data class RunRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val pairId: String,
    val pairName: String,
    val trigger: Trigger,
    val startedAt: Long,
    val endedAt: Long?,
    val result: RunResult,
    val uploaded: Int,
    val downloaded: Int,
    val deletedLocal: Int,
    val deletedRemote: Int,
    val failed: Int,
    val skipped: Int,
    val conflicts: Int,
    val bytesUp: Long,
    val bytesDown: Long,
    val errorKind: ErrorKind?,
    val errorDetail: String?,
) {
    constructor(r: SyncRun) : this(
        r.id, r.pairId, r.pairName, r.trigger, r.startedAt, r.endedAt, r.result, r.uploaded, r.downloaded, r.deletedLocal,
        r.deletedRemote, r.failed, r.skipped, r.conflicts, r.bytesUp, r.bytesDown, r.error?.kind, r.error?.detail,
    )

    fun toModel() = SyncRun(
        id, pairId, pairName, trigger, startedAt, endedAt, result, uploaded, downloaded, deletedLocal, deletedRemote, failed,
        skipped, conflicts, bytesUp, bytesDown, errorKind?.let { SyncError(it, errorDetail.orEmpty()) },
    )
}

@Entity(tableName = "events", indices = [Index("time"), Index("runId"), Index("pairId", "time")])
data class EventRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val runId: Long,
    val pairId: String,
    val time: Long,
    val type: EventType,
    val path: String,
    val size: Long,
    val skip: SkipReason?,
    val errorKind: ErrorKind?,
    val errorDetail: String?,
    val trashPath: String?,
) {
    constructor(e: SyncEvent) :
        this(e.id, e.runId, e.pairId, e.time, e.type, e.path, e.size, e.skip, e.error?.kind, e.error?.detail, e.trashPath)

    fun toModel() = SyncEvent(id, runId, pairId, time, type, path, size, skip, errorKind?.let { SyncError(it, errorDetail.orEmpty()) }, trashPath)
}

@Entity(tableName = "conflicts", indices = [Index("pairId", "path", unique = true)])
data class ConflictRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val pairId: String,
    val path: String,
    val localSize: Long,
    val localTime: Long,
    val remoteSize: Long,
    val remoteTime: Long,
    val detectedAt: Long,
) {
    constructor(c: Conflict) : this(c.id, c.pairId, c.path, c.localSize, c.localTime, c.remoteSize, c.remoteTime, c.detectedAt)

    fun toModel() = Conflict(id, pairId, path, localSize, localTime, remoteSize, remoteTime, detectedAt)
}

@Entity(tableName = "trash", indices = [Index("pairId"), Index("removedAt")])
data class TrashRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val pairId: String,
    val onDevice: Boolean,
    val originalPath: String,
    val trashPath: String,
    val size: Long,
    val removedAt: Long,
    val replaced: Boolean,
    val localRoot: String,
    val accountId: String,
    val remoteRoot: String,
) {
    constructor(t: TrashItem) :
        this(t.id, t.pairId, t.onDevice, t.originalPath, t.trashPath, t.size, t.removedAt, t.replaced, t.localRoot, t.accountId, t.remoteRoot)

    fun toModel() = TrashItem(id, pairId, onDevice, originalPath, trashPath, size, removedAt, replaced, localRoot, accountId, remoteRoot)
}
