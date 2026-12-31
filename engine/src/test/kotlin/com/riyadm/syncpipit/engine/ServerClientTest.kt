package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class ServerClientTest {
    private val server = MockWebServer()
    private val client = ServerClient(pin = null, pollMs = 5)
    private var answers = mutableMapOf<String, MockResponse>()
    private var polls = 0

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (path == "/login/v2/poll") {
                    if (request.body?.utf8() != "token=t0ken" || polls++ < 3) return MockResponse(404, body = "[]")
                }
                return answers[path] ?: MockResponse(404)
            }
        }
        server.start()
    }

    @After
    fun stop() = server.close()

    private val base get() = ServerUrl.cloudBase(server.url("/"))
    private fun json(text: String) = MockResponse(200, body = text)

    @Test
    fun loginFlow() = runBlocking {
        answers["/index.php/login/v2"] = json("""{"poll":{"token":"t0ken","endpoint":"${server.url("/login/v2/poll")}"},"login":"${server.url("/login/v2/flow/x")}"}""")
        answers["/login/v2/poll"] = json("""{"server":"${server.url("/")}","loginName":"me@example.org","appPassword":"app-pw"}""")
        answers["/ocs/v1.php/cloud/user"] = json("""{"ocs":{"data":{"id":"me","email":"me@example.org"}}}""")
        val login = client.startLogin(base)!!
        assertEquals(server.url("/login/v2/flow/x").toString(), login.page)
        val credentials = client.awaitLogin(base, login)
        assertEquals("me@example.org", credentials.user)
        assertEquals("app-pw", credentials.password)
        assertEquals(4, polls)
        assertEquals("me", client.userId(base, credentials.user, credentials.password))
    }

    @Test
    fun serversWithoutLoginFlow() = runBlocking {
        assertNull(client.startLogin(base))
        answers["/index.php/login/v2"] = MockResponse(200, body = "<html>login</html>")
        assertNull(client.startLogin(base))
        assertEquals("the typed name is used when the server does not tell", "me", client.userId(base, "me", "x"))
    }

    @Test
    fun wrongPassword() = runBlocking {
        answers["/ocs/v1.php/cloud/user"] = MockResponse(401)
        try {
            client.userId(base, "me", "wrong")
            throw AssertionError("accepted")
        } catch (e: SyncException) {
            assertEquals(ErrorKind.SIGN_IN_EXPIRED, e.error.kind)
        }
    }

    @Test
    fun vendors() = runBlocking {
        assertEquals("other", client.vendor(server.url("/dav")))
        for ((product, vendor) in mapOf("Nextcloud" to "nextcloud", "ownCloud" to "owncloud", "Infinite Scale" to "infinitescale", "Else" to "other")) {
            answers["/cloud/status.php"] = json("""{"installed":true,"productname":"$product"}""")
            assertEquals(vendor, client.vendor(server.url("/cloud/remote.php/dav/files/me/")))
        }
        answers["/dav/status.php"] = MockResponse.Builder().code(404).addHeader("Server", "rclone/v1.76.1").build()
        assertEquals("rclone", client.vendor(server.url("/dav")))
    }

    @Test
    fun unreachableServer() = runBlocking {
        server.close()
        try {
            client.vendor(server.url("/"))
            throw AssertionError("answered")
        } catch (e: SyncException) {
            assertEquals(ErrorKind.SERVER_ERROR, e.error.kind)
        }
    }
}
