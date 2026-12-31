package com.riyadm.syncpipit.data

import androidx.room.withTransaction
import com.riyadm.syncpipit.core.contract.AccountRepository
import com.riyadm.syncpipit.core.contract.ActivityRepository
import com.riyadm.syncpipit.core.contract.BaselineRepository
import com.riyadm.syncpipit.core.contract.ConflictRepository
import com.riyadm.syncpipit.core.contract.EventFilter
import com.riyadm.syncpipit.core.contract.PairRepository
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.contract.TrashRepository
import com.riyadm.syncpipit.core.contract.baselineKey
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.Conflict
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.plan.BaseEntry
import com.riyadm.syncpipit.data.db.AccountRow
import com.riyadm.syncpipit.data.db.BaselineRow
import com.riyadm.syncpipit.data.db.ConflictRow
import com.riyadm.syncpipit.data.db.CursorRow
import com.riyadm.syncpipit.data.db.EventRow
import com.riyadm.syncpipit.data.db.PairRow
import com.riyadm.syncpipit.data.db.RunRow
import com.riyadm.syncpipit.data.db.SyncDatabase
import com.riyadm.syncpipit.data.db.TrashRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** SQLite on Android 8 accepts at most 999 variables per statement. */
private const val MAX_VARIABLES = 900
private const val INSERT_CHUNK = 500

internal fun AccountRow.toModel(): Account = AppJson.decodeFromString<Account>(json).copy(position = position)
internal fun PairRow.toModel(): FolderPair = AppJson.decodeFromString<FolderPair>(json).copy(position = position)
private fun Account.toRow() = AccountRow(id, position, AppJson.encodeToString(this))
private fun FolderPair.toRow() = PairRow(id, accountId, enabled, position, baselineKey, AppJson.encodeToString(this))

class RoomAccountRepository internal constructor(private val db: SyncDatabase, private val pairs: RoomPairRepository) : AccountRepository {
    private val dao = db.accounts()
    override val accounts: Flow<List<Account>> = dao.observe().map { rows -> rows.map { it.toModel() } }.distinctUntilChanged()

    override suspend fun get(id: String) = dao.get(id)?.toModel()

    override suspend fun save(account: Account) = db.withTransaction {
        // Positions belong to reorder(); a screen that saves an older copy must not undo it.
        val position = dao.get(account.id)?.position ?: ((dao.lastPosition() ?: -1) + 1)
        dao.upsert(account.copy(position = position).toRow())
    }

    override suspend fun delete(id: String) {
        val removed = db.withTransaction {
            db.pairs().ofAccount(id).also { ids ->
                ids.forEach { pairs.deleteRows(it) }
                dao.delete(id)
            }
        }
        pairs.forgetSecrets(removed)
    }

    override suspend fun reorder(ids: List<String>) = db.withTransaction {
        dao.all().sortedBy { row -> ids.indexOf(row.id).let { if (it < 0) Int.MAX_VALUE else it } }
            .forEachIndexed { i, row -> if (row.position != i) dao.upsert(row.copy(position = i)) }
    }
}

class RoomPairRepository internal constructor(private val db: SyncDatabase, private val secrets: SecretStore) : PairRepository {
    private val dao = db.pairs()
    override val pairs: Flow<List<FolderPair>> = dao.observe().map { rows -> rows.map { it.toModel() } }.distinctUntilChanged()

    override suspend fun all() = dao.all().map { it.toModel() }
    override suspend fun get(id: String) = dao.get(id)?.toModel()
    override suspend fun save(pair: FolderPair) = db.withTransaction { store(dao.get(pair.id), pair) }

    override suspend fun update(id: String, change: (FolderPair) -> FolderPair) = db.withTransaction {
        val row = dao.get(id) ?: return@withTransaction
        store(row, change(row.toModel()).copy(id = id))
    }

    private suspend fun store(old: PairRow?, pair: FolderPair) {
        val position = old?.position ?: ((dao.lastPosition() ?: -1) + 1)
        var saved = pair.copy(position = position)
        if (old != null) {
            if (old.baselineKey != saved.baselineKey) {
                clearState(pair.id)
                saved = saved.copy(reviewed = false, hold = null)
            } else if (saved.method.needsReview && old.toModel().method != saved.method) {
                // Same folders, but the user has not seen what this method would remove.
                saved = saved.copy(reviewed = false)
            }
        }
        dao.upsert(saved.toRow())
    }

    /** Imported pairs start from nothing, even when this installation already knew the same pair. */
    internal suspend fun replace(pair: FolderPair) {
        clearState(pair.id)
        dao.upsert(pair.copy(position = dao.get(pair.id)?.position ?: ((dao.lastPosition() ?: -1) + 1)).toRow())
    }

    private suspend fun clearState(id: String) {
        db.baseline().clear(id)
        db.baseline().clearCursor(id)
        db.conflicts().clear(id)
    }

    override suspend fun delete(id: String) {
        db.withTransaction { deleteRows(id) }
        forgetSecrets(listOf(id))
    }

    internal suspend fun deleteRows(id: String) {
        clearState(id)
        db.trash().clear(id)
        db.activity().deleteRuns(id)
        dao.delete(id)
    }

    internal suspend fun forgetSecrets(ids: List<String>) = ids.forEach { secrets.put(SecretStore.pairPassword(it), null) }

    override suspend fun reorder(ids: List<String>) = db.withTransaction {
        dao.all().sortedBy { row -> ids.indexOf(row.id).let { if (it < 0) Int.MAX_VALUE else it } }
            .forEachIndexed { i, row -> if (row.position != i) dao.upsert(row.copy(position = i)) }
    }
}

class RoomBaselineRepository internal constructor(private val db: SyncDatabase) : BaselineRepository {
    private val dao = db.baseline()

    override suspend fun load(pairId: String): Map<String, BaseEntry> {
        val rows = dao.load(pairId)
        return rows.associateByTo(LinkedHashMap(rows.size * 4 / 3 + 1)) { it.path }
    }

    override suspend fun put(pair: FolderPair, entries: List<BaseEntry>) = guarded(pair) {
        entries.chunked(INSERT_CHUNK).forEach { chunk -> dao.put(chunk.map { BaselineRow(pair.id, it) }) }
    }

    override suspend fun remove(pair: FolderPair, paths: List<String>) = guarded(pair) {
        paths.chunked(MAX_VARIABLES).forEach { dao.remove(pair.id, it) }
    }

    override suspend fun clear(pairId: String) = db.withTransaction {
        dao.clear(pairId)
        dao.clearCursor(pairId)
    }

    override suspend fun cursor(pairId: String) = dao.cursor(pairId)

    override suspend fun setCursor(pair: FolderPair, cursor: String?) = guarded(pair) {
        if (cursor == null) dao.clearCursor(pair.id) else dao.putCursor(CursorRow(pair.id, cursor))
    }

    private suspend fun guarded(pair: FolderPair, write: suspend () -> Unit) = db.withTransaction {
        if (db.pairs().baselineKey(pair.id) != pair.baselineKey) {
            throw SyncException(ErrorKind.CANCELLED, "The folder pair was changed or deleted during the run")
        }
        write()
    }
}

class RoomActivityRepository internal constructor(private val db: SyncDatabase, private val now: () -> Long = System::currentTimeMillis) : ActivityRepository {
    private val dao = db.activity()

    override fun events(filter: EventFilter, limit: Int): Flow<List<SyncEvent>> {
        val query = filter.query.trim().takeIf { it.isNotEmpty() }
            ?.replace(Regex("[%_\\\\]")) { "\\" + it.value }?.let { "%$it%" }.orEmpty()
        return dao.events(filter.pairId, filter.runId, filter.types.isEmpty(), filter.types, filter.hideSkipped, query, limit)
            .map { rows -> rows.map { it.toModel() } }
    }

    override fun runs(pairId: String?, limit: Int) = dao.runs(pairId, limit).map { rows -> rows.map { it.toModel() } }
    override fun lastRunPerPair() = dao.lastRuns().map { rows -> rows.associate { it.pairId to it.toModel() } }.distinctUntilChanged()
    override fun lastSuccessPerPair() = dao.lastSuccesses().map { rows -> rows.associate { it.pairId to it.time } }.distinctUntilChanged()
    override suspend fun startRun(run: SyncRun) = dao.insertRun(RunRow(run.copy(id = 0)))
    override suspend fun updateRun(run: SyncRun) = dao.updateRun(RunRow(run))
    override suspend fun log(events: List<SyncEvent>) = db.withTransaction { events.chunked(INSERT_CHUNK).forEach { chunk -> dao.insertEvents(chunk.map(::EventRow)) } }

    override suspend fun clear() = db.withTransaction {
        dao.clearEvents()
        dao.clearRuns()
    }

    override suspend fun prune(olderThan: Long) = db.withTransaction {
        dao.pruneEvents(olderThan)
        dao.pruneRuns(olderThan)
    }

    override suspend fun closeAbandonedRuns() = dao.closeAbandoned(now(), "The app was stopped before this run finished")
}

class RoomConflictRepository internal constructor(db: SyncDatabase) : ConflictRepository {
    private val dao = db.conflicts()
    override val conflicts: Flow<List<Conflict>> = dao.observe().map { rows -> rows.map { it.toModel() } }.distinctUntilChanged()
    override suspend fun put(conflict: Conflict) = dao.put(ConflictRow(conflict))
    override suspend fun remove(pairId: String, path: String) = dao.remove(pairId, path)
}

class RoomTrashRepository internal constructor(private val db: SyncDatabase) : TrashRepository {
    private val dao = db.trash()
    override val items: Flow<List<TrashItem>> = dao.observe().map { rows -> rows.map { it.toModel() } }.distinctUntilChanged()
    override suspend fun add(item: TrashItem) = dao.add(TrashRow(item))
    override suspend fun remove(ids: List<Long>) = db.withTransaction { ids.chunked(MAX_VARIABLES).forEach { dao.remove(it) } }
    override suspend fun olderThan(time: Long) = dao.olderThan(time).map { it.toModel() }
}
