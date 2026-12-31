package com.riyadm.syncpipit.update

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class UpdateDownloaderTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val data = ByteArray(700_000) { (it * 31).toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(data).toHexString()
    private val name = "SyncPipit-1.0.12-arm64-v8a.apk"
    private val downloader by lazy { UpdateDownloader(OkHttpClient(), folder.root) }

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun asset(size: Long = data.size.toLong()) = ReleaseAsset(name, server.url("/apk").toString(), size, digest)
    private fun reply(bytes: ByteArray, code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).body(Buffer().write(bytes)).build())

    @Test fun `complete download is checked and named`() = runTest {
        reply(data)
        var last = 0L to 0L
        val file = downloader.download(asset(), digest) { done, total -> last = done to total }
        assertArrayEquals(data, file.readBytes())
        assertEquals(name, file.name)
        assertEquals(data.size.toLong() to data.size.toLong(), last)
    }

    @Test fun `wrong content is deleted and never returned`() = runTest {
        reply(data.copyOf().also { it[5] = 1; it[6] = 2 })
        try {
            downloader.download(asset(), digest) { _, _ -> }
            fail()
        } catch (e: DigestMismatchException) {
            assertEquals(digest, e.expected)
        }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun `interrupted download continues where it stopped`() = runTest {
        server.enqueue(MockResponse.Builder().body(Buffer().write(data)).onResponseBody(SocketEffect.CloseSocket()).build())
        try {
            downloader.download(asset(), digest) { _, _ -> }
            fail()
        } catch (_: IOException) {
        }
        val have = folder.root.listFiles()!!.single().length().toInt()
        assertTrue("kept $have bytes", have in 1 until data.size)
        server.takeRequest()
        reply(data.copyOfRange(have, data.size), 206)
        assertArrayEquals(data, downloader.download(asset(), digest) { _, _ -> }.readBytes())
        assertEquals("bytes=$have-", server.takeRequest().headers["Range"])
    }

    @Test fun `server without ranges starts over`() = runTest {
        File(folder.root, "$name.${digest.take(12)}.part").writeBytes(ByteArray(1000))
        reply(data)
        assertArrayEquals(data, downloader.download(asset(), digest) { _, _ -> }.readBytes())
    }

    @Test fun `finished file is reused, a changed one is not`() = runTest {
        reply(data)
        downloader.download(asset(), digest) { _, _ -> }
        downloader.download(asset(), digest) { _, _ -> }
        assertEquals(1, server.requestCount)
        File(folder.root, name).appendText("x")
        reply(data)
        assertArrayEquals(data, downloader.download(asset(), digest) { _, _ -> }.readBytes())
    }

    @Test fun `parts of another build are dropped`() = runTest {
        File(folder.root, "$name.000000000000.part").writeBytes(ByteArray(10))
        reply(data)
        downloader.download(asset(), digest) { _, _ -> }
        assertEquals(listOf(name), folder.root.list()!!.toList())
    }

    @Test fun `checksum file replaces a missing digest`() = runTest {
        reply("$digest  $name\n${"b".repeat(64)}  other.apk\n".toByteArray())
        val release = release(ReleaseAsset(Release.CHECKSUM_FILE, server.url("/sums").toString(), 1, null))
        assertEquals(digest, downloader.expectedDigest(release, asset().copy(sha256 = null)))
    }

    @Test fun `no digest anywhere refuses the update`() = runTest {
        val apk = asset().copy(sha256 = null)
        try {
            downloader.expectedDigest(release(), apk)
            fail()
        } catch (_: NoDigestException) {
        }
        reply("${"b".repeat(64)}  other.apk\n".toByteArray())
        try {
            downloader.expectedDigest(release(ReleaseAsset(Release.CHECKSUM_FILE, server.url("/sums").toString(), 1, null)), apk)
            fail()
        } catch (_: NoDigestException) {
        }
    }

    @Test fun `checksum lines`() {
        val hash = "c".repeat(64)
        assertEquals(hash, parseChecksums("$hash *$name", name))
        assertEquals(hash, parseChecksums("${hash.uppercase()}  ./dist/$name", name))
        assertNull(parseChecksums("$hash  $name.sig", name))
        assertNull(parseChecksums("nothex  $name", name))
        assertNull(parseChecksums("", name))
    }

    private fun release(vararg assets: ReleaseAsset) = Release(AppVersion.parse("1.0.12")!!, "", "", "", assets.toList())
}
