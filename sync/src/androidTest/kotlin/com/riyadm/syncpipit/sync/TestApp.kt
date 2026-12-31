package com.riyadm.syncpipit.sync

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import java.io.File
import java.util.concurrent.CompletableFuture

/** Hosts the real engine on fake repositories and a fake service, the way the app hosts it on real ones. */
class TestApp : Application(), SyncHost {
    val pairs = FakePairs()
    val accounts = FakeAccounts(Account("a", "nas", "NAS"))
    val baseline = FakeBaseline(pairs)
    val activity = FakeActivity()
    val settings = FakeSettings(AppSettings(autosync = false))
    val remote by lazy { FakeRemote(File(filesDir, "remote").apply { deleteRecursively(); mkdirs() }) }
    override val syncController by lazy { SyncModule.create(this, accounts, pairs, baseline, activity, FakeConflicts(), FakeTrash(), settings, remote) }
}

class PickerActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val start = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", intent.getStringExtra("start"))
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI, start), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        data?.data?.let { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        picked.complete(data?.data)
        finish()
    }

    companion object {
        var picked = CompletableFuture<Uri?>()
    }
}

object Device {
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TestApp

    /** Through a real shell: handing over the command directly would split it at spaces, quotes or not. Needs Android 12. */
    fun shell(command: String): String {
        val (output, input) = automation.executeShellCommandRw("sh")
        ParcelFileDescriptor.AutoCloseOutputStream(input).use { it.write("$command\n".toByteArray()) }
        return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
    }

    fun allowAllFiles() {
        shell("appops set --uid ${app.packageName} MANAGE_EXTERNAL_STORAGE allow")
        until("all files access") { android.os.Environment.isExternalStorageManager() }
    }

    fun until(what: String, seconds: Int = 15, now: () -> Any? = { "" }, check: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!check()) {
            if (System.nanoTime() > end) throw AssertionError("Never happened: $what ${now()}")
            Thread.sleep(50)
        }
    }
}
