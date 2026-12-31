package com.riyadm.syncpipit.engine

import android.annotation.SuppressLint
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The few requests that rclone cannot make while an account is being set up. [pin] is the SHA-256 of a
 * certificate the user chose to trust for this one server; the engine enforces the same pin later.
 */
internal class ServerClient(pin: String?, private val pollMs: Long = 1500) {
    class Login(val page: String, val endpoint: HttpUrl, val token: String)
    class Credentials(val server: HttpUrl, val user: String, val password: String)

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .followSslRedirects(false) // no silent step down to http
        .apply {
            if (pin != null) {
                val trust = PinTrustManager(pin, publicTrust())
                sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust)
                val byName = OkHttpClient().hostnameVerifier
                hostnameVerifier { host, session -> (session.peerCertificates.firstOrNull() as? X509Certificate)?.sha256() == pin || byName.verify(host, session) }
            }
        }.build()

    /** Starts Login Flow v2, or returns null when the server does not offer it. */
    suspend fun startLogin(base: HttpUrl): Login? {
        val request = Request.Builder().url(base.newBuilder().addPathSegments("index.php/login/v2").build()).post(ByteArray(0).toRequestBody())
        val reply = send(request)
        if (reply.code != 200) return null
        val body = reply.json() ?: return null
        val poll = body["poll"] as? JsonObject ?: return null
        val page = body.text("login")?.toHttpUrlOrNull() ?: return null
        val endpoint = poll.text("endpoint")?.toHttpUrlOrNull() ?: return null
        // A server behind a misconfigured proxy hands out http addresses. The app password must not travel that way.
        if (base.isHttps && !(page.isHttps && endpoint.isHttps)) {
            return Login(page.secure(base).toString(), endpoint.secure(base), poll.text("token") ?: return null)
        }
        return Login(page.toString(), endpoint, poll.text("token") ?: return null)
    }

    /** Waits until the user has confirmed the login in the browser. */
    suspend fun awaitLogin(base: HttpUrl, login: Login): Credentials = withTimeoutOrNull(LOGIN_TIMEOUT_MS) {
        while (true) {
            delay(pollMs)
            val reply = try {
                send(Request.Builder().url(login.endpoint).post(FormBody.Builder().add("token", login.token).build()))
            } catch (e: SyncException) {
                if (e.error.kind.transient) continue // the phone may switch networks while the browser is open
                throw e
            }
            if (reply.code != 200) continue
            val body = reply.json() ?: continue
            val server = body.text("server")?.toHttpUrlOrNull()?.takeIf { it.isHttps || !base.isHttps } ?: base
            return@withTimeoutOrNull Credentials(server, body.text("loginName").orEmpty(), body.text("appPassword").orEmpty())
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    } ?: throw SyncException(ErrorKind.TIMEOUT, "The login was not confirmed in time")

    /** The internal user name, which WebDAV addresses use. It can differ from the login name. */
    suspend fun userId(base: HttpUrl, user: String, password: String): String {
        val url = base.newBuilder().addPathSegments("ocs/v1.php/cloud/user").addQueryParameter("format", "json").build()
        val reply = send(Request.Builder().url(url).header("OCS-APIRequest", "true").header("Authorization", basic(user, password)))
        if (reply.code == 401) throw SyncException(ErrorKind.SIGN_IN_EXPIRED, "401 Unauthorized")
        val data = (reply.json()?.get("ocs") as? JsonObject)?.get("data") as? JsonObject
        return data?.text("id") ?: user
    }

    /** rclone's name for the software behind a WebDAV address; it decides how times and hashes are stored. */
    suspend fun vendor(url: HttpUrl, user: String = "", password: String = ""): String {
        if (url.host == "fastmail.com" || url.host.endsWith(".fastmail.com")) return "fastmail"
        val base = ServerUrl.cloudBase(url)
        val request = Request.Builder().url(base.newBuilder().addPathSegment("status.php").build())
        if (user.isNotEmpty()) request.header("Authorization", basic(user, password)) // some servers say nothing without it
        val status = send(request)
        if (status.server.startsWith("rclone/")) return "rclone"
        val product = status.takeIf { it.code == 200 }?.json()?.text("productname")?.lowercase().orEmpty()
        return when {
            product.contains("nextcloud") -> "nextcloud"
            product.contains("infinite scale") -> "infinitescale"
            product.contains("owncloud") -> "owncloud"
            else -> "other"
        }
    }

    private class Reply(val code: Int, val server: String, val body: String) {
        fun json(): JsonObject? = try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
    }

    private suspend fun send(request: Request.Builder): Reply {
        val call = http.newCall(request.header("User-Agent", "SyncPipit").build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(ErrorClassifier.exception(e.toString()))

                override fun onResponse(call: Call, response: Response) {
                    val reply = try {
                        response.use { Reply(it.code, it.header("Server").orEmpty(), it.peekBody(MAX_BODY).string()) }
                    } catch (e: IOException) {
                        return continuation.resumeWithException(ErrorClassifier.exception(e.toString()))
                    }
                    continuation.resume(reply)
                }
            })
        }
    }

    private fun HttpUrl.secure(base: HttpUrl) = if (isHttps) this else newBuilder().scheme("https").host(base.host).port(base.port).build()

    private fun basic(user: String, password: String) = okhttp3.Credentials.basic(user, password, Charsets.UTF_8)

    /** Accepts the pinned certificate, and otherwise whatever is publicly valid. */
    @SuppressLint("CustomX509TrustManager") // stricter checks remain in place for everything but the pinned certificate
    private class PinTrustManager(private val pin: String, private val public: X509TrustManager) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = public.checkClientTrusted(chain, authType)
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (chain.firstOrNull()?.sha256() != pin) public.checkServerTrusted(chain, authType)
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = public.acceptedIssuers
    }

    private companion object {
        const val LOGIN_TIMEOUT_MS = 20 * 60_000L // as long as the server keeps the token
        const val MAX_BODY = 1L shl 20

        fun X509Certificate.sha256() = MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { "%02x".format(it) }

        /** The system's and the user's own certificate authorities, like the engine. */
        fun publicTrust(): X509TrustManager {
            val store = try {
                KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            } catch (_: KeyStoreException) {
                null // not on Android (unit tests): the platform default
            }
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
            return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
        }
    }
}
