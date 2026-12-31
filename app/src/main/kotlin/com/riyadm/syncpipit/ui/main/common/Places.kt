package com.riyadm.syncpipit.ui.main.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.ui.components.fileText
import java.net.URLDecoder

/** A device folder the way a person would name it: which storage, and where on it. */
data class DevicePlace(val storage: Storage, val path: String) {
    enum class Storage { INTERNAL, REMOVABLE, OTHER_APP }

    companion object {
        private val primary = Regex("^/(?:storage/emulated/\\d+|sdcard|storage/self/primary)(?:/(.*))?$")
        private val removable = Regex("^/(?:storage|mnt/media_rw)/([^/]+)(?:/(.*))?$")

        /** [root] is [FolderPair.localRoot]: an absolute path, or the address of a folder from the system picker. */
        fun of(root: String): DevicePlace {
            if (root.startsWith("content://")) return ofTree(root)
            val clean = root.trimEnd('/')
            primary.matchEntire(clean)?.let { return DevicePlace(Storage.INTERNAL, it.groupValues[1]) }
            removable.matchEntire(clean)?.let { return DevicePlace(Storage.REMOVABLE, it.groupValues[2]) }
            return DevicePlace(Storage.INTERNAL, clean.trimStart('/'))
        }

        private fun ofTree(uri: String): DevicePlace {
            // URLDecoder is for forms and would turn "+" into a space; document ids keep it as it is.
            val id = URLDecoder.decode(uri.substringAfterLast("/tree/").substringBefore('/').replace("+", "%2B"), "UTF-8")
            if (!uri.startsWith("content://com.android.externalstorage.documents/")) {
                return DevicePlace(Storage.OTHER_APP, id.substringAfterLast(':').substringAfterLast('/'))
            }
            val path = id.substringAfter(':', "").trim('/')
            return DevicePlace(if (id.startsWith("primary:")) Storage.INTERNAL else Storage.REMOVABLE, path)
        }
    }
}

@Composable
fun DevicePlace.Storage.label(): String = stringResource(
    when (this) {
        DevicePlace.Storage.INTERNAL -> R.string.place_internal
        DevicePlace.Storage.REMOVABLE -> R.string.place_removable
        DevicePlace.Storage.OTHER_APP -> R.string.place_other_app
    },
)

/** "DCIM/Camera", or "SD card: Music" where the storage is not the obvious one. */
@Composable
fun DevicePlace.text(): String {
    val storage = storage.label()
    return when {
        path.isEmpty() -> storage
        this.storage == DevicePlace.Storage.INTERNAL -> fileText(path)
        else -> stringResource(R.string.place_on_storage, storage, fileText(path))
    }
}

@Composable
fun remoteText(account: Account?, remoteRoot: String): String {
    val name = account?.name ?: stringResource(R.string.pair_account_missing)
    return stringResource(R.string.place_on_storage, name, if (remoteRoot.isEmpty()) stringResource(R.string.place_whole_account) else fileText(remoteRoot))
}

/** A pair always has something to be called by, even before it was named. */
fun FolderPair.displayName(): String = name.ifBlank { DevicePlace.of(localRoot).path.substringAfterLast('/').ifEmpty { remoteRoot.substringAfterLast('/') } }
