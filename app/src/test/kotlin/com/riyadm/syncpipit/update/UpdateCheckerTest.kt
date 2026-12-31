package com.riyadm.syncpipit.update

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UpdateCheckerTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private var now = 1_800_000_000_000L

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun checker(current: String = "1.0.4", abis: List<String> = listOf("arm64-v8a", "armeabi-v7a")) =
        UpdateChecker(OkHttpClient(), "owner/repo", current, abis, File(folder.root, "cache.json"), server.url("/")) { now }

    private fun reply(code: Int = 200, body: String = "", vararg headers: Pair<String, String>) =
        server.enqueue(MockResponse.Builder().code(code).body(body).apply { headers.forEach { (k, v) -> addHeader(k, v) } }.build())

    @Test fun `newer release offers the download for the preferred processor type`() = runTest {
        reply(body = release("v1.0.12"))
        val result = checker().check() as CheckResult.Available
        assertEquals("1.0.12", result.release.version.toString())
        assertEquals("SyncPipit-1.0.12-arm64-v8a.apk", result.apk.name)
        assertEquals("a".repeat(64), result.apk.sha256)
        val request = server.takeRequest()
        assertEquals("/repos/owner/repo/releases/latest", request.url.encodedPath)
        assertEquals("SyncPipit", request.headers["User-Agent"])
    }

    @Test fun `second processor type and universal are fallbacks`() = runTest {
        reply(body = release("1.0.12", listOf("armeabi-v7a", "universal")))
        assertEquals("SyncPipit-1.0.12-armeabi-v7a.apk", (checker().check() as CheckResult.Available).apk.name)
        reply(body = release("1.0.12", listOf("universal", "x86_64")))
        assertEquals("SyncPipit-1.0.12-universal.apk", (checker().check() as CheckResult.Available).apk.name)
    }

    @Test fun `release without a matching download is not offered`() = runTest {
        reply(body = release("1.0.12", listOf("x86_64")))
        assertTrue(checker().check() is CheckResult.Unusable)
    }

    @Test fun `same and older versions are up to date`() = runTest {
        reply(body = release("1.0.4"))
        assertTrue(checker("1.0.4").check() is CheckResult.UpToDate)
        reply(body = release("1.0.9"))
        assertTrue(checker("1.0.10").check() is CheckResult.UpToDate)
    }

    @Test fun `unchanged release is read from the cache`() = runTest {
        reply(200, release("1.0.12"), "ETag" to "\"abc\"")
        checker().check()
        reply(304)
        assertTrue(checker().check() is CheckResult.Available)
        server.takeRequest()
        assertEquals("\"abc\"", server.takeRequest().headers["If-None-Match"])
    }

    @Test fun `no release yet`() = runTest {
        reply(404, """{"message":"Not Found"}""")
        assertEquals(CheckResult.NoRelease, checker().check())
    }

    @Test fun `drafts and previews are ignored`() = runTest {
        reply(body = release("1.0.12").replace("\"prerelease\":false", "\"prerelease\":true"))
        assertEquals(CheckResult.NoRelease, checker().check())
    }

    @Test fun `rate limit stops further requests until it ends`() = runTest {
        reply(403, "{}", "x-ratelimit-remaining" to "0", "x-ratelimit-reset" to ((now + 1_200_000) / 1000).toString())
        assertEquals(CheckResult.RateLimited(now + 1_200_000), checker().check())
        assertTrue(checker().check() is CheckResult.RateLimited)
        assertEquals(1, server.requestCount)
        now += 1_200_001
        reply(body = release("1.0.12"))
        assertTrue(checker().check() is CheckResult.Available)
    }

    @Test fun `absurd reset time blocks for an hour at most`() = runTest {
        reply(429, "{}", "retry-after" to "9999999")
        assertEquals(CheckResult.RateLimited(now + 3_600_000), checker().check())
    }

    @Test fun `other refusals and broken replies are not offline`() = runTest {
        reply(403, "{}")
        assertTrue(checker().check() is CheckResult.Unusable)
        reply(200, "<html>login</html>")
        assertTrue(checker().check() is CheckResult.Unusable)
    }

    @Test fun `no connection`() = runTest {
        val checker = checker()
        server.close()
        assertEquals(CheckResult.Offline, checker.check())
    }

    @Test fun `damaged cache is ignored`() = runTest {
        File(folder.root, "cache.json").writeText("{ not json")
        reply(body = release("1.0.12"))
        assertTrue(checker().check() is CheckResult.Available)
    }

    @Test fun `digest of an unknown kind counts as missing`() {
        val body = release("1.0.12").replace("sha256:", "md5:")
        assertNull(parseRelease(body)!!.assets.first().sha256)
    }

    private fun release(tag: String, abis: List<String> = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "universal")): String {
        val version = tag.removePrefix("v")
        val assets = abis.joinToString(",") {
            """{"name":"SyncPipit-$version-$it.apk","size":10,"state":"uploaded","digest":"sha256:${"a".repeat(64)}","browser_download_url":"https://example.com/$it"}"""
        }
        return """{"tag_name":"$tag","body":"Notes","html_url":"https://example.com","draft":false,"prerelease":false,"published_at":"2026-12-01T00:00:00Z","extra":1,"assets":[$assets]}"""
    }
}
