package com.riyadm.syncpipit.ui.main.activity

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.contract.remote
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.ProviderGroup
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.util.DateFolders
import com.riyadm.syncpipit.core.util.RelPath
import java.io.File
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lends single files to other apps (see res/xml/shared_files.xml). Its own class, so it never clashes with another provider in the manifest. */
class SharedFiles : FileProvider()

/** A file on this device that another app may read. */
class DeviceFile(val uri: Uri, val name: String, val modified: Long) {
    private val mime: String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT)) ?: "application/octet-stream"

    /** False when no installed app can show it. */
    fun open(context: Context): Boolean = context.start(
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )

    fun share(context: Context): Boolean {
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The share sheet reads the preview from here.
        send.clipData = ClipData.newRawUri(name, uri)
        return context.start(Intent.createChooser(send, null))
    }

    private fun Context.start(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/** Finds and fetches the files behind an activity entry. */
class EventFiles(private val context: Context, private val app: AppContainer) {
    /** The device copy, or null when it is not there any more. */
    suspend fun onDevice(pair: FolderPair, path: String): DeviceFile? = withContext(Dispatchers.IO) {
        if (path.isEmpty()) return@withContext null
        if (pair.localRoot.startsWith("content://")) {
            val file = path.split('/').fold(DocumentFile.fromTreeUri(context, pair.localRoot.toUri())) { folder, name -> folder?.findFile(name) }
            file?.takeIf { it.isFile }?.let { DeviceFile(it.uri, RelPath.name(path), it.lastModified()) }
        } else {
            File(pair.localRoot, path).takeIf { it.isFile && it.canRead() }?.let(::lend)
        }
    }

    /** Copies the remote file into the app's cache. The pair and its folders are not touched. */
    suspend fun fetch(pair: FolderPair, event: SyncEvent): DeviceFile = withContext(Dispatchers.IO) {
        val root = pair.remote(accountOf(pair))
        val folder = File(context.cacheDir, "opened").apply {
            val yesterday = System.currentTimeMillis() - 86_400_000
            listFiles()?.filter { it.lastModified() < yesterday }?.forEach { it.deleteRecursively() }
        }
        val target = File(folder, "${event.id}/${RelPath.name(event.path)}")
        if (!target.parentFile!!.isDirectory && !target.parentFile!!.mkdirs()) throw SyncException(ErrorKind.DEVICE_FULL)
        app.remote.download(root, remotePath(pair, root, event, null), target)
        lend(target)
    }

    suspend fun publicLink(pair: FolderPair, event: SyncEvent, local: DeviceFile?): String? = withContext(Dispatchers.IO) {
        val root = pair.remote(accountOf(pair))
        app.remote.publicLink(root, remotePath(pair, root, event, local))
    }

    private fun lend(file: File) = DeviceFile(FileProvider.getUriForFile(context, "${context.packageName}.files", file), file.name, file.lastModified())

    private suspend fun accountOf(pair: FolderPair): Account = app.accounts.get(pair.accountId) ?: throw SyncException(ErrorKind.REMOTE_FOLDER_MISSING)

    /** Date folders put the file somewhere else than its device path says; the date is the photo's, which is usually the file's. */
    private suspend fun remotePath(pair: FolderPair, root: RemoteRoot, event: SyncEvent, local: DeviceFile?): String {
        val template = pair.dateFolderTemplate ?: return event.path
        val zone = ZoneId.systemDefault()
        val dated = listOfNotNull(local?.modified, event.time).map { RelPath.join(DateFolders.format(template, it, zone), RelPath.name(event.path)) }
        return (dated + event.path).distinct().firstOrNull { app.remote.stat(root, it) != null } ?: throw SyncException(ErrorKind.REMOTE_FOLDER_MISSING, event.path)
    }
}

/** Events after which the remote still has the file. */
private val leavesRemoteCopy = setOf(EventType.UPLOAD, EventType.DOWNLOAD, EventType.DELETE_LOCAL, EventType.MOVE_LOCAL, EventType.MOVE_REMOTE, EventType.CONFLICT)

fun SyncEvent.mayBeOnRemote(pair: FolderPair): Boolean = path.isNotEmpty() && type in leavesRemoteCopy && !(type == EventType.DOWNLOAD && pair.method.movesSource)

/** Links to encrypted files are useless, and plain network shares have none. */
fun SyncEvent.mayHaveLink(pair: FolderPair, group: ProviderGroup): Boolean = mayBeOnRemote(pair) && pair.encryption == null && group != ProviderGroup.NETWORK

/**
 * The copy this event put aside, if it is still kept. Both sides name their copies the same way, so the side has to match
 * too: restoring the other one would overwrite the wrong file.
 */
fun SyncEvent.previousCopy(trash: List<TrashItem>): TrashItem? {
    val path = trashPath ?: return null
    val onDevice = type == EventType.DOWNLOAD || type == EventType.DELETE_LOCAL || type == EventType.MOVE_LOCAL
    return trash.find { it.pairId == pairId && it.trashPath == path && it.onDevice == onDevice }
}
