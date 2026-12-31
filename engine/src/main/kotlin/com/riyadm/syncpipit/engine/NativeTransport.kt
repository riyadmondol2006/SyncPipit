package com.riyadm.syncpipit.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.system.Os
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.SecureRandom

internal class RcReply(val status: Int, val body: String)

/** Carries one request to the engine. Replaced in unit tests. */
internal interface RcTransport {
    /** Loads the engine if needed. */
    suspend fun start()

    /** Blocks the calling thread. */
    fun call(method: String, input: String): RcReply
}

/** The engine in this process: loaded once, on first use, off the main thread. */
internal class NativeTransport(private val context: Context, private val secrets: SecretStore) : RcTransport {
    override suspend fun start() {
        if (started) return
        startLock.withLock {
            if (started) return
            load(configPassword(secrets))
            started = true
        }
    }

    override fun call(method: String, input: String): RcReply {
        val status = IntArray(1)
        val reply = NativeEngine.rpc(method.toByteArray(), input.toByteArray(), status)
        return RcReply(status[0], String(reply))
    }

    private fun load(password: String) {
        val files = File(context.noBackupFilesDir, "engine").apply { mkdirs() }
        val cache = File(context.cacheDir, "engine").apply { mkdirs() }
        val environment = mapOf(
            "HOME" to files.path,
            "TMPDIR" to cache.path,
            "XDG_CONFIG_HOME" to files.path,
            "XDG_CACHE_HOME" to cache.path,
            "XDG_DATA_HOME" to files.path,
            "RCLONE_CACHE_DIR" to cache.path,
            "SSL_CERT_DIR" to certificateDirs(),
        )
        // The Go runtime copies the environment when the library is loaded.
        for ((name, value) in environment) Os.setenv(name, value, true)
        try {
            System.loadLibrary("syncpipit")
        } catch (e: UnsatisfiedLinkError) {
            throw SyncException(ErrorKind.UNKNOWN, "The engine does not support this device: ${e.message}", e)
        }
        val config = File(files, "rclone.conf")
        rescueConfig(config)
        val options = buildJsonObject {
            put("configPath", config.path)
            put("configPassword", password)
            put("memoryLimitMb", memoryLimitMb())
        }
        NativeEngine.init(options.toString().toByteArray())?.let { error ->
            throw SyncException(ErrorKind.UNKNOWN, String(error))
        }
    }

    /** A soft limit for Go's garbage collector, so that several transfers do not get the app killed. */
    private fun memoryLimitMb(): Long {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return (info.totalMem / (1L shl 20) / 16).coerceIn(128, 512)
    }

    companion object {
        private val startLock = Mutex()

        @Volatile
        private var started = false

        /** Made on first use. */
        suspend fun configPassword(secrets: SecretStore): String {
            secrets.get(SecretStore.ENGINE_CONFIG_PASSWORD)?.let { return it }
            // A new password in place of one that is only out of reach would sign out every account for good.
            if (secrets.has(SecretStore.ENGINE_CONFIG_PASSWORD)) throw SyncException(ErrorKind.UNKNOWN, "The Android Keystore does not answer")
            val password = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
            secrets.put(SecretStore.ENGINE_CONFIG_PASSWORD, password)
            return password
        }

        /** rclone saves by renaming the old file away and the new one into place. A process that dies in between leaves only the old one. */
        internal fun rescueConfig(config: File) {
            if (config.exists()) return
            config.parentFile?.listFiles { file -> file.name.startsWith("${config.name}.old") && file.length() > 0 }?.maxByOrNull { it.lastModified() }?.renameTo(config)
        }

        /**
         * Go reads certificates from files. Since Android 14 the current ones are in a system module, and the
         * copy in /system can be outdated. Certificates the user installed (say, for a home server) come last.
         */
        fun certificateDirs(): String {
            val module = "/apex/com.android.conscrypt/cacerts"
            val current = Build.VERSION.SDK_INT >= 34 && File(module).list()?.isNotEmpty() == true
            val userId = android.os.Process.myUid() / 100_000
            return listOf(if (current) module else "/system/etc/security/cacerts", "/data/misc/user/$userId/cacerts-added").joinToString(":")
        }
    }
}
