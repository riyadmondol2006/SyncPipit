package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.contract.TransferProgress
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RcClientTest {
    /** One job that finishes after [polls] looks at it, or once it is stopped. */
    private class FakeEngine(var polls: Int = 3, val error: String = "") : RcTransport {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var stopped = false
        override suspend fun start() = Unit
        override fun call(method: String, input: String): RcReply {
            calls += method to Json.parseToJsonElement(input).jsonObject
            return when (method) {
                "job/status" -> {
                    val done = stopped || polls-- <= 0
                    val text = if (stopped) "context canceled" else error
                    RcReply(200, """{"finished":$done,"success":${done && text.isEmpty()},"error":"$text","output":{"answer":42}}""")
                }
                "job/stop" -> RcReply(200, "{}").also { stopped = true }
                "core/stats" -> RcReply(200, """{"bytes":5,"totalBytes":10,"speed":2.7}""")
                "fails" -> RcReply(500, """{"error":"directory not found","input":{"pass":"hunter22"},"path":"fails","status":500}""")
                "garbage" -> RcReply(200, "<html>")
                else -> RcReply(200, """{"jobid":7}""")
            }
        }

        fun methods() = calls.map { it.first }
    }

    private fun TestScope.client(engine: FakeEngine) = RcClient(engine, StandardTestDispatcher(testScheduler))

    private suspend fun failure(block: suspend () -> Unit): SyncException {
        try {
            block()
        } catch (e: SyncException) {
            return e
        }
        throw AssertionError("no exception")
    }

    @Test
    fun runsAsBackgroundJobAndReportsProgress() = runTest {
        val engine = FakeEngine()
        val seen = mutableListOf<TransferProgress>()
        val reply = client(engine).run("syncpipit/upload", objectOf("local" to "/a 🐦"), seen::add)
        assertEquals("42", reply.text("answer"))
        val (method, input) = engine.calls.first()
        assertEquals("syncpipit/upload", method)
        assertEquals("true", input.text("_async"))
        assertEquals("/a 🐦", input.text("local"))
        assertEquals(TransferProgress(5, 10, 2), seen.last())
        assertEquals(input.text("_group"), engine.calls.last { it.first == "core/stats-delete" }.second.text("group"))
        assertFalse(engine.stopped)
    }

    @Test
    fun failedJobIsClassified() = runTest {
        val error = failure { client(FakeEngine(error = "507 Insufficient Storage")).run("x", objectOf()) }.error
        assertEquals(ErrorKind.QUOTA_FULL, error.kind)
    }

    @Test
    fun cancellingStopsTheJobAndWaitsForIt() = runTest {
        val engine = FakeEngine(polls = Int.MAX_VALUE)
        val job = async { client(engine).run("syncpipit/download", objectOf()) {} }
        delay(1000)
        job.cancel()
        try {
            job.await()
            fail()
        } catch (_: CancellationException) {
        }
        testScheduler.advanceUntilIdle()
        assertTrue(engine.stopped)
        assertEquals(listOf("job/stop", "job/status", "core/stats-delete"), engine.methods().takeLast(3))
    }

    @Test
    fun cancellingWhileTheJobIsStartedDoesNotLeakIt() = runTest {
        val engine = FakeEngine(polls = Int.MAX_VALUE)
        val job = async { client(engine).run("syncpipit/download", objectOf()) }
        testScheduler.runCurrent()
        job.cancel()
        testScheduler.advanceUntilIdle()
        assertTrue(engine.methods().isEmpty() || engine.stopped)
    }

    @Test
    fun errorRepliesKeepOnlyTheText() = runTest {
        val error = failure { client(FakeEngine()).call("fails", objectOf("pass" to "hunter22")) }
        assertEquals(ErrorKind.REMOTE_FOLDER_MISSING, error.error.kind)
        assertEquals("directory not found", error.error.detail)
        assertEquals(ErrorKind.UNKNOWN, failure { client(FakeEngine()).call("garbage") }.error.kind)
    }
}
