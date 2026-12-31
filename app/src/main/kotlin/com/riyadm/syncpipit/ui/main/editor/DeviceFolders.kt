package com.riyadm.syncpipit.ui.main.editor

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class StorageRoot(val name: String, val path: String, val removable: Boolean)

/** Folders in shared storage, on SD cards and on USB drives, for the folder picker. */
class DeviceFolders(private val context: Context) {
    suspend fun roots(): List<StorageRoot> = withContext(Dispatchers.IO) {
        val manager = context.getSystemService(StorageManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) {
            manager.storageVolumes.filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
                .mapNotNull { volume -> volume.directory?.let { StorageRoot(volume.getDescription(context), it.path, volume.isRemovable) } }
        } else {
            // Our own folder on each volume tells where that volume starts.
            context.getExternalFilesDirs(null).filterNotNull().mapNotNull { own ->
                val root = File(own.path.substringBefore("/Android/"))
                manager.getStorageVolume(root)?.let { StorageRoot(it.getDescription(context), root.path, it.isRemovable) }
            }
        }
    }

    /** Sub-folder names, sorted the way people sort, or null for a folder Android keeps closed, such as Android/data. */
    suspend fun children(path: String): List<String>? = withContext(Dispatchers.IO) {
        File(path).listFiles { file -> file.isDirectory }?.map { it.name }?.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    /** [path] itself or the closest folder above it that still exists; empty when even its storage is gone. */
    suspend fun nearest(path: String): String = withContext(Dispatchers.IO) { nearestExisting(File(path)) }

    suspend fun create(parent: String, name: String): String = withContext(Dispatchers.IO) {
        val folder = File(parent, name)
        if (!folder.isDirectory && !folder.mkdir()) throw SyncException(ErrorKind.LOCAL_NOT_WRITABLE, folder.path)
        folder.path
    }

    /** Null when the folder is not there, for example because its SD card is out: that says nothing about write access. */
    suspend fun isWritable(root: String): Boolean? = withContext(Dispatchers.IO) {
        if (root.startsWith("content://")) {
            val uri = root.toUri()
            context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission } && DocumentFile.fromTreeUri(context, uri)?.canWrite() == true
        } else {
            File(root).takeIf { it.isDirectory }?.canWrite()
        }
    }

    /**
     * Keeps access to a folder from the system picker, or returns its plain path when that already allows everything. Before
     * Android 11 a memory card can only be read by path; the picker is the one way to write to it.
     */
    suspend fun adopt(tree: Uri): String = withContext(Dispatchers.IO) {
        val plain = File(deviceKey(tree.toString()))
        if (plain.path.startsWith("/storage/") && plain.canRead() && plain.canWrite() && plain.listFiles() != null) return@withContext plain.path
        val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.takePersistableUriPermission(tree, both)
        } catch (_: SecurityException) {
            // Some providers only hand out read access; the methods that write are then switched off.
            context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        tree.toString()
    }
}

/** Stops at the top of a storage: the system folders above it are not for choosing. */
internal fun nearestExisting(start: File): String {
    var folder: File? = start
    while (folder != null && !folder.isDirectory) folder = folder.parentFile
    val path = folder?.path.orEmpty()
    return if (path in setOf("", "/", "/storage", "/storage/emulated", "/mnt", "/mnt/media_rw")) "" else path
}
