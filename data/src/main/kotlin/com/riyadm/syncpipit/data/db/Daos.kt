package com.riyadm.syncpipit.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.plan.BaseEntry
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY position, id")
    fun observe(): Flow<List<AccountRow>>

    @Query("SELECT * FROM accounts ORDER BY position, id")
    suspend fun all(): List<AccountRow>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun get(id: String): AccountRow?

    @Query("SELECT MAX(position) FROM accounts")
    suspend fun lastPosition(): Int?

    @Upsert
    suspend fun upsert(row: AccountRow)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface PairDao {
    @Query("SELECT * FROM pairs ORDER BY position, id")
    fun observe(): Flow<List<PairRow>>

    @Query("SELECT * FROM pairs ORDER BY position, id")
    suspend fun all(): List<PairRow>

    @Query("SELECT * FROM pairs WHERE id = :id")
    suspend fun get(id: String): PairRow?

    @Query("SELECT id FROM pairs WHERE accountId = :accountId")
    suspend fun ofAccount(accountId: String): List<String>

    @Query("SELECT baselineKey FROM pairs WHERE id = :id")
    suspend fun baselineKey(id: String): String?

    @Query("SELECT MAX(position) FROM pairs")
    suspend fun lastPosition(): Int?

    @Upsert
    suspend fun upsert(row: PairRow)

    @Query("DELETE FROM pairs WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface BaselineDao {
    @Query("SELECT path, isDir, localSize, localTime, remoteSize, remoteTime, remotePath, syncedAt, moved FROM baseline WHERE pairId = :pairId")
    suspend fun load(pairId: String): List<BaseEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<BaselineRow>)

    @Query("DELETE FROM baseline WHERE pairId = :pairId AND path IN (:paths)")
    suspend fun remove(pairId: String, paths: List<String>)

    @Query("DELETE FROM baseline WHERE pairId = :pairId")
    suspend fun clear(pairId: String)

    @Query("SELECT cursor FROM cursors WHERE pairId = :pairId")
    suspend fun cursor(pairId: String): String?

    @Upsert
    suspend fun putCursor(row: CursorRow)

    @Query("DELETE FROM cursors WHERE pairId = :pairId")
    suspend fun clearCursor(pairId: String)
}

/** The rows behind "last run" and "last success" per pair; they outlive the history so status and schedules stay right. */
private const val SUMMARY_RUNS =
    "SELECT MAX(id) FROM runs GROUP BY pairId UNION SELECT MAX(id) FROM runs WHERE result = 'SUCCESS' GROUP BY pairId"

@Dao
interface ActivityDao {
    @Query(
        """SELECT * FROM events WHERE (:pairId IS NULL OR pairId = :pairId) AND (:runId IS NULL OR runId = :runId)
           AND (:anyType OR type IN (:types)) AND (NOT :hideSkipped OR type != 'SKIPPED')
           AND (:query = '' OR path LIKE :query ESCAPE '\') ORDER BY time DESC, id DESC LIMIT :limit""",
    )
    fun events(pairId: String?, runId: Long?, anyType: Boolean, types: Set<EventType>, hideSkipped: Boolean, query: String, limit: Int): Flow<List<EventRow>>

    @Query("SELECT * FROM runs WHERE (:pairId IS NULL OR pairId = :pairId) ORDER BY startedAt DESC, id DESC LIMIT :limit")
    fun runs(pairId: String?, limit: Int): Flow<List<RunRow>>

    @Query("SELECT * FROM runs WHERE id IN (SELECT MAX(id) FROM runs GROUP BY pairId)")
    fun lastRuns(): Flow<List<RunRow>>

    @Query("SELECT pairId, MAX(endedAt) AS time FROM runs WHERE result = 'SUCCESS' AND endedAt IS NOT NULL GROUP BY pairId")
    fun lastSuccesses(): Flow<List<PairTime>>

    @Insert
    suspend fun insertRun(run: RunRow): Long

    @Update
    suspend fun updateRun(run: RunRow)

    @Insert
    suspend fun insertEvents(events: List<EventRow>)

    @Query("DELETE FROM events")
    suspend fun clearEvents()

    @Query("DELETE FROM runs WHERE result != 'RUNNING' AND id NOT IN ($SUMMARY_RUNS)")
    suspend fun clearRuns()

    @Query("DELETE FROM events WHERE time < :before")
    suspend fun pruneEvents(before: Long)

    @Query("DELETE FROM runs WHERE startedAt < :before AND result != 'RUNNING' AND id NOT IN ($SUMMARY_RUNS)")
    suspend fun pruneRuns(before: Long)

    @Query("UPDATE runs SET result = 'FAILED', endedAt = :now, errorKind = 'UNKNOWN', errorDetail = :detail WHERE result = 'RUNNING'")
    suspend fun closeAbandoned(now: Long, detail: String)

    @Query("DELETE FROM runs WHERE pairId = :pairId")
    suspend fun deleteRuns(pairId: String)
}

data class PairTime(val pairId: String, val time: Long)

@Dao
interface ConflictDao {
    @Query("SELECT * FROM conflicts ORDER BY detectedAt DESC, id DESC")
    fun observe(): Flow<List<ConflictRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: ConflictRow)

    @Query("DELETE FROM conflicts WHERE pairId = :pairId AND path = :path")
    suspend fun remove(pairId: String, path: String)

    @Query("DELETE FROM conflicts WHERE pairId = :pairId")
    suspend fun clear(pairId: String)
}

@Dao
interface TrashDao {
    @Query("SELECT * FROM trash ORDER BY removedAt DESC, id DESC")
    fun observe(): Flow<List<TrashRow>>

    @Insert
    suspend fun add(row: TrashRow)

    @Query("DELETE FROM trash WHERE id IN (:ids)")
    suspend fun remove(ids: List<Long>)

    @Query("SELECT * FROM trash WHERE removedAt < :time ORDER BY removedAt")
    suspend fun olderThan(time: Long): List<TrashRow>

    @Query("DELETE FROM trash WHERE pairId = :pairId")
    suspend fun clear(pairId: String)
}
