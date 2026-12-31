package com.riyadm.syncpipit.sync

import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.sync.watch.FolderWatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class FolderWatcherTest {
    private val root = File(Environment.getExternalStorageDirectory(), "Pictures/SyncPipit watch test")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val seen = CopyOnWriteArrayList<String>()
    private val pair = FolderPair("p", "P", localRoot = root.path, accountId = "a", remoteRoot = "", instantUpload = true)
    private fun watcher(limit: Int = 1_000) = FolderWatcher(scope, { _, paths -> seen += paths }, {}, limit)

    @Before fun setUp() {
        Device.allowAllFiles()
        root.deleteRecursively()
        File(root, "Album").mkdirs()
    }

    @After fun tearDown() {
        scope.cancel()
        root.deleteRecursively()
    }

    @Test fun filesAreReportedOnceWhenTheyAreFinished() {
        val watcher = watcher()
        watcher.watch(listOf(pair), AppSettings())
        Device.until("two folders") { watcher.folders == 2 }

        File(root, "own.jpg").writeText("x")
        Device.shell("cp '${root.path}/own.jpg' '${root.path}/Album/other app.jpg'")
        File(root, "New/Deep").mkdirs()
        File(root, "New/Deep/in new folder.jpg").writeText("x")
        File(root, "excluded.tmp").writeText("x")
        File(root, ".hidden").writeText("x")
        File(root, "later.jpg.part").writeText("x")
        File(root, "later.jpg.part").renameTo(File(root, "renamed.jpg"))
        val wanted = setOf("own.jpg", "Album/other app.jpg", "New/Deep/in new folder.jpg", "renamed.jpg")
        Device.until("all four", now = { seen }) { seen.toSet() == wanted }
        Thread.sleep(3_000)
        assertEquals("each once", wanted.size, seen.size)
        assertEquals(4, watcher.folders)

        // A file that is being written for a while is reported when it is done.
        seen.clear()
        File(root, "video.mp4").outputStream().use { out -> repeat(5) { out.write(ByteArray(1000)); out.flush(); Thread.sleep(700) }; assertTrue(seen.isEmpty()) }
        Device.until("the video") { seen.toList() == listOf("video.mp4") }

        watcher.watch(emptyList(), AppSettings())
        Device.until("released") { watcher.folders == 0 }
    }

    @Test fun mediaStoreFilesAreSeen() {
        val watcher = watcher()
        watcher.watch(listOf(pair), AppSettings())
        Device.until("two folders") { watcher.folders == 2 }
        val resolver = Device.app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "camera.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SyncPipit watch test")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        resolver.openOutputStream(uri).use { it!!.write(1) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        Device.until("the photo", now = { seen }) { "camera.jpg" in seen }
        assertTrue("no pending name: $seen", seen.none { it.contains("pending") })
    }

    @Test fun theNumberOfWatchedFoldersIsLimited() {
        repeat(10) { File(root, "F$it").mkdirs() }
        val watcher = watcher(limit = 5)
        watcher.watch(listOf(pair), AppSettings())
        Device.until("five") { watcher.folders == 5 }
        Thread.sleep(300)
        assertEquals(5, watcher.folders)
    }
}
