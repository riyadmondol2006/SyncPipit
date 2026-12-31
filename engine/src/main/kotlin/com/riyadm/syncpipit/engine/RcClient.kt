package com.riyadm.syncpipit.engine

import android.content.Context
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.contract.TransferProgress
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Talks to the engine. One instance per process. */
class RcClient internal constructor(private val transport: RcTransport, private val dispatcher: CoroutineDispatcher) {
    constructor(context: Context, secrets: SecretStore) :
        this(NativeTransport(context.applicationContext, secrets), engineDispatcher)

    private val groupId = AtomicLong()

    /** For calls that only touch memory or the config file. They cannot be cancelled once started. */
    internal suspend fun call(method: String, input: JsonObject = EMPTY): JsonObject = withContext(dispatcher) {
        transport.start()
        val reply = transport.call(method, input.toString())
        val body = try {
            Json.parseToJsonElement(reply.body).jsonObject
        } catch (e: IllegalArgumentException) {
            throw SyncException(ErrorKind.UNKNOWN, "Unreadable engine reply to $method", e)
        }
        // An error reply repeats the request, passwords included, so nothing but the text may leave this function.
        if (reply.status != 200) throw ErrorClassifier.exception(body.text("error") ?: "status ${reply.status}", input)
        body
    }

    /**
     * For calls that use the network: runs as a background job that is stopped when the coroutine is cancelled.
     * Returns only after the engine has really let go of the files involved.
     */
    internal suspend fun run(method: String, input: JsonObject, onProgress: ((TransferProgress) -> Unit)? = null): JsonObject {
        val group = if (onProgress == null) "calls" else "transfer/${groupId.incrementAndGet()}"
        // Must not be cancelled half-way, or a running job would be left without an owner.
        val job = withContext(NonCancellable) {
            call(method, JsonObject(input + mapOf("_async" to JsonPrimitive(true), "_group" to JsonPrimitive(group))))
        }
        val id = JsonObject(mapOf("jobid" to job.getValue("jobid")))
        var finished = false
        try {
            var pause = FIRST_PAUSE_MS
            while (true) {
                delay(pause)
                pause = (pause * 2).coerceAtMost(LAST_PAUSE_MS)
                val status = call("job/status", id)
                if (onProgress != null) progress(group)?.let(onProgress)
                if (status["finished"]?.jsonPrimitive?.booleanOrNull != true) continue
                finished = true
                if (status["success"]?.jsonPrimitive?.booleanOrNull != true) throw ErrorClassifier.exception(status.text("error").orEmpty(), input)
                return status["output"] as? JsonObject ?: EMPTY
            }
        } finally {
            withContext(NonCancellable) {
                if (!finished) stop(id)
                if (onProgress != null) call("core/stats-delete", objectOf("group" to group))
            }
        }
    }

    private suspend fun stop(id: JsonObject) {
        try {
            call("job/stop", id)
            withTimeoutOrNull(STOP_TIMEOUT_MS) {
                while (call("job/status", id)["finished"]?.jsonPrimitive?.booleanOrNull != true) delay(FIRST_PAUSE_MS)
            }
        } catch (_: SyncException) {
            // The engine no longer knows the job, so there is nothing left to stop.
        }
    }

    private suspend fun progress(group: String): TransferProgress? {
        val stats = call("core/stats", objectOf("group" to group, "short" to true))
        val bytes = stats["bytes"]?.jsonPrimitive?.longOrNull ?: return null
        val total = stats["totalBytes"]?.jsonPrimitive?.longOrNull ?: 0
        return TransferProgress(bytes, total, stats["speed"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: 0)
    }

    private companion object {
        val EMPTY = JsonObject(emptyMap())
        const val FIRST_PAUSE_MS = 10L
        const val LAST_PAUSE_MS = 250L
        const val STOP_TIMEOUT_MS = 15_000L

        /** Requests block their thread, so they must not use up the shared pools. */
        val engineDispatcher: CoroutineDispatcher = Executors.newFixedThreadPool(4) { task ->
            Thread(task, "engine").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

internal fun objectOf(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (key, value) -> key to json(value) })

private fun json(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is String -> JsonPrimitive(value)
    is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k as String to json(v) })
    is Collection<*> -> JsonArray(value.map(::json))
    else -> error("Unsupported type ${value::class}")
}
