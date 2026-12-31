package com.riyadm.syncpipit.sync.fs

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncException
import java.io.File
import java.util.Locale

internal object StorageAccess {
    /** Without it, shared storage lists only some files and the rest would look deleted. */
    fun granted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun isPicked(pair: FolderPair) = pair.localRoot.startsWith("content://")

    fun open(context: Context, pair: FolderPair): LocalFs =
        if (isPicked(pair)) TreeFs(context, Uri.parse(pair.localRoot), File(context.cacheDir, "transfer/${pair.id}"))
        else PathFs(File(pair.localRoot), { check(context, it) }, staging = "incoming-%08x".format(Locale.ROOT, pair.id.hashCode()))

    private fun check(context: Context, root: File) {
        if (!root.path.startsWith("/storage/") && !root.path.startsWith("/sdcard")) return
        if (!granted(context)) throw SyncException(ErrorKind.STORAGE_PERMISSION, "All files access is off")
        val state = Environment.getExternalStorageState(root)
        if (state != Environment.MEDIA_MOUNTED && state != Environment.MEDIA_MOUNTED_READ_ONLY) {
            throw SyncException(ErrorKind.LOCAL_FOLDER_MISSING, "${root.path} is not available (storage is $state)")
        }
    }
}
