package com.riyadm.syncpipit.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riyadm.syncpipit.core.contract.ConnectStep
import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.contract.TransferProgress
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.engine.TestEngine.connect
import com.riyadm.syncpipit.engine.TestEngine.failure
import com.riyadm.syncpipit.engine.TestEngine.requireServer
import com.riyadm.syncpipit.engine.TestEngine.storage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.random.Random

/** Every operation of [RcloneStorage] against real servers. */
@RunWith(AndroidJUnit4::class)
class StorageTest {
    private val run = "run-${System.nanoTime()}"

    @After
    fun cleanUp() {
        TestEngine.files.deleteRecursively()
    }

    private fun sftp() = runBlocking {
        requireServer(Port.SFTP)
        connect("sftp", "host" to HOST, "port" to "${Port.SFTP}", "user" to "me", "pass" to "pw").account
    }

    private fun smb(share: String = "media") = runBlocking {
        requireServer(Port.SMB)
        connect("smb", "host" to HOST, "port" to "${Port.SMB}", "user" to "me", "pass" to "pw", UiKey.PATH to share).account
    }

    @Test
    fun sftpCycle() = cycle(sftp(), times = true, longNames = true)

    @Test
    fun ftpCycle() {
        requireServer(Port.FTP)
        val account = runBlocking {
            connect("ftp", "host" to HOST, "port" to "${Port.FTP}", UiKey.FTP_TLS to "none", "user" to "me", "pass" to "pw").account
        }
        cycle(account, times = false, longNames = true)
    }

    @Test
    fun ftpWithImplicitTlsCycle() = ftpWithTls(Port.FTPS_IMPLICIT, "implicit")

    @Test
    fun ftpWithExplicitTlsCycle() = ftpWithTls(Port.FTPS_EXPLICIT, "explicit")

    private fun ftpWithTls(port: Int, mode: String) {
        requireServer(port)
        val form = arrayOf("host" to HOST, "port" to "$port", UiKey.FTP_TLS to mode, "user" to "me", "pass" to "pw")
        val outcome = runBlocking { connect("ftp", *form) }
        assertEquals(1, outcome.all<ConnectStep.ConfirmIdentity>().size)
        cycle(outcome.account, times = true, longNames = true)
    }

    @Test
    fun webDavCycle() {
        requireServer(Port.WEBDAV)
        val account = runBlocking {
            connect("webdav", "url" to "http://$HOST:${Port.WEBDAV}", UiKey.INSECURE to "true", "user" to "me", "pass" to "pw").account
        }
        cycle(account, times = true, longNames = true)
    }

    @Test
    fun webDavWithTlsCycle() {
        requireServer(Port.WEBDAVS)
        val account = runBlocking { connect("webdav", "url" to "$HOST:${Port.WEBDAVS}", "user" to "me", "pass" to "pw").account }
        cycle(account, times = true, longNames = true)
    }

    @Test
    fun s3Cycle() {
        requireServer(Port.S3)
        val account = runBlocking {
            connect(
                "s3", "provider" to "Other", "endpoint" to "http://$HOST:${Port.S3}", UiKey.INSECURE to "true",
                "access_key_id" to "accesskey", "secret_access_key" to "secretkey", UiKey.BUCKET to "bucket",
            ).account
        }
        cycle(account, times = false, longNames = true, folders = false)
    }

    @Test
    fun smbCycle() = cycle(smb(), times = true, longNames = true)

    @Test
    fun encryptedCycle() = runBlocking {
        val account = sftp()
        val pair = FolderPair("pair$run", "Secret", localRoot = "", accountId = account.id, remoteRoot = run)
        TestEngine.connector.setPairPassword(pair.id, account, pair.remoteRoot, "correct horse", encryptNames = true)
        val encrypted = RemoteRoot(account, run, pair.id)
        cycle(account, times = true, longNames = false, root = encrypted)

        storage.upload(encrypted, TestEngine.file("plain.txt", "top secret".toByteArray()), "Diary/today.txt")
        val raw = storage.list(RemoteRoot(account, run), recursive = true)
        assertTrue("names are readable on the server: $raw", raw.isNotEmpty() && raw.none { "Diary" in it.path || "today" in it.path })
        assertNull(storage.publicLink(encrypted, "Diary/today.txt"))

        // A wrong password must never look like an empty folder.
        TestEngine.connector.setPairPassword(pair.id, account, pair.remoteRoot, "wrong", encryptNames = true)
        assertEquals(ErrorKind.ACCESS_DENIED, failure { storage.list(encrypted, recursive = true) })
        TestEngine.connector.setPairPassword(pair.id, account, pair.remoteRoot, null, encryptNames = true)
        assertEquals(ErrorKind.SIGN_IN_EXPIRED, failure { storage.list(encrypted, recursive = true) })
    }

    private fun cycle(account: Account, times: Boolean, longNames: Boolean, folders: Boolean = true, root: RemoteRoot = RemoteRoot(account, run)) = runBlocking {
        val traits = storage.traits(root)
        assertEquals(times, traits.timePrecisionMs != null)
        if (folders) assertTrue(traits.storesEmptyDirs)
        if (folders && root.encryptedPairId == null) assertEquals(ErrorKind.REMOTE_FOLDER_MISSING, failure { storage.list(root, recursive = true) })
        storage.makeDir(root, "")

        val names = listOf("plain.txt", "Übung – 日本語 🐦‍⬛.txt", "with 'quotes' & %41 +#[1].txt", "／fullwidth： ‛name.txt", "deep/er/file") +
            if (longNames) listOf("ß".repeat(100) + ".txt", "n".repeat(230) + ".txt") else emptyList()
        for (name in names) {
            val source = TestEngine.file("src/$name", Random.nextBytes(3000 + name.length))
            source.setLastModified(1_767_139_205_000)
            var last: TransferProgress? = null
            val stored = storage.upload(root, source, name) { last = it }
            assertEquals(name, stored.path)
            assertEquals(source.length(), stored.size)
            if (times) assertTrue("$name: ${stored.time}", abs(stored.time - source.lastModified()) < 1000)
            assertNotNull(last)
        }
        val listed = storage.list(root, recursive = true, withHashes = true).filterNot { it.isDir }.associateBy { it.path }
        assertEquals(names.toSet(), listed.keys)

        for (name in names) {
            val source = File(TestEngine.files, "src/$name")
            val target = File(TestEngine.files, "dst/$name")
            val entry = storage.download(root, name, target)
            assertArrayEquals(source.readBytes(), target.readBytes())
            assertEquals(target.lastModified(), entry.time)
            if (times) assertTrue(abs(target.lastModified() - source.lastModified()) < 1000)
            assertTrue(target.parentFile!!.list()!!.none { it.endsWith(".syncpipit-part") })
            storage.sameContent(root, name, source)?.let { assertTrue(name, it) }
        }

        // An overwrite of the same size and time has to arrive.
        val changed = TestEngine.file("src/plain.txt", Random.nextBytes(File(TestEngine.files, "src/plain.txt").length().toInt()))
        changed.setLastModified(1_767_139_205_000)
        storage.sameContent(root, "plain.txt", changed)?.let { assertFalse(it) }
        storage.upload(root, changed, "plain.txt")
        assertArrayEquals(changed.readBytes(), File(TestEngine.files, "again").also { storage.download(root, "plain.txt", it) }.readBytes())

        storage.move(root, "plain.txt", "moved/to/🐦.txt")
        assertNull(storage.stat(root, "plain.txt"))
        assertEquals(changed.length(), storage.stat(root, "moved/to/🐦.txt")!!.size)
        if (folders) {
            storage.makeDir(root, "empty")
            assertTrue(storage.stat(root, "empty")!!.isDir)
            storage.move(root, "deep", "renamed")
            assertNotNull(storage.stat(root, "renamed/er/file"))
            storage.removeDir(root, "renamed") // not empty: stays
            assertNotNull(storage.stat(root, "renamed"))
            storage.removeDir(root, "empty")
            assertNull(storage.stat(root, "empty"))
        }
        storage.delete(root, "moved/to/🐦.txt")
        storage.delete(root, "moved/to/🐦.txt") // already gone
        assertNull(storage.stat(root, "moved/to/🐦.txt"))
        assertEquals(ErrorKind.REMOTE_FOLDER_MISSING, failure { storage.download(root, "none", File(TestEngine.files, "none")) })
        assertFalse(File(TestEngine.files, "none").exists())
        assertEquals(ErrorKind.FILE_CHANGED, failure { storage.upload(root, File(TestEngine.files, "gone"), "gone") })
        if (root.encryptedPairId == null) assertTrue(run in storage.folders(account, ""))
    }

    @Test
    fun smbWithoutShareListsShares() = runBlocking {
        val account = smb(share = "")
        val shares = storage.folders(account, "")
        assertTrue("$shares", shares.containsAll(listOf("media", "public", "secret")))
        assertEquals(ErrorKind.REMOTE_FOLDER_MISSING, failure { storage.list(RemoteRoot(account, "nosuchshare"), recursive = false) })
    }

    @Test
    fun cancelledUploadsLeaveNothingBehind() = runBlocking {
        val big = bigFile()
        for (account in listOf(sftp(), smb())) {
            val root = RemoteRoot(account, run)
            storage.makeDir(root, "")
            val seen = mutableListOf<TransferProgress>()
            val upload = launch { storage.upload(root, big, "big.bin", onProgress = seen::add) }
            while (seen.none { it.bytes > 0 }) delay(20)
            upload.cancelAndJoin()
            assertEquals(big.length(), seen.last().total)
            assertTrue(seen.last().bytes < big.length())
            assertEquals("${account.providerId}: leftovers", emptyList<Any>(), storage.list(root, recursive = true))
        }
    }

    @Test
    fun aBigFileAndACancelledDownload() = runBlocking {
        val root = RemoteRoot(smb(), run)
        val big = bigFile()
        storage.upload(root, big, "big.bin")
        assertEquals(big.length(), storage.stat(root, "big.bin")!!.size)
        val target = File(TestEngine.files, "down/big.bin")
        var started = false
        val download = launch { storage.download(root, "big.bin", target) { if (it.bytes > 0) started = true } }
        while (!started) delay(20)
        download.cancelAndJoin()
        assertEquals(emptyList<String>(), target.parentFile!!.list()!!.toList())
        storage.delete(root, "big.bin")
    }

    private fun bigFile() = File(TestEngine.files, "big.bin").also { file -> RandomAccessFile(file, "rw").use { it.setLength(200L shl 20) } }

    @Test
    fun bandwidthLimit() = runBlocking {
        val root = RemoteRoot(smb(), run)
        val file = TestEngine.file("limited", ByteArray(3 shl 20))
        suspend fun seconds(): Double = System.nanoTime().let { start -> storage.upload(root, file, "limited"); (System.nanoTime() - start) / 1e9 }
        try {
            storage.setBandwidthLimit(1024)
            assertTrue(seconds() > 1.5)
        } finally {
            storage.setBandwidthLimit(0)
        }
        assertTrue(seconds() < 1.5)
    }

    @Test
    fun manySmallFilesAtOnce() = runBlocking {
        val root = RemoteRoot(sftp(), run)
        coroutineScope {
            (1..60).chunked(15).map { part ->
                async { for (i in part) storage.upload(root, TestEngine.file("many/$i.txt", "file $i".toByteArray()), "$i.txt") }
            }.awaitAll()
        }
        assertEquals(60, storage.list(root, recursive = true).size)
    }

    @Test
    fun aHundredThousandFiles() = runBlocking {
        val entries = storage.list(RemoteRoot(sftp(), "huge"), recursive = true)
        assertEquals(100_000, entries.count { !it.isDir })
    }

    @Test
    fun timesOnSharedStorage() = runBlocking {
        val root = RemoteRoot(sftp(), run)
        val source = TestEngine.file("a.jpg", ByteArray(10)).apply { setLastModified(1_600_000_001_000) }
        storage.upload(root, source, "a.jpg")
        val target = File(TestEngine.context.getExternalFilesDir(null), "a.jpg")
        val entry = storage.download(root, "a.jpg", target)
        assertEquals(target.lastModified(), entry.time)
        assertEquals(1_600_000_001_000, entry.time)
        assertTrue(target.delete())
    }

    @Test
    fun quotaAndLog() = runBlocking {
        val quota = storage.quota(smb())!!
        assertTrue("$quota", quota.total!! > 0)
        storage.drainLog()
        failure { storage.list(RemoteRoot(sftp(), "none"), recursive = true) }
        val log = storage.drainLog()
        assertTrue("$log", log.any { "directory not found" in it })
        assertTrue(storage.drainLog().isEmpty())
    }
}
