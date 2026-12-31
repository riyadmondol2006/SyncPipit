package com.riyadm.syncpipit.fake

import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.core.contract.*
import com.riyadm.syncpipit.core.model.*
import com.riyadm.syncpipit.core.plan.Action
import com.riyadm.syncpipit.core.plan.Entry
import com.riyadm.syncpipit.core.plan.SyncPlan
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** In-memory data for UI work: `adb shell am start -n com.riyadm.syncpipit.debug/com.riyadm.syncpipit.MainActivity --ez fake true`. */
class FakeContainer(private val cache: File, empty: Boolean = false) : AppContainer {
    private val now = System.currentTimeMillis()
    private val hour = 3_600_000L

    private val accountList = MutableStateFlow(
        if (empty) emptyList() else listOf(
            Account("a1", "gdrive", "Google Drive", "sample.user@example.com", quota = Quota(11_800_000_000, 16_106_127_360, 4_306_127_360, now)),
            Account("a2", "smb", "Home NAS", "media", "nas.local", 1, wakeOnLan = WakeOnLan("00:11:22:33:44:55"), quota = Quota(1_900_000_000_000, 4_000_000_000_000, 2_100_000_000_000, now)),
            Account("a3", "nextcloud", "Nextcloud", "sample", "cloud.example.org", 2, status = AccountStatus.SIGN_IN_REQUIRED),
        ),
    )
    private val pairList = MutableStateFlow(
        if (empty) emptyList() else listOf(
            FolderPair("p1", "Camera", localRoot = "/storage/emulated/0/DCIM/Camera", accountId = "a1", remoteRoot = "Photos/Phone", method = SyncMethod.UPLOAD_ONLY, instantUpload = true, dateFolderTemplate = "{yyyy}/{MM}", reviewed = true),
            FolderPair("p2", "Documents", position = 1, localRoot = "/storage/emulated/0/Documents", accountId = "a2", remoteRoot = "share/Documents", reviewed = true),
            FolderPair("p3", "Music", position = 2, localRoot = "/storage/1A2B-3C4D/Music", accountId = "a2", remoteRoot = "share/Music", method = SyncMethod.DOWNLOAD_MIRROR, reviewed = true, hold = PairHold(HoldReason.MASS_DELETE, deletes = 214, since = now - hour)),
            FolderPair("p4", "Notes with a deliberately long name that has to wrap or truncate", enabled = false, position = 3, localRoot = "/storage/emulated/0/Documents/Obsidian/Vault", accountId = "a3", remoteRoot = "Notes", encryption = PairEncryption()),
        ),
    )
    private val conflictList = MutableStateFlow(if (empty) emptyList() else listOf(Conflict(1, "p2", "Budget/2026.xlsx", 48_200, now - 2 * hour, 47_100, now - hour, now - hour / 2)))
    private val trashList = MutableStateFlow(if (empty) emptyList() else List(6) { TrashItem(it + 1L, "p2", it % 2 == 0, "Reports/report-$it.pdf", ".syncpipit-trash/x/report-$it.pdf", 120_000L * (it + 1), now - it * 20 * hour, it % 3 == 0) })
    private val runList = if (empty) emptyList() else listOf(
        SyncRun(3, "p1", "Camera", Trigger.INSTANT, now - 4 * 60_000, now - 3 * 60_000, RunResult.SUCCESS, uploaded = 3, bytesUp = 14_200_000),
        SyncRun(2, "p2", "Documents", Trigger.SCHEDULE, now - hour, now - hour + 42_000, RunResult.PARTIAL, uploaded = 12, downloaded = 4, deletedRemote = 1, failed = 1, conflicts = 1, bytesUp = 8_400_000, bytesDown = 1_200_000),
        SyncRun(1, "p3", "Music", Trigger.SCHEDULE, now - 2 * hour, now - 2 * hour + 9_000, RunResult.HELD),
    )
    private val eventList = if (empty) emptyList() else buildList {
        add(SyncEvent(99, 3, "p1", now - 3 * 60_000, EventType.RUN_FINISHED))
        repeat(3) { add(SyncEvent(90L + it, 3, "p1", now - 4 * 60_000 + it * 9_000, EventType.UPLOAD, "2026/12/PXL_20261231_01${it}455.jpg", 4_700_000)) }
        add(SyncEvent(80, 2, "p2", now - hour, EventType.ERROR, "Contracts/lease.pdf", 900_000, error = SyncError(ErrorKind.ACCESS_DENIED, "smb: STATUS_ACCESS_DENIED")))
        add(SyncEvent(79, 2, "p2", now - hour, EventType.CONFLICT, "Budget/2026.xlsx", 48_200))
        add(SyncEvent(78, 2, "p2", now - hour, EventType.DELETE_REMOTE, "Old/draft.txt", 1_200, trashPath = ".syncpipit-trash/x/draft.txt"))
        repeat(40) { add(SyncEvent(30L + it, 2, "p2", now - hour - it * 400, if (it % 5 == 0) EventType.DOWNLOAD else EventType.UPLOAD, "Projects/Sub $it/File name $it.docx", 30_000L * (it + 1))) }
        add(SyncEvent(5, 2, "p2", now - hour, EventType.SKIPPED, "Archive/huge.zip", 5_000_000_000, SkipReason.TOO_LARGE))
    }
    private val settingsState = MutableStateFlow(AppSettings(onboardingDone = !empty))

    override val accounts = object : AccountRepository {
        override val accounts = accountList
        override suspend fun get(id: String) = accountList.value.find { it.id == id }
        override suspend fun save(account: Account) = accountList.update { l -> if (l.any { it.id == account.id }) l.map { if (it.id == account.id) account else it } else l + account }
        override suspend fun delete(id: String) { accountList.update { l -> l.filter { it.id != id } }; pairList.update { l -> l.filter { it.accountId != id } } }
        override suspend fun reorder(ids: List<String>) = accountList.update { l -> l.sortedBy { ids.indexOf(it.id) } }
    }
    override val pairs = object : PairRepository {
        override val pairs = pairList
        override suspend fun all() = pairList.value
        override suspend fun get(id: String) = pairList.value.find { it.id == id }
        override suspend fun save(pair: FolderPair) = pairList.update { l -> if (l.any { it.id == pair.id }) l.map { if (it.id == pair.id) pair else it } else l + pair }
        override suspend fun update(id: String, change: (FolderPair) -> FolderPair) = pairList.update { l -> l.map { if (it.id == id) change(it) else it } }
        override suspend fun delete(id: String) = pairList.update { l -> l.filter { it.id != id } }
        override suspend fun reorder(ids: List<String>) = pairList.update { l -> l.sortedBy { ids.indexOf(it.id) } }
    }
    override val activity = object : ActivityRepository {
        val events = MutableStateFlow(eventList)
        override fun events(filter: EventFilter, limit: Int): Flow<List<SyncEvent>> = events.map { l ->
            l.filter { e ->
                (filter.pairId == null || e.pairId == filter.pairId) && (filter.runId == null || e.runId == filter.runId) &&
                    (filter.types.isEmpty() || e.type in filter.types) && !(filter.hideSkipped && e.type == EventType.SKIPPED) &&
                    e.path.contains(filter.query, true)
            }.take(limit)
        }
        override fun runs(pairId: String?, limit: Int) = flow { emit(runList.filter { pairId == null || it.pairId == pairId }) }
        override fun lastRunPerPair() = flow { emit(runList.associateBy { it.pairId }) }
        override fun lastSuccessPerPair() = flow { emit(mapOf("p1" to now - 3 * 60_000, "p2" to now - 26 * hour)) }
        override suspend fun startRun(run: SyncRun) = 1L
        override suspend fun updateRun(run: SyncRun) = Unit
        override suspend fun log(events: List<SyncEvent>) = Unit
        override suspend fun clear() { events.value = emptyList() }
        override suspend fun prune(olderThan: Long) = Unit
        override suspend fun closeAbandonedRuns() = Unit
    }
    override val conflicts = object : ConflictRepository {
        override val conflicts = conflictList
        override suspend fun put(conflict: Conflict) = Unit
        override suspend fun remove(pairId: String, path: String) = conflictList.update { l -> l.filterNot { it.pairId == pairId && it.path == path } }
    }
    override val trash = object : TrashRepository {
        override val items = trashList
        override suspend fun add(item: TrashItem) = Unit
        override suspend fun remove(ids: List<Long>) = trashList.update { l -> l.filterNot { it.id in ids } }
        override suspend fun olderThan(time: Long) = trashList.value.filter { it.removedAt < time }
    }
    override val settings = object : SettingsRepository {
        override val settings = settingsState
        override suspend fun current() = settingsState.value
        override suspend fun update(change: (AppSettings) -> AppSettings) = settingsState.update(change)
    }
    override val secrets = object : SecretStore {
        val map = mutableMapOf<String, String>()
        var pin: String? = null
        override suspend fun get(key: String) = map[key]
        override suspend fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
        override suspend fun setPin(pin: String?) { this.pin = pin }
        override suspend fun checkPin(pin: String) = this.pin == pin
        override suspend fun hasPin() = pin != null
    }
    override val backup = object : BackupManager {
        override suspend fun export(out: OutputStream, password: String?) = out.write("{}".toByteArray())
        override suspend fun inspect(input: InputStream) = BackupSummary(2, 3, now, false)
        override suspend fun restore(input: InputStream, password: String?) = BackupSummary(2, 3, now, false)
    }
    override val remote = object : RemoteStorage {
        override suspend fun traits(root: RemoteRoot) = RemoteTraits(1, setOf("md5"), true, false, true)
        override suspend fun list(root: RemoteRoot, recursive: Boolean, withHashes: Boolean) = emptyList<Entry>()
        override suspend fun folders(account: Account, path: String): List<String> { delay(600); return if (path.count { it == '/' } > 2) emptyList() else listOf("Backups", "Documents", "Music", "Photos", "Work") }
        override suspend fun stat(root: RemoteRoot, path: String): Entry? = null
        override suspend fun sameContent(root: RemoteRoot, path: String, local: File): Boolean? = null
        override suspend fun upload(root: RemoteRoot, local: File, path: String, onProgress: (TransferProgress) -> Unit) = Entry(path, false)
        override suspend fun download(root: RemoteRoot, path: String, target: File, onProgress: (TransferProgress) -> Unit) = Entry(path, false)
        override suspend fun move(root: RemoteRoot, from: String, to: String) = Unit
        override suspend fun delete(root: RemoteRoot, path: String) = Unit
        override suspend fun makeDir(root: RemoteRoot, path: String) = Unit
        override suspend fun removeDir(root: RemoteRoot, path: String) = Unit
        override suspend fun quota(account: Account) = account.quota
        override suspend fun publicLink(root: RemoteRoot, path: String) = "https://example.com/s/abc"
        override suspend fun changeCursor(root: RemoteRoot): String? = null
        override suspend fun changedSince(root: RemoteRoot, cursor: String) = true
        override suspend fun setBandwidthLimit(kibPerSecond: Int) = Unit
        override suspend fun drainLog() = listOf("sample log line")
    }
    override val connector = object : AccountConnector {
        override val providers = listOf(
            ProviderSpec("gdrive", "Google Drive", ProviderGroup.CLOUD, AuthKind.OAUTH, "drive", hasNativeTrash = true, hasNativeVersions = true, supportsPermanentDelete = true, supportsSmartChanges = true, supportsCustomClientId = true),
            ProviderSpec("dropbox", "Dropbox", ProviderGroup.CLOUD, AuthKind.OAUTH, "dropbox", hasNativeTrash = true, supportsCustomClientId = true),
            ProviderSpec("nextcloud", "Nextcloud", ProviderGroup.SELF_HOSTED, AuthKind.NEXTCLOUD_LOGIN, "webdav", listOf(ProviderField("url", FieldKind.URL, "field_server_url", required = true)), hasNativeTrash = true),
            ProviderSpec("smb", "Windows share / NAS (SMB)", ProviderGroup.NETWORK, AuthKind.FORM, "smb", listOf(ProviderField("host", FieldKind.HOST, "field_server", required = true), ProviderField("user", FieldKind.TEXT, "field_user"), ProviderField("pass", FieldKind.PASSWORD, "field_password")), isLan = true),
        )
        override fun provider(id: String) = providers.find { it.id == id } ?: providers.first()
        override fun connect(spec: ProviderSpec, values: Map<String, String>, existing: Account?): Flow<ConnectStep> = flow {
            emit(ConnectStep.Working)
            delay(1200)
            val account = existing?.copy(status = AccountStatus.CONNECTED) ?: Account("a${System.nanoTime()}", spec.id, spec.displayName, "sample@example.com", values["host"].orEmpty())
            accounts.save(account)
            emit(ConnectStep.Done(account))
        }
        override suspend fun answer(value: String) = Unit
        override suspend fun disconnect(account: Account) = accounts.delete(account.id)
        override suspend fun setPairPassword(pairId: String, account: Account, remoteRoot: String, password: String?, encryptNames: Boolean) = Unit
        override suspend fun exportConfig() = "{}"
        override suspend fun importConfig(json: String) = Unit
    }
    override val sync = object : SyncController {
        override val state = MutableStateFlow(SyncState())
        override val conditions = MutableStateFlow(DeviceConditions(online = true, wifi = true, metered = false, ssid = "Home", batteryPercent = 72, storageAccess = true))
        override val nextRuns = MutableStateFlow(mapOf("p1" to now + hour, "p2" to now + 2 * hour))
        override fun syncNow(pairIds: List<String>, trigger: Trigger) {
            state.value = SyncState(SyncPhase.TRANSFERRING, "p1", trigger, listOf("p2"), 12, 48, 61_000_000, 240_000_000, 3_400_000, listOf(ActiveTransfer("2026/12/PXL_20261231_010455.mp4", true, 31_000_000, 82_000_000, 2_600_000), ActiveTransfer("2026/12/PXL_20261231_010512.jpg", true, 2_000_000, 4_700_000, 800_000)), now)
        }
        override fun cancel() { state.value = SyncState() }
        override suspend fun preview(pair: FolderPair): SyncPlan {
            delay(900)
            val e = Entry("Album/track.flac", false, 34_000_000, now)
            return SyncPlan(List(30) { Action.Download("Album $it/track.flac", e) } + List(4) { Action.DeleteLocal("Old/track $it.mp3", e) })
        }
        override suspend fun approve(pairId: String) = pairs.update(pairId) { it.copy(hold = null, reviewed = true) }
        override suspend fun restoreMissing(pairId: String) = pairs.update(pairId) { it.copy(hold = null) }
        override suspend fun resolve(conflict: Conflict, choice: ConflictChoice) = conflicts.remove(conflict.pairId, conflict.path)
        override suspend fun restoreFromTrash(items: List<TrashItem>) = trash.remove(items.map { it.id })
        override suspend fun emptyTrash(items: List<TrashItem>) = trash.remove(items.map { it.id })
        override fun blockers(pair: FolderPair) = buildList { if (!pair.enabled) add(Blocker.PAIR_OFF); if (pair.hold != null) add(Blocker.NEEDS_REVIEW) }
        override fun reschedule() = Unit
        override suspend fun createTestPair(accountId: String) = FolderPair("t1", "SyncPipit test", localRoot = "/storage/emulated/0/SyncPipit test", accountId = accountId, remoteRoot = "SyncPipit test").also { pairs.save(it) }
        override suspend fun sendWakeOnLan(macAddress: String, broadcastAddress: String, port: Int) = Unit
        override suspend fun exportLog(redactPaths: Boolean) = File(cache, "syncpipit.log").apply { writeText("log") }
    }
}
