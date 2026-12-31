package com.riyadm.syncpipit.sync

import com.riyadm.syncpipit.core.contract.*
import com.riyadm.syncpipit.core.model.*
import com.riyadm.syncpipit.core.plan.BaseEntry
import com.riyadm.syncpipit.core.plan.Entry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** A service made of real files, which can be told to misbehave. */
class FakeRemote(val dir: File) : RemoteStorage {
    var traits = RemoteTraits(1, setOf("md5"), canServerSideMove = true, caseInsensitive = false, storesEmptyDirs = true)
    val calls = CopyOnWriteArrayList<String>()

    /** Called before every operation with its name and path; throw to make it fail. */
    var before: suspend (String, String) -> Unit = { _, _ -> }

    /** Called after an upload, download or move is complete. */
    var after: suspend (String, String) -> Unit = { _, _ -> }
    var cursor: String? = null

    /** Files the service changes on arrival, as SharePoint does. */
    var rewrites: (String) -> Boolean = { false }

    /** Names a hostile server adds to its listing. */
    var claims = emptyList<String>()

    /** "a.txt" and "A.txt" are one file, which keeps the spelling it was created with. */
    var ignoresCase = false

    fun file(path: String): File = if (!ignoresCase) File(dir, path) else path.split('/').fold(dir) { parent, name ->
        if (name.isEmpty()) parent else File(parent, parent.list()?.find { it.equals(name, ignoreCase = true) } ?: name)
    }
    fun names() = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).path }.filterNot { it.startsWith(".syncpipit-trash") }.toSortedSet()
    fun trash() = File(dir, ".syncpipit-trash").walkTopDown().filter { it.isFile }.map { it.name }.toSortedSet()

    private suspend fun call(op: String, path: String) {
        calls += "$op $path"
        before(op, path)
        if (!dir.isDirectory && op != "makeDir") throw SyncException(ErrorKind.REMOTE_FOLDER_MISSING, dir.path)
    }

    private fun entry(file: File) = Entry(file.relativeTo(dir).path, file.isDirectory, if (file.isDirectory) 0 else file.length(), file.lastModified())

    override suspend fun traits(root: RemoteRoot) = traits
    override suspend fun list(root: RemoteRoot, recursive: Boolean, withHashes: Boolean): List<Entry> {
        call("list", "")
        return dir.walkTopDown().maxDepth(if (recursive) Int.MAX_VALUE else 1).filter { it != dir }.map(::entry).toList() + claims.map { entry(file(it)).copy(path = it) }
    }
    override suspend fun folders(account: Account, path: String) = emptyList<String>()
    override suspend fun stat(root: RemoteRoot, path: String): Entry? {
        call("stat", path)
        return file(path).takeIf { it.exists() }?.let(::entry)
    }
    override suspend fun sameContent(root: RemoteRoot, path: String, local: File): Boolean? {
        call("compare", path)
        return if (traits.hashes.isEmpty()) null else file(path).readBytes().contentEquals(local.readBytes())
    }
    override suspend fun upload(root: RemoteRoot, local: File, path: String, isNew: Boolean, onProgress: (TransferProgress) -> Unit): Entry {
        call("upload", path)
        val target = file(path)
        if (isNew && target.exists()) throw SyncException(ErrorKind.FILE_CHANGED, path)
        target.parentFile!!.mkdirs()
        local.copyTo(target, overwrite = true)
        if (traits.timePrecisionMs != null) target.setLastModified(local.lastModified())
        onProgress(TransferProgress(target.length(), target.length(), 1))
        val sent = local.length()
        after("upload", path)
        if (rewrites(path)) target.appendText("+") else if (target.length() != sent) {
            target.delete()
            throw SyncException(ErrorKind.VERIFY_FAILED, path)
        }
        return entry(target)
    }
    override suspend fun download(root: RemoteRoot, path: String, target: File, onProgress: (TransferProgress) -> Unit): Entry {
        call("download", path)
        val source = file(path)
        if (!source.exists()) throw SyncException(ErrorKind.FILE_CHANGED, path)
        source.copyTo(target, overwrite = true)
        target.setLastModified(source.lastModified())
        after("download", path)
        return Entry(path, false, target.length(), target.lastModified())
    }
    override suspend fun move(root: RemoteRoot, from: String, to: String) {
        call("move", from)
        val target = file(to).let { if (from.equals(to, ignoreCase = true)) File(it.parentFile, to.substringAfterLast('/')) else it }
        target.parentFile!!.mkdirs()
        check(file(from).renameTo(target)) { "$from -> $to" }
        after("move", from)
    }
    override suspend fun delete(root: RemoteRoot, path: String) { call("delete", path); check(file(path).isFile && file(path).delete()) { path } }
    override suspend fun makeDir(root: RemoteRoot, path: String) { call("makeDir", path); file(path).mkdirs() }
    override suspend fun removeDir(root: RemoteRoot, path: String) {
        call("removeDir", path)
        file(path).delete() // a folder with something in it stays, without an error
    }
    override suspend fun quota(account: Account): Quota? = null
    override suspend fun publicLink(root: RemoteRoot, path: String): String? = null
    override suspend fun changeCursor(root: RemoteRoot) = cursor
    override suspend fun changedSince(root: RemoteRoot, cursor: String) = cursor != this.cursor
    override suspend fun setBandwidthLimit(kibPerSecond: Int) { calls += "limit $kibPerSecond" }
    override suspend fun drainLog() = emptyList<String>()
}

class FakePairs(vararg initial: FolderPair) : PairRepository {
    override val pairs = MutableStateFlow(initial.toList())
    override suspend fun all() = pairs.value
    override suspend fun get(id: String) = pairs.value.find { it.id == id }
    override suspend fun save(pair: FolderPair) = pairs.update { l -> l.filter { it.id != pair.id } + pair }
    override suspend fun update(id: String, change: (FolderPair) -> FolderPair) = pairs.update { l -> l.map { if (it.id == id) change(it) else it } }
    override suspend fun delete(id: String) = pairs.update { l -> l.filter { it.id != id } }
    override suspend fun reorder(ids: List<String>) = Unit
}

class FakeAccounts(vararg initial: Account) : AccountRepository {
    override val accounts = MutableStateFlow(initial.toList())
    override suspend fun get(id: String) = accounts.value.find { it.id == id }
    override suspend fun save(account: Account) = accounts.update { l -> l.filter { it.id != account.id } + account }
    override suspend fun delete(id: String) = accounts.update { l -> l.filter { it.id != id } }
    override suspend fun reorder(ids: List<String>) = Unit
}

/** Like the real one, refuses rows for a pair whose folders changed. */
class FakeBaseline(private val pairs: PairRepository) : BaselineRepository {
    val rows = java.util.concurrent.ConcurrentHashMap<String, BaseEntry>()
    var cursor: String? = null
    var beforePut: suspend () -> Unit = {}
    private suspend fun check(pair: FolderPair) {
        if (pairs.get(pair.id)?.baselineKey != pair.baselineKey) throw SyncException(ErrorKind.CANCELLED, "changed")
    }
    override suspend fun load(pairId: String) = rows.toMap()
    override suspend fun put(pair: FolderPair, entries: List<BaseEntry>) { check(pair); beforePut(); entries.forEach { rows[it.path] = it } }
    override suspend fun remove(pair: FolderPair, paths: List<String>) { check(pair); paths.forEach(rows::remove) }
    override suspend fun clear(pairId: String) = rows.clear()
    override suspend fun cursor(pairId: String) = cursor
    override suspend fun setCursor(pair: FolderPair, cursor: String?) { check(pair); this.cursor = cursor }
}

class FakeActivity : ActivityRepository {
    val runs = MutableStateFlow(emptyList<SyncRun>())
    val events = CopyOnWriteArrayList<SyncEvent>()

    /** The database cannot be written. */
    @Volatile var broken = false
    private fun check() { if (broken) throw IllegalStateException("database or disk is full") }
    override fun events(filter: EventFilter, limit: Int) = flowOf(events.toList())
    override fun runs(pairId: String?, limit: Int) = runs
    override fun lastRunPerPair() = runs.map { l -> l.associateBy { it.pairId } }
    override fun lastSuccessPerPair() = runs.map { l -> l.filter { it.result == RunResult.SUCCESS }.associate { it.pairId to it.endedAt!! } }
    override suspend fun startRun(run: SyncRun): Long { check(); val id = runs.value.size + 1L; runs.update { it + run.copy(id = id) }; return id }
    override suspend fun updateRun(run: SyncRun) { check(); runs.update { l -> l.map { if (it.id == run.id) run else it } } }
    override suspend fun log(events: List<SyncEvent>) { check(); this.events += events }
    override suspend fun clear() = events.clear()
    override suspend fun prune(olderThan: Long) = Unit
    override suspend fun closeAbandonedRuns() = check()
}

class FakeConflicts : ConflictRepository {
    override val conflicts = MutableStateFlow(emptyList<Conflict>())
    override suspend fun put(conflict: Conflict) = conflicts.update { l -> l.filterNot { it.pairId == conflict.pairId && it.path == conflict.path } + conflict }
    override suspend fun remove(pairId: String, path: String) = conflicts.update { l -> l.filterNot { it.pairId == pairId && it.path == path } }
}

class FakeTrash : TrashRepository {
    private var next = 1L
    override val items = MutableStateFlow(emptyList<TrashItem>())
    override suspend fun add(item: TrashItem) = items.update { it + item.copy(id = next++) }
    override suspend fun remove(ids: List<Long>) = items.update { l -> l.filter { it.id !in ids } }
    override suspend fun olderThan(time: Long) = items.value.filter { it.removedAt < time }
}

class FakeSettings(initial: AppSettings = AppSettings()) : SettingsRepository {
    override val settings = MutableStateFlow(initial)
    override suspend fun current() = settings.value
    override suspend fun update(change: (AppSettings) -> AppSettings) = settings.update(change)
}
