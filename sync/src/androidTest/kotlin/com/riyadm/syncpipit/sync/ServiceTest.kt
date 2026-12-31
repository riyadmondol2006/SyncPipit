package com.riyadm.syncpipit.sync

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riyadm.syncpipit.core.model.AutomationSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SyncOptions
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.sync.service.SyncService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** The real service, notifications, watcher and receivers around a fake service. */
@RunWith(AndroidJUnit4::class)
class ServiceTest {
    private val app = Device.app
    private val root = File(Environment.getExternalStorageDirectory(), "Documents/SyncPipit service test")
    private val pair = FolderPair("p", "Holiday", localRoot = root.path, accountId = "a", remoteRoot = "r", options = SyncOptions(minBatteryPercent = 0, network = com.riyadm.syncpipit.core.model.NetworkChoice.ANY))
    private val notifications get() = app.getSystemService(NotificationManager::class.java).activeNotifications.toList()
    private fun title(id: Int) = notifications.find { it.id == id }?.notification?.extras?.getCharSequence("android.title")?.toString()

    @Before fun setUp() {
        Device.allowAllFiles()
        Device.shell("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS")
        root.deleteRecursively()
        root.mkdirs()
        app.remote.dir.listFiles()!!.forEach { it.deleteRecursively() }
        app.baseline.rows.clear()
        app.remote.before = { _, _ -> }
        app.syncController.reschedule()
    }

    @After fun tearDown() {
        app.pairs.pairs.value = emptyList()
        app.settings.settings.update { it.copy(autosync = false, automation = AutomationSettings()) }
        root.deleteRecursively()
        Device.until("the service to stop") { !SyncService.alive }
    }

    @Test fun aManualRunShowsItselfAndEndsTheService() {
        app.pairs.pairs.value = listOf(pair)
        File(root, "a.txt").writeText("x")
        val goOn = CompletableDeferred<Unit>()
        app.remote.before = { op, _ -> if (op == "upload") goOn.await() }
        app.syncController.syncNow(listOf("p"))
        Device.until("the progress notification") { title(1) == "Syncing Holiday" }
        assertTrue("in the foreground", Device.shell("dumpsys activity services ${app.packageName}").contains("isForeground=true"))
        goOn.complete(Unit)
        Device.until("the upload") { app.remote.file("a.txt").exists() }
        Device.until("the end of the service") { !SyncService.alive && notifications.none { it.id == 1 } }
    }

    @Test fun theStopButtonStops() {
        app.pairs.pairs.value = listOf(pair)
        File(root, "a.txt").writeText("x")
        app.remote.before = { op, _ -> if (op == "upload") CompletableDeferred<Unit>().await() }
        val before = app.activity.runs.value.size
        app.syncController.syncNow(listOf("p"))
        Device.until("the progress notification") { title(1) == "Syncing Holiday" }
        notifications.first { it.id == 1 }.notification.actions.single().actionIntent.send()
        Device.until("cancelled") { app.activity.runs.value.getOrNull(before)?.result == RunResult.CANCELLED }
    }

    @Test fun newFilesAreUploadedWhileTheServiceWatches() {
        app.settings.settings.update { it.copy(autosync = true) }
        File(root, "old.txt").writeText("x")
        app.pairs.pairs.value = listOf(pair.copy(instantUpload = true))
        Device.until("the first full run", 30) { app.remote.file("old.txt").exists() }
        Device.until("the quiet notification") { title(2) == "Watching 1 folder" }
        Device.shell("cp '${root.path}/old.txt' '${root.path}/new.txt'")
        Device.until("the new file", 30) { app.remote.file("new.txt").exists() }
        assertEquals(Trigger.INSTANT, app.activity.runs.value.last().trigger)
    }

    @Test fun automationFromAnotherApp() {
        app.pairs.pairs.value = listOf(pair)
        File(root, "a.txt").writeText("x")
        val command = "am broadcast -n ${app.packageName}/${AutomationReceiver::class.java.name} -a syncNow --es folderPairs 'Holi*' --es secret "
        assertTrue("off by default", !Device.shell(command + "geheim").contains("data=\"ok\""))
        val results = CopyOnWriteArrayList<Intent>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { results += intent }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(AutomationReceiver.ACTION_FINISHED), ContextCompat.RECEIVER_EXPORTED)
        try {
            app.settings.settings.update { it.copy(automation = AutomationSettings(true, "geheim")) }
            Device.until("the receiver to be switched on") { Device.shell(command + "falsch").contains("data=\"refused\"") }
            assertTrue(Device.shell(command + "geheim").contains("data=\"ok\""))
            Device.until("the result") { results.isNotEmpty() }
            val result = results.single()
            assertEquals("Holiday", result.getStringExtra("folderPair"))
            assertEquals("SUCCESS", result.getStringExtra("result"))
            assertEquals(1, result.getIntExtra("uploaded", -1))
        } finally {
            app.unregisterReceiver(receiver)
        }
    }

    @Test fun conditionsAreKnown() {
        app.syncController.reschedule()
        Device.until("online") { app.syncController.conditions.value.online }
        val conditions = app.syncController.conditions.value
        assertTrue(conditions.storageAccess)
        assertTrue(conditions.batteryPercent in 1..100)
        assertTrue(app.syncController.blockers(pair).isNotEmpty())
    }

    @Test fun theLogCanBeExported() = runBlocking {
        val file = app.syncController.exportLog(redactPaths = true)
        assertTrue(file.readText().contains("Android"))
        assertNotNull(file.parentFile)
    }
}
