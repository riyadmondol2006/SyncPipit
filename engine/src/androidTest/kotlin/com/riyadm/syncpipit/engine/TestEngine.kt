package com.riyadm.syncpipit.engine

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.riyadm.syncpipit.core.contract.ConnectStep
import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** The host's loopback address as the emulator sees it. The servers come from androidTest/servers.sh. */
internal const val HOST = "10.0.2.2"

internal object Port {
    const val SFTP = 18022
    const val SFTP_OTHER_KEY = 18023
    const val FTP = 18021
    const val FTPS_IMPLICIT = 18990
    const val FTPS_EXPLICIT = 18121
    const val WEBDAV = 18080
    const val WEBDAVS = 18443
    const val WEBDAVS_OTHER_CERTIFICATE = 18444
    const val S3 = 18900
    const val SMB = 18445
    const val NEXTCLOUD = 18081
}

/** One engine for all tests of the process, as in the app. */
internal object TestEngine {
    val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    // The config file outlives the process, so its password has to be the same in every run.
    private val secrets = object : SecretStore {
        override suspend fun get(key: String) = "test only".takeIf { key == SecretStore.ENGINE_CONFIG_PASSWORD }
        override suspend fun put(key: String, value: String?) = Unit
        override suspend fun setPin(pin: String?) = Unit
        override suspend fun checkPin(pin: String) = false
        override suspend fun hasPin() = false
    }
    val rc = RcClient(context, secrets)
    val storage = RcloneStorage(context, rc)
    val connector = RcloneConnector(context, rc, storage)

    val files: File get() = File(context.filesDir, "test").apply { mkdirs() }

    fun requireServer(port: Int) {
        val up = try {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 2000) }
            true
        } catch (_: java.io.IOException) {
            false
        }
        assumeTrue("No test server on port $port, start androidTest/servers.sh", up)
    }

    class Outcome(val steps: List<ConnectStep>) {
        val account: Account get() = (steps.last() as? ConnectStep.Done)?.account ?: throw AssertionError("not connected: $steps")
        val failure: ErrorKind get() = (steps.last() as? ConnectStep.Failed)?.error?.kind ?: throw AssertionError("not failed: $steps")
        inline fun <reified T : ConnectStep> all() = steps.filterIsInstance<T>()
    }

    /** Runs a connection attempt; [reply] answers its questions and trusts every server unless told otherwise. */
    suspend fun connect(
        provider: String,
        vararg values: Pair<String, String>,
        existing: Account? = null,
        reply: suspend (ConnectStep) -> String? = { if (it is ConnectStep.ConfirmIdentity) "yes" else null },
    ): Outcome {
        val steps = mutableListOf<ConnectStep>()
        connector.connect(connector.provider(provider), mapOf(*values), existing).collect { step ->
            steps += step
            reply(step)?.let { connector.answer(it) }
        }
        return Outcome(steps)
    }

    suspend fun failure(block: suspend () -> Unit): ErrorKind {
        try {
            block()
        } catch (e: SyncException) {
            return e.error.kind
        }
        throw AssertionError("no error")
    }

    fun file(name: String, content: ByteArray): File = File(files, name).apply { parentFile!!.mkdirs(); writeBytes(content) }

    fun root(account: Account, path: String, pairId: String? = null) = RemoteRoot(account, path, pairId)
}
