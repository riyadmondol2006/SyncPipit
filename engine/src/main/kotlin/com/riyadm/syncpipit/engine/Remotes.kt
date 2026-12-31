package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException

/** Extra settings the app keeps next to rclone's own in an account's config section. rclone ignores them. */
internal object SettingKey {
    /** Folder on the server that is the account's root, e.g. "share/folder" or "/srv/data". */
    const val ROOT = "syncpipit_root"
    const val SMB_ENCRYPT = "syncpipit_smb_encrypt"

    /** Read by identity.go. */
    const val TLS_HOST = "syncpipit_tls_host"
    const val TLS_PIN = "syncpipit_tls_pin"
}

/** Names of config sections and rclone's "connection strings" that point at them. */
internal object Remotes {
    private val validId = Regex("[A-Za-z0-9_-]+")

    fun account(id: String) = "acc_" + checked(id)
    fun pair(id: String) = "pair_" + checked(id)

    /** `name,option="value":path`. The options replace the stored ones for this call only. */
    fun fs(name: String, path: String = "", options: Map<String, String> = emptyMap()): String =
        name + options.entries.joinToString("") { (key, value) -> ",$key=\"${value.replace("\"", "\"\"")}\"" } + ":" + path

    /** Joins an account's [root], which may start with "/", with a path below it. */
    fun join(root: String, path: String): String = when {
        path.isEmpty() -> root
        root.isEmpty() -> path
        root.endsWith("/") -> root + path
        else -> "$root/$path"
    }

    /** The option that makes a backend delete for good instead of using the service's recycle bin. */
    fun permanentDelete(backend: String, driveType: String?): Map<String, String> = when (backend) {
        "drive" -> mapOf("use_trash" to "false")
        // Microsoft offers this for work and school accounts only.
        "onedrive" -> if (driveType == "personal") emptyMap() else mapOf("hard_delete" to "true")
        "mega", "yandex", "jottacloud", "b2" -> mapOf("hard_delete" to "true")
        else -> emptyMap()
    }

    // Ids come from our own database or from a backup file; anything else could address another remote.
    private fun checked(id: String): String =
        if (validId.matches(id)) id else throw SyncException(ErrorKind.UNKNOWN, "Invalid id")
}
