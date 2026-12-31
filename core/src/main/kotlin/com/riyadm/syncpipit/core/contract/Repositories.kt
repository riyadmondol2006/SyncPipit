package com.riyadm.syncpipit.core.contract

import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.Conflict
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.plan.BaseEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.InputStream
import java.io.OutputStream

interface AccountRepository {
    val accounts: Flow<List<Account>>
    suspend fun get(id: String): Account?
    suspend fun save(account: Account)

    /** Also removes the account's folder pairs. */
    suspend fun delete(id: String)
    suspend fun reorder(ids: List<String>)
}

interface PairRepository {
    val pairs: Flow<List<FolderPair>>
    suspend fun all(): List<FolderPair>
    suspend fun get(id: String): FolderPair?

    /** Clears the baseline and [FolderPair.reviewed] when a root, account, encryption or date template changed. */
    suspend fun save(pair: FolderPair)
    suspend fun update(id: String, change: (FolderPair) -> FolderPair)
    suspend fun delete(id: String)
    suspend fun reorder(ids: List<String>)
}

/** Last known state per pair. Excluded from every backup: it is only true for this installation. */
interface BaselineRepository {
    suspend fun load(pairId: String): Map<String, BaseEntry>
    suspend fun put(pairId: String, entries: List<BaseEntry>)
    suspend fun remove(pairId: String, paths: List<String>)
    suspend fun clear(pairId: String)

    /** Opaque change cursor of the remote at the last complete, clean run. */
    suspend fun cursor(pairId: String): String?
    suspend fun setCursor(pairId: String, cursor: String?)
}

data class EventFilter(
    val pairId: String? = null,
    val runId: Long? = null,
    val types: Set<EventType> = emptySet(),
    val hideSkipped: Boolean = false,
    val query: String = "",
)

interface ActivityRepository {
    fun events(filter: EventFilter, limit: Int): Flow<List<SyncEvent>>
    fun runs(pairId: String? = null, limit: Int = 100): Flow<List<SyncRun>>

    /** One run, or null once it was pruned or cleared. Stores that can look it up directly should override this. */
    fun run(id: Long): Flow<SyncRun?> = runs(limit = Int.MAX_VALUE).map { runs -> runs.firstOrNull { it.id == id } }
    fun lastRunPerPair(): Flow<Map<String, SyncRun>>
    fun lastSuccessPerPair(): Flow<Map<String, Long>>
    suspend fun startRun(run: SyncRun): Long
    suspend fun updateRun(run: SyncRun)
    suspend fun log(events: List<SyncEvent>)
    suspend fun clear()
    suspend fun prune(olderThan: Long)

    /** Marks runs left RUNNING by a killed process as FAILED. */
    suspend fun closeAbandonedRuns()
}

interface ConflictRepository {
    val conflicts: Flow<List<Conflict>>
    suspend fun put(conflict: Conflict)
    suspend fun remove(pairId: String, path: String)
}

interface TrashRepository {
    val items: Flow<List<TrashItem>>
    suspend fun add(item: TrashItem)
    suspend fun remove(ids: List<Long>)
    suspend fun olderThan(time: Long): List<TrashItem>
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun current(): AppSettings
    suspend fun update(change: (AppSettings) -> AppSettings)
}

/** Small secrets, encrypted with an Android Keystore key. */
interface SecretStore {
    suspend fun get(key: String): String?
    suspend fun put(key: String, value: String?)
    suspend fun setPin(pin: String?)
    suspend fun checkPin(pin: String): Boolean
    suspend fun hasPin(): Boolean

    companion object {
        const val ENGINE_CONFIG_PASSWORD = "engine.config"
        fun oauthSecret(providerId: String) = "oauth.$providerId"
        fun pairPassword(pairId: String) = "pair.$pairId"
    }
}

data class BackupSummary(val accounts: Int, val pairs: Int, val createdAt: Long, val includesSecrets: Boolean)

interface BackupManager {
    /** Without a password: settings, accounts and pairs only. With one: also sign-ins and secrets, encrypted. */
    suspend fun export(out: OutputStream, password: String?)
    suspend fun inspect(input: InputStream): BackupSummary

    /** Imported pairs come back unreviewed, with no baseline, and with autosync off. */
    suspend fun restore(input: InputStream, password: String?): BackupSummary
}
