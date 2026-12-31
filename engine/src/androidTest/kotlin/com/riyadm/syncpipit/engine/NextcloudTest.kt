package com.riyadm.syncpipit.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riyadm.syncpipit.core.contract.ConnectStep
import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.engine.TestEngine.connect
import com.riyadm.syncpipit.engine.TestEngine.connector
import com.riyadm.syncpipit.engine.TestEngine.storage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/** Against a real Nextcloud, started with: servers.sh nextcloud */
@RunWith(AndroidJUnit4::class)
class NextcloudTest {
    private val url = "http://$HOST:${Port.NEXTCLOUD}"
    private val form = arrayOf("url" to "$url/index.php/apps/files/", UiKey.INSECURE to "true", "user" to "me", "pass" to "Correct-Horse-1")

    @Before
    fun server() = TestEngine.requireServer(Port.NEXTCLOUD)

    @Test
    fun syncAndChangeDetection() = runBlocking {
        val account = connect("nextcloud", *form, UiKey.LOGIN to "password").account
        assertEquals("me", account.userLabel)
        assertTrue("${account.quota}", account.quota != null)
        val root = RemoteRoot(account, "run-${System.nanoTime()}")
        storage.makeDir(root, "sub")
        assertEquals(setOf("sha1"), storage.traits(root).hashes)

        val before = storage.changeCursor(root)!!
        assertFalse(storage.changedSince(root, before))
        // Larger than one 10 MB chunk
        val file = TestEngine.file("big 🐦.bin", Random.nextBytes(25 shl 20)).apply { setLastModified(1_700_000_000_000) }
        val stored = storage.upload(root, file, "sub/big 🐦.bin")
        assertEquals(1_700_000_000_000, stored.time)
        assertTrue("a change deep below the folder is seen", storage.changedSince(root, before))
        assertFalse(storage.changedSince(root, storage.changeCursor(root)!!))
        assertEquals(true, storage.sameContent(root, "sub/big 🐦.bin", file))
        val copy = File(TestEngine.files, "copy")
        storage.download(root, "sub/big 🐦.bin", copy)
        assertArrayEquals(file.readBytes(), copy.readBytes())
        assertNull("rclone has no share links for WebDAV", storage.publicLink(root, "sub/big 🐦.bin"))
        storage.delete(root, "sub/big 🐦.bin")
        TestEngine.files.deleteRecursively()

        // The same server through the general form, with the old address.
        val webDav = connect("webdav", "url" to "$url/remote.php/webdav/", UiKey.INSECURE to "true", "user" to "me", "pass" to "Correct-Horse-1").account
        assertTrue(root.path in storage.folders(webDav, ""))
        assertTrue(storage.traits(RemoteRoot(webDav, "")).timePrecisionMs != null)
        connector.disconnect(webDav)
        connector.disconnect(account)
    }

    @Test
    fun wrongPassword() = runBlocking {
        assertEquals(ErrorKind.SIGN_IN_EXPIRED, connect("nextcloud", *form, "pass" to "wrong", UiKey.LOGIN to "password").failure)
    }

    @Test
    fun browserLoginOpensTheServersPage() = runBlocking {
        val steps = mutableListOf<ConnectStep>()
        try {
            connector.connect(connector.provider("nextcloud"), mapOf(*form)).collect {
                steps += it
                if (it is ConnectStep.OpenBrowser) throw Seen()
            }
        } catch (_: Seen) {
        }
        assertTrue("$steps", (steps.last() as ConnectStep.OpenBrowser).url.startsWith("$url/"))
    }

    private class Seen : Exception()
}
