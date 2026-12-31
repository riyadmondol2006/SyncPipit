package com.riyadm.syncpipit.sync

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.view.accessibility.AccessibilityNodeInfo
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.sync.fs.TreeFs
import com.riyadm.syncpipit.sync.run.PairRunner
import com.riyadm.syncpipit.sync.run.RunProgress
import com.riyadm.syncpipit.sync.run.RunReport
import com.riyadm.syncpipit.sync.run.RunRequest
import com.riyadm.syncpipit.sync.run.RunnerDeps
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Uses the system's own storage provider through a folder chosen in the real picker, so it needs the screen for a moment. */
@RunWith(AndroidJUnit4::class)
class TreeFsTest {
    private val app = Device.app
    private val folder = File(Environment.getExternalStorageDirectory(), "Documents/SyncPipit picker test")
    private lateinit var fs: TreeFs

    @Before fun setUp() {
        Device.allowAllFiles()
        folder.deleteRecursively()
        folder.mkdirs()
        val uri = tree ?: pick().also { tree = it }
        fs = open(uri)
    }

    @After fun tearDown() {
        folder.deleteRecursively()
    }

    private fun open(uri: Uri) = TreeFs(app, uri, File(app.cacheDir, "transfer/t"))

    private fun pick(): Uri {
        PickerActivity.picked = CompletableFuture()
        app.startActivity(Intent(app, PickerActivity::class.java).putExtra("start", "primary:Documents/${folder.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        press("use this folder")
        press("allow")
        return PickerActivity.picked.get(10, TimeUnit.SECONDS)!!
    }

    private fun press(label: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString().equals(label, true) && node.isClickable && node.isEnabled) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it)) }
        }
        Device.until("the button \"$label\"") { find(automation.rootInActiveWindow)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }
    }

    private fun commit(path: String, text: String) = fs.stage(path).let { it.writeText(text); fs.commit(it, path, 0) }
    private fun read(path: String) = runBlocking { fs.reading(path) { it.readText() to it.lastModified() } }

    @Test fun writeReadMoveDelete() = runBlocking {
        assertNull(fs.stat("a.txt"))
        val entry = commit("Sub/Deep/a b.txt", "hello")
        assertEquals(5, entry.size)
        assertEquals("hello", File(folder, "Sub/Deep/a b.txt").readText())
        assertEquals("hello" to File(folder, "Sub/Deep/a b.txt").lastModified(), read("Sub/Deep/a b.txt"))
        commit("Sub/Deep/a b.txt", "replaced")
        assertEquals("replaced", File(folder, "Sub/Deep/a b.txt").readText())
        assertEquals(listOf("a b.txt"), File(folder, "Sub/Deep").list()!!.toList())

        fs.move("Sub/Deep/a b.txt", "Sub/Deep/c.txt")
        fs.move("Sub/Deep/c.txt", "Other/d.jpeg")
        assertEquals("replaced", File(folder, "Other/d.jpeg").readText())
        commit("Other/e.jpeg", "x")
        assertEquals(ErrorKind.FILE_CHANGED, assertThrows(SyncException::class.java) { fs.move("Other/e.jpeg", "Other/d.jpeg") }.error.kind)

        assertEquals(setOf("Sub", "Sub/Deep", "Other", "Other/d.jpeg", "Other/e.jpeg"), fs.scan(true).map { it.path }.toSet())
        assertEquals(setOf("Sub", "Other"), fs.scan(false).map { it.path }.toSet())
        assertFalse(fs.removeEmptyDir("Other"))
        assertThrows(SyncException::class.java) { fs.delete("Other") }
        fs.delete("Other/e.jpeg")
        assertTrue(fs.removeEmptyDir("Sub/Deep"))
        assertFalse(File(folder, "Sub/Deep").exists())
        assertFalse(File(folder, "Other/e.jpeg").exists())
        fs.cleanUp()
        assertFalse(File(app.cacheDir, "transfer/t").exists())
    }

    @Test fun photosKeepTheirLocation() = runBlocking {
        val photo = File(folder, "own.jpg")
        val bitmap = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
        photo.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(photo).apply { setLatLong(52.5, 13.4); saveAttributes() }
        Device.shell("cp '${photo.path}' '${folder.path}/foreign.jpg'")
        assertNotNull(fs.reading("foreign.jpg") { ExifInterface(it).latLong })
    }

    @Test fun aMissingFolderOrPermissionIsAnError() {
        folder.deleteRecursively()
        assertEquals(ErrorKind.LOCAL_FOLDER_MISSING, assertThrows(SyncException::class.java) { runBlocking { fs.scan(true) } }.error.kind)
        val other = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADownload")
        assertEquals(ErrorKind.STORAGE_PERMISSION, assertThrows(SyncException::class.java) { runBlocking { open(other).scan(true) } }.error.kind)
    }

    @Test fun aWholeSync() = runBlocking {
        val pair = FolderPair("t", "T", localRoot = tree.toString(), accountId = "a", remoteRoot = "")
        val pairs = FakePairs(pair)
        val trash = FakeTrash()
        val remote = FakeRemote(File(app.filesDir, "tree-remote").apply { deleteRecursively(); mkdirs() })
        val runner = PairRunner(RunnerDeps(remote, pairs, FakeBaseline(pairs), FakeActivity(), FakeConflicts(), trash, { open(Uri.parse(it.localRoot)) }))
        fun sync(): RunReport {
            lateinit var report: RunReport
            runBlocking { runner.run(RunRequest(pairs.pairs.value.single(), Account("a", "x", "X"), AppSettings(), Trigger.MANUAL), RunProgress(MutableStateFlow(SyncState()))) { report = it } }
            assertNull(report.problem)
            assertEquals(RunResult.SUCCESS, report.run.result)
            return report
        }
        File(folder, "Sub").mkdirs()
        File(folder, "Sub/device.txt").writeText("device")
        remote.file("Neu").mkdirs()
        remote.file("Neu/remote.txt").writeText("remote")
        assertEquals(1 to 1, sync().run.let { it.uploaded to it.downloaded })
        assertEquals("remote", File(folder, "Neu/remote.txt").readText())
        assertEquals("device", remote.file("Sub/device.txt").readText())
        assertEquals("times cannot be set, and that must not cause new transfers", 0 to 0, sync().run.let { it.uploaded to it.downloaded })

        remote.file("Neu/remote.txt").writeText("remote, changed")
        remote.file("Sub/device.txt").delete()
        assertEquals(1 to 1, sync().run.let { it.downloaded to it.deletedLocal })
        assertEquals("remote, changed", File(folder, "Neu/remote.txt").readText())
        assertEquals(2, trash.items.value.size)
        runner.restore(pair, Account("a", "x", "X"), AppSettings(), trash.items.value.filter { !it.replaced })
        assertEquals("device", File(folder, "Sub/device.txt").readText())
        assertEquals("changed on neither side since", 1, sync().run.uploaded)
    }

    private companion object {
        /** Picked once; the grant lasts as long as the test app. */
        var tree: Uri? = null
    }
}
