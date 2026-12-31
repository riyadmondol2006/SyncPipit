package com.riyadm.syncpipit.sync

import com.riyadm.syncpipit.core.contract.RemoteTraits
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.model.*
import com.riyadm.syncpipit.core.plan.Action
import com.riyadm.syncpipit.sync.fs.PathFs
import com.riyadm.syncpipit.sync.run.PairRunner
import com.riyadm.syncpipit.sync.run.RunMode
import com.riyadm.syncpipit.sync.run.RunProgress
import com.riyadm.syncpipit.sync.run.RunReport
import com.riyadm.syncpipit.sync.run.RunRequest
import com.riyadm.syncpipit.sync.run.RunnerDeps
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

class PairRunnerTest {
    @get:Rule val temp = TemporaryFolder()

    private lateinit var device: File
    private lateinit var remote: FakeRemote
    private lateinit var pairs: FakePairs
    private lateinit var baseline: FakeBaseline
    private lateinit var runner: PairRunner
    private val activity = FakeActivity()
    private val conflicts = FakeConflicts()
    private val trash = FakeTrash()
    private val account = Account("a", "nas", "NAS")
    private val state = MutableStateFlow(SyncState())
    private var settings = AppSettings()
    private var provider: ProviderSpec? = null
    private var now = 1_800_000_000_000L

    @Before fun setUp() {
        device = temp.newFolder("device")
        remote = FakeRemote(temp.newFolder("remote"))
        use(FolderPair("p", "Docs", localRoot = device.path, accountId = "a", remoteRoot = "r"))
    }

    private var openFs: (FolderPair) -> com.riyadm.syncpipit.sync.fs.LocalFs = { PathFs(File(it.localRoot)) { now } }

    private fun use(pair: FolderPair) {
        pairs = FakePairs(pair)
        baseline = FakeBaseline(pairs)
        runner = PairRunner(
            RunnerDeps(remote, pairs, baseline, activity, conflicts, trash, openFs, { provider }, now = { now }, zone = { ZoneOffset.UTC }),
        )
    }

    private fun method(method: SyncMethod, change: (FolderPair) -> FolderPair = { it }) =
        use(change(FolderPair("p", "Docs", localRoot = device.path, accountId = "a", remoteRoot = "r", method = method, reviewed = true)))

    /** Files get an old, distinct time unless a test says otherwise. */
    private var clock = 1_700_000_000_000L
    private fun write(root: File, path: String, text: String, time: Long = clock.also { clock += 60_000 }) =
        File(root, path).apply { parentFile!!.mkdirs(); writeText(text); setLastModified(time) }

    private fun onDevice() = device.walkTopDown().filter { it.isFile }.map { it.relativeTo(device).path }.filterNot { it.startsWith(".syncpipit-trash") }.toSortedSet()
    private fun deviceTrash() = File(device, ".syncpipit-trash").walkTopDown().filter { it.isFile }.map { it.name }.toSortedSet()

    private fun sync(trigger: Trigger = Trigger.MANUAL, mode: RunMode = RunMode.Normal, paths: Set<String>? = null): RunReport = runBlocking {
        lateinit var report: RunReport
        now += 60_000
        runner.run(RunRequest(pairs.pairs.value.single(), account, settings, trigger, mode = mode, paths = paths), RunProgress(state)) { report = it }
        report
    }

    private fun failOn(op: String, path: String? = null, kind: ErrorKind = ErrorKind.ACCESS_DENIED) {
        remote.before = { o, p -> if (o == op && (path == null || p == path)) throw SyncException(kind, "$o $p") }
    }

    // --- When a guess would be wrong, and when one side is full ----------------------------------------------------

    @Test fun `files that only look like a rename are not mixed up`() {
        write(device, "burst1.jpg", "AAAA", time = 1_700_000_000_000L)
        sync()
        File(device, "burst1.jpg").delete()
        write(device, "burst2.jpg", "BBBB", time = 1_700_000_000_000L)
        sync()
        assertEquals("BBBB", File(remote.dir, "burst2.jpg").readText())
        File(remote.dir, "burst2.jpg").delete()
        write(remote.dir, "burst3.jpg", "CCCC", time = 1_700_000_000_000L)
        sync()
        assertEquals("CCCC", File(device, "burst3.jpg").readText())
    }

    @Test fun `a full account stops uploads but not downloads`() {
        settings = settings.copy(parallelUploads = false)
        repeat(5) { write(device, "up$it.txt", "content $it") }
        repeat(5) { write(remote.dir, "down$it.txt", "other content $it") }
        failOn("upload", kind = ErrorKind.QUOTA_FULL)
        val report = sync()
        assertEquals(RunResult.FAILED, report.run.result)
        assertEquals(ErrorKind.QUOTA_FULL, report.problem!!.kind)
        assertEquals(5, report.run.downloaded)
        assertEquals("one attempt is enough to know", 1, remote.calls.count { it.startsWith("upload") })
        remote.before = { _, _ -> }
        assertEquals(5, sync().run.uploaded)
    }

    @Test fun `trash remembers the folder it came from`() {
        write(remote.dir, "a.txt", "old")
        sync()
        write(remote.dir, "a.txt", "newer text")
        sync()
        val item = trash.items.value.single { it.onDevice }
        assertEquals(listOf(device.path, "a", "r"), listOf(item.localRoot, item.accountId, item.remoteRoot))
    }

    // --- The basics -----------------------------------------------------------------------------------------------

    @Test fun `both sides end up the same and the second run is quiet`() {
        write(device, "a.txt", "from device")
        write(remote.dir, "Sub/b.txt", "from remote")
        val first = sync()
        assertEquals(RunResult.SUCCESS, first.run.result)
        assertEquals(1 to 1, first.run.uploaded to first.run.downloaded)
        assertEquals(sortedSetOf("Sub/b.txt", "a.txt"), onDevice())
        assertEquals(onDevice(), remote.names())
        assertEquals(remote.file("Sub/b.txt").lastModified(), File(device, "Sub/b.txt").lastModified())

        remote.calls.clear()
        val second = sync(Trigger.SCHEDULE)
        assertEquals(RunResult.SUCCESS, second.run.result)
        assertEquals(listOf("list "), remote.calls)
        assertFalse("nothing left behind", File(device, ".syncpipit-trash").exists())
    }

    @Test fun `quiet scheduled runs leave no lines in the activity list`() {
        write(device, "a.txt", "x")
        sync()
        sync() // adopts what the first run created
        activity.events.clear()
        sync(Trigger.SCHEDULE)
        assertTrue(activity.events.toString(), activity.events.isEmpty())
        assertEquals(RunResult.SUCCESS, activity.runs.value.last().result)
    }

    @Test fun `a rename on the device becomes a move on the service`() {
        write(device, "Old/a.txt", "content")
        sync()
        File(device, "New").mkdirs()
        File(device, "Old/a.txt").renameTo(File(device, "New/b.txt"))
        remote.calls.clear()
        sync()
        assertEquals(sortedSetOf("New/b.txt"), remote.names())
        assertTrue(remote.calls.contains("move Old/a.txt"))
        assertTrue(remote.calls.none { it.startsWith("upload") })
        assertEquals(setOf("New/b.txt"), baseline.rows.values.filterNot { it.isDir }.map { it.path }.toSet())
    }

    @Test fun `a move the service refuses becomes an upload`() {
        write(device, "a.txt", "content")
        sync()
        File(device, "a.txt").renameTo(File(device, "b.txt"))
        failOn("move", "a.txt")
        sync()
        assertEquals(sortedSetOf("a.txt", "b.txt"), remote.names())
        remote.before = { _, _ -> }
        sync()
        assertEquals(sortedSetOf("b.txt"), remote.names())
        assertEquals("content", remote.file("b.txt").readText())
    }

    private fun ignoringCase(canMove: Boolean = true) {
        remote.ignoresCase = true
        remote.traits = remote.traits.copy(caseInsensitive = true, canServerSideMove = canMove)
    }

    @Test fun `a folder that only changes its case loses nothing on a service that ignores case`() {
        for (canMove in listOf(true, false)) {
            ignoringCase(canMove)
            // Alike in size and time, so a move cannot tell which is which.
            repeat(3) { write(device, "Photos/$it.jpg", "content $it", time = 1_700_000_000_000L) }
            sync()
            File(device, "Photos").renameTo(File(device, "photos"))
            repeat(4) { sync() }
            assertEquals(sortedSetOf("photos/0.jpg", "photos/1.jpg", "photos/2.jpg"), onDevice())
            assertEquals(listOf("content 0", "content 1", "content 2"), remote.names().map { remote.file(it).readText() })
            assertTrue("nothing went to the trash", trash.items.value.isEmpty())
            remote.calls.clear()
            sync()
            assertEquals("and it stays quiet", listOf("list "), remote.calls)
            device.listFiles()!!.forEach { it.deleteRecursively() }
            remote.dir.listFiles()!!.forEach { it.deleteRecursively() }
            baseline.rows.clear()
        }
    }

    @Test fun `an edited file with another case replaces its old version on a service that ignores case`() {
        for (method in listOf(SyncMethod.TWO_WAY, SyncMethod.UPLOAD_ONLY, SyncMethod.UPLOAD_MIRROR)) {
            method(method)
            ignoringCase()
            write(device, "a.txt", "one")
            sync()
            File(device, "a.txt").delete()
            write(device, "A.txt", "two!")
            repeat(3) { sync() }
            assertEquals(method.name, "two!", remote.file("a.txt").readText())
            assertEquals(method.name, "two!", device.listFiles()!!.single { it.isFile }.readText())
            assertEquals(method.name, listOf("one"), trash.items.value.map { remote.file(it.trashPath).readText() })
            device.listFiles()!!.forEach { it.deleteRecursively() }
            remote.dir.listFiles()!!.forEach { it.deleteRecursively() }
            trash.items.value = emptyList()
        }
    }

    // --- Losing a listing must not lose files ---------------------------------------------------------------------

    @Test fun `a missing device folder is an error and deletes nothing`() {
        write(device, "a.txt", "x")
        sync()
        device.deleteRecursively()
        val report = sync()
        assertEquals(RunResult.FAILED, report.run.result)
        assertEquals(ErrorKind.LOCAL_FOLDER_MISSING, report.run.error!!.kind)
        assertEquals(sortedSetOf("a.txt"), remote.names())
        assertEquals(1, baseline.rows.size)
    }

    @Test fun `a missing remote folder is an error once something was synced`() {
        write(device, "a.txt", "x")
        sync()
        remote.dir.deleteRecursively()
        assertEquals(ErrorKind.REMOTE_FOLDER_MISSING, sync().run.error!!.kind)
        assertEquals(sortedSetOf("a.txt"), onDevice())
    }

    @Test fun `a missing remote folder is created before the first sync`() {
        remote.dir.deleteRecursively()
        write(device, "a.txt", "x")
        assertEquals(RunResult.SUCCESS, sync().run.result)
        assertEquals(sortedSetOf("a.txt"), remote.names())
    }

    @Test fun `a listing that fails changes nothing`() {
        write(device, "a.txt", "x")
        sync()
        File(device, "a.txt").delete()
        failOn("list", kind = ErrorKind.TIMEOUT)
        val report = sync()
        assertEquals(RunResult.FAILED, report.run.result)
        assertTrue(report.retry)
        assertEquals(sortedSetOf("a.txt"), remote.names())
    }

    @Test fun `an unreadable folder is left alone on both sides`() {
        write(device, "Private/a.txt", "x")
        write(device, "b.txt", "x")
        sync()
        val folder = File(device, "Private")
        assertTrue(folder.setReadable(false) && folder.setExecutable(false))
        try {
            org.junit.Assume.assumeTrue("not running as root", folder.list() == null)
            sync()
            assertEquals(sortedSetOf("Private/a.txt", "b.txt"), remote.names())
        } finally {
            folder.setReadable(true)
            folder.setExecutable(true)
        }
    }

    // --- Interruptions --------------------------------------------------------------------------------------------

    @Test fun `killed between transfer and baseline, the next run adopts instead of duplicating`() {
        write(device, "a.txt", "device version")
        sync()
        write(device, "a.txt", "device version 2")
        write(remote.dir, "b.txt", "remote")
        baseline.beforePut = { throw Error("killed") }
        assertTrue(runCatching { sync() }.isFailure)
        assertEquals("device version 2", remote.file("a.txt").readText())
        baseline.beforePut = {}
        remote.calls.clear()
        val report = sync()
        assertEquals(RunResult.SUCCESS, report.run.result)
        assertEquals(0 to 0, report.run.uploaded to report.run.downloaded)
        assertEquals("no conflict copies", sortedSetOf("a.txt", "b.txt"), onDevice())
        assertEquals(onDevice(), remote.names())
    }

    @Test fun `cancelling keeps what is finished and resumes`() = runBlocking {
        settings = settings.copy(parallelUploads = false)
        repeat(4) { write(device, "f$it.txt", "content $it") }
        val reached = CompletableDeferred<Unit>()
        remote.before = { op, path -> if (op == "upload" && path == "f2.txt") { reached.complete(Unit); awaitCancellation() } }
        lateinit var report: RunReport
        val job = launch(Dispatchers.IO) {
            runner.run(RunRequest(pairs.pairs.value.single(), account, settings, Trigger.MANUAL), RunProgress(state)) { report = it }
        }
        reached.await()
        job.cancelAndJoin()
        assertEquals(RunResult.CANCELLED, report.run.result)
        assertFalse(report.retry)
        assertEquals(setOf("f0.txt", "f1.txt"), baseline.rows.keys.toSet())
        remote.before = { _, _ -> }
        assertEquals(2, sync().run.uploaded)
    }

    @Test fun `editing the pair during a run stops it without writing its rows`() {
        write(device, "a.txt", "x")
        remote.before = { op, _ -> if (op == "upload") pairs.update("p") { it.copy(remoteRoot = "elsewhere") } }
        val report = sync()
        assertEquals(RunResult.CANCELLED, report.run.result)
        assertTrue(baseline.rows.isEmpty())
    }

    @Test fun `starting over during a run voids what the run still finishes`() {
        write(device, "a.txt", "x")
        remote.before = { op, _ -> if (op == "upload") pairs.startOver("p") }
        assertEquals(RunResult.CANCELLED, sync().run.result)
        assertTrue(baseline.rows.isEmpty())
    }

    // --- Files that change meanwhile ------------------------------------------------------------------------------

    @Test fun `a device file edited before its delete survives`() {
        write(device, "a.txt", "x")
        write(device, "keep.txt", "x")
        sync()
        remote.file("a.txt").delete()
        write(remote.dir, "new.txt", "triggers a transfer first")
        remote.before = { op, _ -> if (op == "download") write(device, "a.txt", "edited just now") }
        val report = sync()
        assertEquals("edited just now", File(device, "a.txt").readText())
        assertTrue(report.retry)
        remote.before = { _, _ -> }
        sync()
        assertEquals("edited just now", remote.file("a.txt").readText())
    }

    @Test fun `a remote file edited before it is replaced survives`() {
        write(device, "a.txt", "one")
        sync()
        write(device, "a.txt", "two!")
        remote.before = { op, path -> if (op == "stat" && path == "a.txt") write(remote.dir, "a.txt", "someone else's edit") }
        sync()
        assertEquals("someone else's edit", remote.file("a.txt").readText())
        remote.before = { _, _ -> }
        sync()
        assertEquals("both versions exist", 2, remote.names().size)
        assertEquals(onDevice(), remote.names())
    }

    @Test fun `two phones that create the same file at once keep both`() {
        write(device, "notes.txt", "this phone")
        remote.before = { op, _ -> if (op == "upload") write(remote.dir, "notes.txt", "the other phone") }
        assertTrue(sync().retry)
        remote.before = { _, _ -> }
        assertEquals("the other phone", remote.file("notes.txt").readText())
        sync()
        assertEquals(setOf("this phone", "the other phone"), remote.names().map { remote.file(it).readText() }.toSet())
        assertEquals(onDevice(), remote.names())
    }

    @Test fun `a device file edited while its new version downloads is not overwritten`() {
        write(device, "a.txt", "one")
        sync()
        write(remote.dir, "a.txt", "remote two")
        remote.after = { op, _ -> if (op == "download") write(device, "a.txt", "device edit") }
        sync()
        assertEquals("device edit", File(device, "a.txt").readText())
    }

    @Test fun `a file that changes during its upload is sent again and causes no conflict`() {
        write(device, "a.txt", "one")
        remote.after = { op, _ -> if (op == "upload") write(device, "a.txt", "two") }
        sync()
        remote.after = { _, _ -> }
        val report = sync()
        assertEquals(1, report.run.uploaded)
        assertEquals("two", remote.file("a.txt").readText())
        assertEquals(sortedSetOf("a.txt"), onDevice())
    }

    @Test fun `a file written a moment ago is waited for`() {
        write(device, "a.txt", "fresh", time = now + 60_000 - 500)
        assertEquals(1, sync().run.uploaded)
    }

    // --- Failures -------------------------------------------------------------------------------------------------

    @Test fun `one failing file does not stop the others`() {
        repeat(5) { write(device, "f$it.txt", "content $it") }
        failOn("upload", "f2.txt")
        val report = sync()
        assertEquals(RunResult.PARTIAL, report.run.result)
        assertEquals(4 to 1, report.run.uploaded to report.run.failed)
        assertFalse("access denied will not fix itself", report.retry)
        assertFalse(baseline.rows.containsKey("f2.txt"))
        assertEquals("f2.txt", activity.events.single { it.type == EventType.ERROR }.path)
    }

    @Test fun `a full account stops the uploads and is named as the reason`() {
        settings = settings.copy(parallelUploads = false)
        repeat(5) { write(device, "f$it.txt", "content $it") }
        failOn("upload", "f1.txt", ErrorKind.QUOTA_FULL)
        val report = sync()
        assertEquals(RunResult.FAILED, report.run.result)
        assertEquals(ErrorKind.QUOTA_FULL, report.run.error!!.kind)
        assertEquals(setOf("f0.txt"), baseline.rows.keys.toSet())
        assertEquals(2, remote.calls.count { it.startsWith("upload") })
    }

    @Test fun `a file that does not fit on the device keeps neither uploads nor smaller files from syncing`() {
        openFs = { pair -> object : com.riyadm.syncpipit.sync.fs.LocalFs by PathFs(File(pair.localRoot), now = { now }) { override fun freeBytes() = 60L * 1024 * 1024 } }
        use(pairs.get())
        settings = settings.copy(parallelDownloads = false, parallelUploads = false)
        java.io.RandomAccessFile(File(remote.dir, "a huge film.mp4"), "rw").use { it.setLength(100L * 1024 * 1024) }
        write(remote.dir, "small.txt", "fits")
        repeat(5) { write(device, "photo$it.jpg", "content $it") }
        val report = sync()
        assertEquals(RunResult.PARTIAL, report.run.result)
        assertEquals(ErrorKind.DEVICE_FULL, report.problem!!.kind)
        assertEquals(5, report.run.uploaded)
        assertEquals("fits", File(device, "small.txt").readText())
    }

    @Test fun `a service that keeps timing out ends the run`() {
        repeat(40) { write(device, "f$it.txt", "content $it") }
        failOn("upload", kind = ErrorKind.TIMEOUT)
        val report = sync()
        assertEquals(RunResult.FAILED, report.run.result)
        assertTrue(report.retry)
        assertTrue(remote.calls.count { it.startsWith("upload") } < 20)
    }

    @Test fun `the old copy stays while its renamed copy could not be sent`() {
        remote.traits = remote.traits.copy(canServerSideMove = false)
        write(device, "old.txt", "precious")
        write(device, "other.txt", "x")
        sync()
        File(device, "old.txt").renameTo(File(device, "new.txt"))
        failOn("upload", "new.txt")
        sync()
        assertTrue("old.txt" in remote.names())
        remote.before = { _, _ -> }
        sync()
        assertEquals(sortedSetOf("new.txt", "other.txt"), remote.names())
    }

    @Test fun `a short upload is not recorded and the previous version comes back`() {
        write(device, "a.txt", "version one")
        sync()
        write(device, "a.txt", "version two, longer")
        remote.after = { op, path -> if (op == "upload") remote.file(path).writeText("ver") }
        val report = sync()
        assertEquals(ErrorKind.VERIFY_FAILED, report.problem!!.kind)
        assertEquals("version one", remote.file("a.txt").readText())
        assertTrue("its trash entry is gone again", trash.items.value.isEmpty())
        remote.after = { _, _ -> }
        sync()
        assertEquals("version two, longer", remote.file("a.txt").readText())
        assertEquals("no conflict copy", 1, remote.names().size)
    }

    @Test fun `a failed download never reaches the synced folder`() {
        write(device, "a.txt", "version one")
        sync()
        write(remote.dir, "a.txt", "version two, longer")
        remote.after = { op, _ ->
            if (op == "download") {
                File(device, ".syncpipit-trash/incoming").listFiles()!!.single().writeText("ver")
                throw SyncException(ErrorKind.VERIFY_FAILED, "short")
            }
        }
        assertEquals(ErrorKind.VERIFY_FAILED, sync().problem!!.kind)
        assertEquals("version one", File(device, "a.txt").readText())
        assertFalse(File(device, ".syncpipit-trash").exists())
    }

    // --- Guard and review -----------------------------------------------------------------------------------------

    private fun wipeHalf() {
        repeat(30) { write(device, "f$it.txt", "content number $it") }
        sync()
        repeat(15) { File(device, "f$it.txt").delete() }
    }

    @Test fun `too many deletes are withheld while safe work goes on`() {
        wipeHalf()
        write(device, "new.txt", "still synced")
        val report = sync(Trigger.SCHEDULE)
        assertEquals(RunResult.HELD, report.run.result)
        assertEquals(HoldReason.MASS_DELETE, report.newHold!!.reason)
        assertEquals(15, pairs.get().hold!!.deletes)
        assertEquals(31, remote.names().size)
        assertNull("told only once", sync().newHold)
    }

    @Test fun `approving runs the deletes, but not many more than were shown`() {
        wipeHalf()
        sync()
        (15 until 30).forEach { File(device, "f$it.txt").delete() }
        write(device, "one.txt", "left")
        assertEquals(RunResult.HELD, sync(mode = RunMode.Approved(15)).run.result)
        assertEquals(31, remote.names().size)
        assertEquals(RunResult.SUCCESS, sync(mode = RunMode.Approved(30)).run.result)
        assertEquals(sortedSetOf("one.txt"), remote.names())
        assertNull(pairs.get().hold)
    }

    @Test fun `rejecting copies the missing files back`() {
        wipeHalf()
        sync()
        val report = sync(mode = RunMode.RestoreMissing)
        assertEquals(15, report.run.downloaded)
        assertEquals(30, onDevice().size)
        assertNull(pairs.get().hold)
        assertEquals(RunResult.SUCCESS, sync().run.result)
        assertEquals(30, remote.names().size)
    }

    @Test fun `rejecting works for a mirror too`() {
        method(SyncMethod.UPLOAD_MIRROR)
        wipeHalf()
        assertEquals(RunResult.HELD, sync().run.result)
        sync(mode = RunMode.RestoreMissing)
        assertEquals(30, onDevice().size)
        assertEquals(30, remote.names().size)
    }

    @Test fun `copying back never leaves the folder`() {
        device = File(temp.newFolder("phone"), "device").apply { mkdirs() }
        method(SyncMethod.UPLOAD_MIRROR) { it.copy(excludeHidden = false) }
        write(temp.root, "planted.txt", "hostile")
        write(remote.dir, "missing.txt", "fine")
        remote.claims = listOf("../planted.txt")
        assertEquals(HoldReason.SOURCE_EMPTY, sync().newHold!!.reason)
        val report = sync(mode = RunMode.RestoreMissing)
        assertEquals(sortedSetOf("missing.txt"), onDevice())
        assertFalse(File(device.parentFile, "planted.txt").exists())
        assertEquals(1, report.run.skipped)
    }

    @Test fun `rejecting stays in force when copying back is interrupted`() {
        for (kind in listOf(ErrorKind.FILE_CHANGED, ErrorKind.NO_NETWORK)) {
            method(SyncMethod.UPLOAD_MIRROR)
            wipeHalf()
            sync(Trigger.SCHEDULE)
            val all = remote.names()
            // Few enough are left then to pass the guard.
            failOn("download", "f7.txt", kind)
            assertTrue(sync(mode = RunMode.RestoreMissing).retry)
            remote.before = { _, _ -> }
            assertFalse(File(device, "f7.txt").exists())
            sync(Trigger.RETRY)
            assertEquals("the user has not agreed to any delete", all, remote.names())
            assertNotNull(pairs.get().hold)
            sync(mode = RunMode.RestoreMissing)
            assertEquals(all, onDevice())
            assertNull(pairs.get().hold)
        }
    }

    @Test fun `an unreviewed mirror only adds`() {
        method(SyncMethod.UPLOAD_MIRROR) { it.copy(reviewed = false) }
        write(device, "a.txt", "mine")
        write(remote.dir, "theirs.txt", "not mine")
        val report = sync(Trigger.SCHEDULE)
        assertEquals(HoldReason.NOT_REVIEWED, report.newHold!!.reason)
        assertEquals(sortedSetOf("a.txt", "theirs.txt"), remote.names())
    }

    @Test fun `a hold goes away when its cause does`() {
        wipeHalf()
        sync()
        repeat(15) { write(device, "f$it.txt", "content number $it", remote.file("f$it.txt").lastModified()) }
        assertEquals(RunResult.SUCCESS, sync().run.result)
        assertNull(pairs.get().hold)
    }

    @Test fun `preview shows the removals and changes nothing`() = runBlocking {
        method(SyncMethod.UPLOAD_MIRROR) { it.copy(reviewed = false) }
        write(device, "a.txt", "mine")
        write(remote.dir, "theirs.txt", "not mine")
        val plan = runner.preview(pairs.get(), account, settings, false)
        assertEquals(listOf("a.txt"), plan.uploads.map { it.path })
        assertEquals("shown as waiting for a decision", listOf("theirs.txt"), plan.withheld.map { it.path })
        assertEquals(HoldReason.NOT_REVIEWED, plan.hold)
        assertEquals(sortedSetOf("theirs.txt"), remote.names())
        assertTrue(baseline.rows.isEmpty())
    }

    @Test fun `preview of moved folders does not use the old baseline`() = runBlocking {
        repeat(3) { write(device, "f$it.txt", "content $it") }
        sync()
        val empty = temp.newFolder("other")
        val plan = runner.preview(pairs.get().copy(localRoot = empty.path), account, settings, false)
        assertTrue(plan.actions.all { it is Action.Download })
    }

    // --- Trash ----------------------------------------------------------------------------------------------------

    @Test fun `deleted and replaced files can be restored on both sides`() = runBlocking {
        write(device, "deleted-remotely.txt", "D")
        write(device, "deleted-here.txt", "R")
        write(device, "Sub/edited.txt", "old text")
        sync()
        remote.file("deleted-remotely.txt").delete()
        File(device, "deleted-here.txt").delete()
        write(remote.dir, "Sub/edited.txt", "new text")
        sync()
        assertEquals(sortedSetOf("Sub/edited.txt"), onDevice())
        assertEquals(sortedSetOf("deleted-remotely.txt", "edited.txt"), deviceTrash())
        assertEquals(sortedSetOf("deleted-here.txt"), remote.trash())
        assertEquals(3, trash.items.value.size)

        now += 1_000
        runner.restore(pairs.get(), account, settings, trash.items.value)
        assertEquals("old text", File(device, "Sub/edited.txt").readText())
        assertEquals("R", remote.file("deleted-here.txt").readText())
        assertEquals("the version that was there went to the trash", listOf("Sub/edited.txt"), trash.items.value.map { it.originalPath })
        sync()
        assertEquals(sortedSetOf("Sub/edited.txt", "deleted-here.txt", "deleted-remotely.txt"), onDevice())
        assertEquals(onDevice(), remote.names())
        assertEquals("old text", remote.file("Sub/edited.txt").readText())
    }

    @Test fun `what is moved to the trash is in the list even if the app is killed right then`() {
        write(device, "a.txt", "old")
        sync()
        write(device, "a.txt", "newer")
        remote.after = { op, _ -> if (op == "move") throw Error("killed") }
        assertTrue(runCatching { sync() }.isFailure)
        assertEquals("old", remote.file(trash.items.value.single().trashPath).readText())
        remote.after = { _, _ -> }
        sync()
        assertEquals("newer", remote.file("a.txt").readText())
        // A move that was refused leaves no entry behind.
        write(device, "a.txt", "newest!")
        failOn("move")
        sync()
        assertEquals(1, trash.items.value.size)
    }

    @Test fun `restoring several versions of one file loses none of them`() = runBlocking {
        for (version in listOf("one", "two!", "three")) {
            write(device, "a.txt", version)
            sync()
        }
        assertEquals(2, trash.items.value.size)
        now += 60_000
        runner.restore(pairs.get(), account, settings, trash.items.value)
        val left = remote.dir.walkTopDown().filter { it.isFile }.map { it.readText() }.toList()
        assertEquals(listOf("one", "three", "two!"), left.sorted())
        assertEquals(trash.items.value.size, trash.items.value.map { it.trashPath }.toSet().size)
        assertTrue(trash.items.value.all { remote.file(it.trashPath).exists() })
    }

    @Test fun `purging removes the files and their folders`() = runBlocking {
        write(device, "Sub/a.txt", "x")
        write(device, "b.txt", "x")
        sync()
        remote.file("Sub/a.txt").delete()
        File(device, "b.txt").delete()
        sync()
        runner.purge(pairs.get(), account, settings, trash.items.value)
        assertTrue(trash.items.value.isEmpty())
        assertFalse(File(device, ".syncpipit-trash").exists())
        assertFalse(remote.file(".syncpipit-trash").exists())
    }

    @Test fun `restoring something that is gone says so and drops it from the list`() = runBlocking {
        write(device, "a.txt", "x")
        sync()
        remote.file("a.txt").delete()
        sync()
        File(device, ".syncpipit-trash").deleteRecursively()
        val error = runCatching { runner.restore(pairs.get(), account, settings, trash.items.value) }.exceptionOrNull()
        assertEquals(ErrorKind.FILE_CHANGED, (error as SyncException).error.kind)
        assertTrue(trash.items.value.isEmpty())
    }

    @Test fun `a service with its own recycle bin and versions is left to it`() {
        provider = ProviderSpec("nas", "NAS", ProviderGroup.CLOUD, AuthKind.FORM, "x", hasNativeTrash = true, hasNativeVersions = true)
        write(device, "a.txt", "x")
        write(device, "b.txt", "x")
        sync()
        File(device, "a.txt").delete()
        write(device, "b.txt", "xy")
        sync()
        assertTrue(trash.items.value.isEmpty())
        assertTrue(remote.calls.contains("delete a.txt"))
        assertEquals("xy", remote.file("b.txt").readText())
    }

    @Test fun `with the trash off nothing is kept`() {
        settings = settings.copy(safety = SafetySettings(localTrash = false, remoteTrash = false))
        write(device, "a.txt", "x")
        write(device, "b.txt", "x")
        sync()
        File(device, "a.txt").delete()
        remote.file("b.txt").delete()
        sync()
        assertTrue(onDevice().isEmpty() && remote.names().isEmpty())
        assertFalse(File(device, ".syncpipit-trash").exists() || remote.file(".syncpipit-trash").exists())
    }

    // --- Then delete ----------------------------------------------------------------------------------------------

    @Test fun `the source goes only after its upload worked`() {
        method(SyncMethod.UPLOAD_THEN_DELETE)
        write(device, "ok.jpg", "1")
        write(device, "fails.jpg", "22")
        failOn("upload", "fails.jpg")
        sync()
        assertEquals(sortedSetOf("fails.jpg"), onDevice())
        assertEquals(sortedSetOf("ok.jpg"), remote.names())
        assertTrue(baseline.rows.getValue("ok.jpg").moved)
        remote.before = { _, _ -> }
        sync()
        assertEquals(sortedSetOf("fails.jpg", "ok.jpg"), remote.names())
        assertTrue(onDevice().isEmpty())
    }

    @Test fun `the source waits for its delay`() {
        method(SyncMethod.UPLOAD_THEN_DELETE) { it.copy(deleteDelayDays = 7) }
        write(device, "a.jpg", "1")
        sync()
        now += 6 * DAY
        sync()
        assertEquals(sortedSetOf("a.jpg"), onDevice())
        now += DAY
        sync()
        assertTrue(onDevice().isEmpty())
        assertEquals(sortedSetOf("a.jpg"), remote.names())
        sync()
        assertEquals("the copy stays", sortedSetOf("a.jpg"), remote.names())
    }

    @Test fun `the source stays when the copy vanished right before the delete`() {
        method(SyncMethod.UPLOAD_THEN_DELETE) { it.copy(deleteDelayDays = 1) }
        write(device, "a.jpg", "1")
        sync()
        now += 2 * DAY
        remote.before = { op, _ -> if (op == "stat") remote.file("a.jpg").delete() }
        sync()
        assertEquals(sortedSetOf("a.jpg"), onDevice())
    }

    @Test fun `download then delete empties the remote folder`() {
        method(SyncMethod.DOWNLOAD_THEN_DELETE)
        write(remote.dir, "a.jpg", "1")
        sync()
        assertEquals(sortedSetOf("a.jpg"), onDevice())
        assertTrue(remote.names().isEmpty())
        sync()
        assertEquals(sortedSetOf("a.jpg"), onDevice())
    }

    @Test fun `a new file with the name of a moved one leaves the moved one alone`() {
        method(SyncMethod.UPLOAD_THEN_DELETE)
        write(device, "Voice 1.m4a", "first recording")
        sync()
        write(device, "Voice 1.m4a", "second")
        sync(); sync()
        assertTrue(onDevice().isEmpty())
        assertEquals(setOf("first recording", "second"), remote.names().map { remote.file(it).readText() }.toSet())
        assertEquals("first recording", remote.file("Voice 1.m4a").readText())
        assertTrue("nothing was replaced", trash.items.value.isEmpty())
    }

    // --- Conflicts ------------------------------------------------------------------------------------------------

    private fun conflicting() {
        write(device, "Sub/a.txt", "base")
        sync()
        write(device, "Sub/a.txt", "device edit")
        write(remote.dir, "Sub/a.txt", "remote edit!")
    }

    @Test fun `keep both leaves two files on both sides`() {
        conflicting()
        val report = sync()
        assertEquals(1, report.newConflicts)
        assertEquals(2, onDevice().size)
        assertEquals(onDevice(), remote.names())
        assertEquals("remote edit!", File(device, "Sub/a.txt").readText())
        assertEquals("device edit", remote.file(remote.names().first { "conflict" in it }).readText())
        assertEquals(0, sync().run.conflicts)
    }

    @Test fun `each decision about a conflict is carried out`() {
        for (choice in ConflictChoice.entries) {
            device.deleteRecursively(); device.mkdirs()
            remote.dir.deleteRecursively(); remote.dir.mkdirs()
            method(SyncMethod.TWO_WAY) { it.copy(conflictPolicy = ConflictPolicy.ASK) }
            conflicting()
            assertEquals(1, sync().newConflicts)
            assertEquals("known already", 0, sync().newConflicts)
            assertEquals("device edit" to "remote edit!", File(device, "Sub/a.txt").readText() to remote.file("Sub/a.txt").readText())
            val report = sync(mode = RunMode.Resolve(choice), paths = setOf("Sub/a.txt"))
            assertNull(choice.name, report.problem)
            assertTrue(conflicts.conflicts.value.isEmpty())
            val wanted = if (choice == ConflictChoice.KEEP_DEVICE) "device edit" else "remote edit!"
            assertEquals(choice.name, wanted to wanted, File(device, "Sub/a.txt").readText() to remote.file("Sub/a.txt").readText())
            assertEquals(choice.name, if (choice == ConflictChoice.KEEP_BOTH) 2 else 1, onDevice().size)
            assertEquals(onDevice(), remote.names())
            assertEquals(0, sync().run.conflicts)
        }
    }

    // --- Instant runs ---------------------------------------------------------------------------------------------

    @Test fun `an instant run sends only the given files and lists nothing`() {
        write(device, "old.txt", "x")
        sync()
        write(device, "new.txt", "n")
        write(device, "later.txt", "l")
        File(device, "old.txt").delete()
        remote.calls.clear()
        val report = sync(Trigger.INSTANT, paths = setOf("new.txt", "old.txt"))
        assertEquals(1, report.run.uploaded)
        assertEquals("deletes wait for a full run", sortedSetOf("new.txt", "old.txt"), remote.names())
        assertTrue(remote.calls.none { it.startsWith("list") })
    }

    @Test fun `an instant run never replaces another file in a date folder`() {
        method(SyncMethod.UPLOAD_ONLY) { it.copy(dateFolderTemplate = "{yyyy}/{MM}") }
        val time = 1_700_000_000_000L // 2023-11
        write(device, "A/img.jpg", "first camera", time)
        sync()
        write(remote.dir, "2023/11/other.jpg", "another phone", time)
        write(device, "B/img.jpg", "second camera", time)
        write(device, "B/other.jpg", "this phone", time)
        sync(Trigger.INSTANT, paths = setOf("B/img.jpg", "B/other.jpg"))
        assertEquals(sortedSetOf("2023/11/img (2).jpg", "2023/11/img.jpg", "2023/11/other (2).jpg", "2023/11/other.jpg"), remote.names())
        assertEquals("another phone", remote.file("2023/11/other.jpg").readText())
    }

    // --- Change detection -----------------------------------------------------------------------------------------

    @Test fun `the remote scan is skipped only while nothing changed`() {
        remote.cursor = "c1"
        write(device, "a.txt", "x")
        sync(); sync()
        remote.calls.clear()
        sync()
        assertTrue(remote.calls.toString(), remote.calls.isEmpty())

        remote.cursor = "c2"
        write(remote.dir, "b.txt", "new on the service")
        assertEquals(1, sync().run.downloaded)
        sync()
        remote.calls.clear()
        write(device, "c.txt", "new on the device")
        assertEquals(1, sync().run.uploaded)
        assertTrue("list " in remote.calls)
        sync()

        remote.calls.clear()
        pairs.pairs.value = listOf(pairs.get().copy(excludePatterns = listOf("*.bak")))
        sync()
        assertTrue("other rules need another look", "list " in remote.calls)
        remote.calls.clear()
        now += 25 * 3_600_000L
        sync()
        assertTrue("once a day regardless", "list " in remote.calls)
    }

    @Test fun `local changes are found without the service`() = runBlocking {
        write(device, "a.txt", "x")
        assertTrue("nothing before the first full run", runner.localChanges(pairs.get(), settings).isEmpty())
        sync()
        write(device, "a.txt", "xy")
        write(device, "Sub/b.txt", "x")
        write(device, "c.tmp", "excluded")
        remote.calls.clear()
        assertEquals(setOf("a.txt", "Sub/b.txt"), runner.localChanges(pairs.get(), settings))
        assertTrue(remote.calls.isEmpty())
    }

    // --- Services without times or hashes -------------------------------------------------------------------------

    @Test fun `a service that sets its own times does not cause transfers in circles`() {
        remote.traits = RemoteTraits(null, emptySet(), canServerSideMove = false, caseInsensitive = true, storesEmptyDirs = false)
        write(device, "Sub/a.txt", "x")
        write(remote.dir, "b.txt", "y")
        sync()
        val second = sync()
        assertEquals(0 to 0, second.run.uploaded to second.run.downloaded)
        write(device, "Sub/a.txt", "xx")
        assertEquals(1, sync().run.uploaded)
        assertEquals("xx", remote.file("Sub/a.txt").readText())
    }

    @Test fun `a service that rewrites files on arrival causes neither failures nor repeats`() {
        method(SyncMethod.UPLOAD_THEN_DELETE) { it.copy(deleteDelayDays = 1) }
        remote.rewrites = { it.endsWith(".docx") }
        write(device, "a.docx", "text")
        assertEquals(1, sync().run.uploaded)
        assertEquals(0, sync().run.uploaded)
        now += DAY
        sync()
        assertTrue(onDevice().isEmpty())
        assertEquals("text+", remote.file("a.docx").readText())
    }

    @Test fun `a deleted folder with ignored files in it does not come back`() {
        settings = settings.copy(excludePatterns = listOf("*.bak"))
        write(device, "Sub/a.txt", "x")
        write(device, "b.txt", "x")
        sync(); sync()
        write(remote.dir, "Sub/ignored.bak", "x")
        File(device, "Sub").deleteRecursively()
        sync()
        sync()
        assertFalse(File(device, "Sub").exists())
        assertTrue(remote.file("Sub/ignored.bak").exists())
    }

    @Test fun `a file that cannot be compared is neither duplicated nor replaced`() {
        write(device, "a.txt", "abc")
        write(remote.dir, "a.txt", "xyz")
        failOn("compare")
        sync()
        assertEquals("abc" to "xyz", File(device, "a.txt").readText() to remote.file("a.txt").readText())
        assertEquals(1, onDevice().size)
        assertNotNull(activity.events.find { it.skip == SkipReason.UNREADABLE })
    }

    @Test fun `a file that goes away while it is compared does not end the run`() {
        write(device, "a.txt", "abc")
        write(remote.dir, "a.txt", "xyz")
        write(device, "b.txt", "new")
        failOn("compare", "a.txt", ErrorKind.FILE_CHANGED)
        assertEquals(RunResult.SUCCESS, sync().run.result)
        assertEquals("new", remote.file("b.txt").readText())
    }

    private fun FakePairs.get() = pairs.value.single()

    private companion object {
        const val DAY = 86_400_000L
    }
}
