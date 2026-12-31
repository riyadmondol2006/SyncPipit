package com.riyadm.syncpipit.engine

import android.security.NetworkSecurityPolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riyadm.syncpipit.core.contract.ConnectStep
import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.engine.TestEngine.connect
import com.riyadm.syncpipit.engine.TestEngine.connector
import com.riyadm.syncpipit.engine.TestEngine.failure
import com.riyadm.syncpipit.engine.TestEngine.rc
import com.riyadm.syncpipit.engine.TestEngine.requireServer
import com.riyadm.syncpipit.engine.TestEngine.storage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

@RunWith(AndroidJUnit4::class)
class ConnectorTest {
    private val sftp = arrayOf("host" to HOST, "port" to "${Port.SFTP}", "user" to "me", "pass" to "pw")

    private fun sections() = runBlocking { rc.call("config/listremotes").toString() }

    private fun assertNothingUnfinished() = assertFalse(sections(), "tmp_" in sections())

    /** Points a stored account at another port, as if the server behind it had been replaced. */
    private suspend fun redirect(account: Account, change: (String) -> String) {
        val config = Json.parseToJsonElement(connector.exportConfig()).jsonObject
        val name = "acc_${account.id}"
        val section = JsonObject(config.getValue(name).jsonObject.mapValues { (key, value) -> if (key in setOf("port", "url")) JsonPrimitive(change((value as JsonPrimitive).content)) else value })
        connector.importConfig(JsonObject(mapOf(name to section)).toString())
    }

    @Test
    fun wrongPasswords() = runBlocking {
        requireServer(Port.SFTP)
        requireServer(Port.SMB)
        assertEquals(ErrorKind.SIGN_IN_EXPIRED, connect("sftp", *sftp, "pass" to "wrong").failure)
        assertEquals(ErrorKind.SIGN_IN_EXPIRED, connect("smb", "host" to HOST, "port" to "${Port.SMB}", "user" to "me", "pass" to "wrong").failure)
        assertEquals(ErrorKind.SIGN_IN_EXPIRED, connect("ftp", "host" to HOST, "port" to "${Port.FTP}", UiKey.FTP_TLS to "none", "user" to "me", "pass" to "wrong").failure)
        assertEquals(ErrorKind.SIGN_IN_EXPIRED, connect("webdav", "url" to "http://$HOST:${Port.WEBDAV}", UiKey.INSECURE to "true", "user" to "me", "pass" to "wrong").failure)
        assertNothingUnfinished()
    }

    @Test
    fun unreachableServers() = runBlocking {
        assertEquals(ErrorKind.SERVER_ERROR, connect("sftp", *sftp, "port" to "1").failure)
        assertEquals(ErrorKind.HOST_NOT_FOUND, connect("sftp", *sftp, "host" to "no-such-host.invalid").failure)
    }

    @Test
    fun sshHostKeys() = runBlocking {
        requireServer(Port.SFTP)
        val first = connect("sftp", *sftp)
        val question = first.all<ConnectStep.ConfirmIdentity>().single()
        assertTrue(question.isSsh && !question.changed && question.fingerprint.startsWith("ssh-ed25519 SHA256:"))
        val account = first.account
        assertEquals("me", account.userLabel)
        assertEquals(HOST, account.server)

        assertEquals(ErrorKind.HOST_KEY, connect("sftp", *sftp, reply = { if (it is ConnectStep.ConfirmIdentity) "no" else null }).failure)

        // Known now: no second question, and the password may stay empty.
        val again = connect("sftp", *sftp, "pass" to "", existing = account)
        assertEquals(account.id, again.account.id)
        assertTrue(again.all<ConnectStep.ConfirmIdentity>().isEmpty())

        redirect(account) { "${Port.SFTP_OTHER_KEY}" }
        assertEquals("the pinned key is enforced", ErrorKind.HOST_KEY, failure { storage.list(RemoteRoot(account, ""), recursive = false) })
        val replaced = connect("sftp", *sftp, "port" to "${Port.SFTP_OTHER_KEY}", existing = account, reply = { if (it is ConnectStep.ConfirmIdentity) "no" else null })
        assertTrue(replaced.all<ConnectStep.ConfirmIdentity>().single().changed)
        assertEquals(ErrorKind.HOST_KEY, replaced.failure)
        val accepted = connect("sftp", *sftp, "port" to "${Port.SFTP_OTHER_KEY}", existing = account).account
        storage.list(RemoteRoot(accepted, ""), recursive = false)
        connector.disconnect(accepted)
        assertFalse(sections(), account.id in sections())
    }

    @Test
    fun selfSignedCertificates() = runBlocking {
        requireServer(Port.WEBDAVS)
        val form = arrayOf("url" to "https://$HOST:${Port.WEBDAVS}/", "user" to "me", "pass" to "pw")
        val first = connect("webdav", *form)
        val question = first.all<ConnectStep.ConfirmIdentity>().single()
        assertTrue("$question", !question.isSsh && !question.changed && Regex("SHA-256 ([0-9A-F]{2}:){31}[0-9A-F]{2}").matches(question.fingerprint))
        val account = first.account
        assertTrue(connect("webdav", *form, existing = account).all<ConnectStep.ConfirmIdentity>().isEmpty())
        assertEquals(ErrorKind.CERTIFICATE, connect("webdav", *form, reply = { if (it is ConnectStep.ConfirmIdentity) "no" else null }).failure)

        redirect(account) { it.replace("${Port.WEBDAVS}", "${Port.WEBDAVS_OTHER_CERTIFICATE}") }
        assertEquals("the pinned certificate is enforced", ErrorKind.CERTIFICATE, failure { storage.list(RemoteRoot(account, ""), recursive = false) })
        val moved = connect("webdav", *form, "url" to "https://$HOST:${Port.WEBDAVS_OTHER_CERTIFICATE}", existing = account)
        assertTrue(moved.all<ConnectStep.ConfirmIdentity>().single().changed)
        storage.list(RemoteRoot(moved.account, ""), recursive = false)
        connector.disconnect(account)
    }

    /** Go does not use Android's own certificate check or name resolution, so both are tried for real. */
    @Test
    fun publicCertificatesAreTrusted() = runBlocking {
        val probe = try {
            rc.run("syncpipit/probe-tls", objectOf("address" to "example.org:443"))
        } catch (e: SyncException) {
            assumeTrue("no internet: ${e.error}", e.error.kind !in setOf(ErrorKind.HOST_NOT_FOUND, ErrorKind.NO_NETWORK, ErrorKind.TIMEOUT))
            throw e
        }
        assertEquals("$probe", "true", probe.text("trusted"))
        for (dir in NativeTransport.certificateDirs().split(":").dropLast(1)) assertTrue(dir, java.io.File(dir).list()!!.size > 50)
    }

    @Test
    fun ftpsServerWithoutTlsIsRefused() = runBlocking {
        requireServer(Port.FTP)
        assertEquals(ErrorKind.CERTIFICATE, connect("ftp", "host" to HOST, "port" to "${Port.FTP}", "user" to "me", "pass" to "pw").failure)
    }

    @Test
    fun smbEncryptionIsRequired() = runBlocking {
        requireServer(Port.SMB)
        suspend fun attempt(share: String) = connect(
            "smb", "host" to HOST, "port" to "${Port.SMB}", "user" to "me", "pass" to "pw", UiKey.PATH to share, UiKey.SMB_ENCRYPT to "true",
        )
        assertEquals(ErrorKind.ACCESS_DENIED, attempt("media").failure)
        val account = attempt("secret").account
        storage.list(RemoteRoot(account, ""), recursive = true)
        val guest = connect("smb", "host" to HOST, "port" to "${Port.SMB}", UiKey.SMB_USER_TYPE to "guest", UiKey.PATH to "public").account
        assertEquals("guest", guest.userLabel)
        connector.disconnect(account)
        connector.disconnect(guest)
    }

    @Test
    fun plainHttpIsRefusedWithoutTheToggle() = runBlocking {
        assertTrue(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted)
        assertEquals(ErrorKind.CERTIFICATE, connect("webdav", "url" to "http://$HOST:${Port.WEBDAV}").failure)
    }

    @Test
    fun configSurvivesABackup() = runBlocking {
        requireServer(Port.SFTP)
        val account = connect("sftp", *sftp).account
        val backup = connector.exportConfig()
        connector.disconnect(account)
        assertEquals(ErrorKind.SIGN_IN_EXPIRED, failure { storage.list(RemoteRoot(account, ""), recursive = false) })
        connector.importConfig(backup)
        storage.list(RemoteRoot(account, ""), recursive = false)
        connector.disconnect(account)
        for (bad in listOf("{", "[]", """{"other":{"type":"sftp"}}""", """{"acc_x":{"type":"sftp","ssh":"sh"}}""", """{"acc_x":{"type":"local"}}""", """{"acc_x":{"type":"crypt","remote":":sftp,ssh=sh:"}}""")) {
            assertEquals(bad, ErrorKind.UNKNOWN, failure { connector.importConfig(bad) })
        }
    }

    private class Page(val status: Int, val location: String?, val body: String)

    private suspend fun get(address: String): Page = withContext(Dispatchers.IO) {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply { instanceFollowRedirects = false }
        val status = connection.responseCode
        val stream = if (status >= 400) connection.errorStream else connection.inputStream
        Page(status, connection.getHeaderField("Location"), stream?.reader()?.readText().orEmpty())
    }

    /** Plays the browser: takes the redirect to the service, but answers in its place. */
    private suspend fun browser(url: String, answer: String): Page {
        val redirect = get(url).location!!
        val state = Regex("[?&]state=([^&]+)").find(redirect)!!.groupValues[1]
        return get("http://127.0.0.1:53682/?state=$state&$answer")
    }

    @Test
    fun refusedInTheBrowser() = runBlocking {
        val page = CompletableDeferred<Page>()
        val outcome = connect("gdrive", reply = { step ->
            if (step is ConnectStep.OpenBrowser) launch { page.complete(browser(step.url, "error=access_denied")) }
            null
        })
        assertEquals(ErrorKind.ACCESS_DENIED, outcome.failure)
        assertTrue(page.await().body, "Sign-in did not work" in page.await().body)
        assertNothingUnfinished()
    }

    @Test
    fun cancellingASignInFreesThePort() = runBlocking {
        repeat(2) {
            val opened = CompletableDeferred<String>()
            val attempt = launch { connect("dropbox", reply = { step -> (step as? ConnectStep.OpenBrowser)?.let { opened.complete(it.url) }; null }) }
            assertTrue(opened.await().startsWith("http://127.0.0.1:53682/auth?state="))
            attempt.cancelAndJoin()
            assertEquals("stopped", rc.call("config/oauthstatus").text("status"))
        }
        assertNothingUnfinished()
    }

    /** The whole browser sign-in with an own client id, against a stand-in for the service on this device. */
    @Test
    fun browserSignIn() = runBlocking {
        val requests = mutableListOf<String>()
        val service = MockWebServer()
        service.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += "${request.method} ${request.url.encodedPath} ${request.headers["Authorization"]} ${request.body?.utf8().orEmpty()}"
                val json = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                return when {
                    request.url.encodedPath == "/token" -> json.body("""{"access_token":"fresh","token_type":"Bearer","refresh_token":"r","expires_in":3600}""").build()
                    else -> MockResponse(401, body = """{"result":"error","error":{"code":"not_authorized","description":"401 Unauthorized"}}""")
                }
            }
        }
        service.start()
        val address = service.url("/").toString().trimEnd('/')
        connector.importConfig("""{"acc_mock":{"type":"kdrive","token":"","token_url":"$address/token","auth_url":"$address/auth","endpoint":"$address/api"}}""")
        var page: Page? = null
        val outcome = connect("kdrive", "drive_id" to "1", existing = Account("mock", "kdrive", "Mock"), reply = { step ->
            if (step is ConnectStep.OpenBrowser) launch { page = browser(step.url, "code=c0de") }
            null
        })
        service.close()
        assertTrue("$requests", requests.any { it.startsWith("POST /token") && "code=c0de" in it })
        assertTrue("$requests", requests.any { "Bearer fresh" in it })
        assertEquals("the stand-in rejects everything after the sign-in", ErrorKind.SIGN_IN_EXPIRED, outcome.failure)
        assertTrue(page!!.body, "You are signed in" in page!!.body && "syncpipit://connected" in page!!.body)
        assertNothingUnfinished()
        connector.disconnect(Account("mock", "kdrive", "Mock"))
    }
}
