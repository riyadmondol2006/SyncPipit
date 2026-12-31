package com.riyadm.syncpipit.sync

import android.os.Environment
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.sync.fs.LocalFs
import com.riyadm.syncpipit.sync.fs.StorageAccess
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Shared storage by default; pass `-e root /storage/XXXX-XXXX` to run the same checks on an SD card. */
@RunWith(AndroidJUnit4::class)
class DeviceStorageTest {
    private val volume = InstrumentationRegistry.getArguments().getString("root")?.let(::File) ?: Environment.getExternalStorageDirectory()
    private val root = File(volume, "SyncPipit storage test")

    private fun open(folder: File): LocalFs = StorageAccess.open(Device.app, FolderPair("t", "T", localRoot = folder.path, accountId = "a", remoteRoot = ""))
    private val fs by lazy { open(root) }

    @Before fun setUp() {
        Device.allowAllFiles()
        root.deleteRecursively()
        assertTrue(root.mkdirs())
    }

    @After fun tearDown() {
        root.deleteRecursively()
    }

    private fun commit(path: String, text: String, time: Long) = fs.stage(path).let { it.writeText(text); fs.commit(it, path, time) }

    @Test fun downloadsKeepTheirTimeAndLeaveNothingBehind() = runBlocking {
        val time = 1_600_000_001_000L
        val entry = commit("Sub/ümlaut 😀.txt", "hello", time)
        assertTrue("got ${entry.time}", abs(entry.time - time) <= 2_000)
        assertTrue(fs.keepsTimes)
        commit("Sub/ümlaut 😀.txt", "hello again", time + 60_000)
        assertEquals("hello again", File(root, "Sub/ümlaut 😀.txt").readText())
        fs.cleanUp()
        assertEquals(setOf("Sub", "Sub/ümlaut 😀.txt"), fs.scan(true).map { it.path }.toSet())
        assertEquals(listOf("Sub"), root.list()!!.toList())
        assertEquals("the scan sees what commit returned", fs.stat("Sub/ümlaut 😀.txt")!!.time, fs.scan(true).last().time)
    }

    @Test fun onlyTheCaseOfANameCanChange() {
        // Many times: Android ignored the rename in one case out of six, depending on what it remembered.
        repeat(100) {
            commit("$it/photo.JPG", "x", 1_600_000_000_000)
            fs.move("$it/photo.JPG", "$it/Photo.jpg")
            assertEquals("time $it", listOf("Photo.jpg"), File(root, "$it").list()!!.toList())
            assertEquals("x", File(root, "$it/Photo.jpg").readText())
        }
        commit("Folder/a.txt", "x", 1_600_000_000_000)
        fs.move("Folder/a.txt", "folder/a.txt")
        assertEquals("the folder keeps its spelling", "x", File(root, "Folder/a.txt").readText())
    }

    @Test fun namesTheStorageRefusesAreReportedAsSuch() {
        val error = assertThrows(SyncException::class.java) { commit("what?.txt", "x", 1) }
        assertTrue(error.toString(), error.error.kind == ErrorKind.INVALID_NAME || error.error.kind == ErrorKind.LOCAL_NOT_WRITABLE)
        assertThrows(SyncException::class.java) { commit("x".repeat(300), "x", 1) }
    }

    @Test fun theWholeStorageCanBeScanned() = runBlocking {
        assumeTrue(volume == Environment.getExternalStorageDirectory())
        val entries = open(volume).scan(true).associateBy { it.path }
        assertNotNull(entries["Android"])
        val closed = entries.values.filter { it.blocked == SkipReason.UNREADABLE }.map { it.path }
        assertTrue("other apps' folders are blocked, not empty: $closed", "Android/data" in closed)
        assertTrue(entries.getValue("Android/data").isDir)
    }

    @Test fun aMissingVolumeIsAnError() {
        for (path in listOf("/storage/0000-0000/Music", File(root, "not there").path)) {
            val error = assertThrows(SyncException::class.java) { runBlocking { open(File(path)).scan(true) } }
            assertEquals(ErrorKind.LOCAL_FOLDER_MISSING, error.error.kind)
        }
    }

    /** Android can blank out where a photo was taken. An upload would then lose it for good, so this runs without ACCESS_MEDIA_LOCATION. */
    @Test fun photosKeepTheirLocation() {
        assumeTrue(volume == Environment.getExternalStorageDirectory())
        val photo = File(root, "photo.jpg")
        val bitmap = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
        photo.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(photo).apply { setLatLong(52.5, 13.4); setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:05:01 12:30:00"); saveAttributes() }
        // Files the app wrote itself are never redacted, so another user has to own it.
        val foreign = File(root, "foreign.jpg")
        Device.shell("cp '${photo.path}' '${foreign.path}'")
        Device.until("copied") { foreign.length() == photo.length() }
        assertNotNull(ExifInterface(foreign).latLong)
        val time = com.riyadm.syncpipit.sync.device.CaptureTime.read(foreign.inputStream(), java.time.ZoneOffset.UTC)
        assertEquals(java.time.Instant.parse("2026-05-01T12:30:00Z").toEpochMilli(), time)
    }
}
