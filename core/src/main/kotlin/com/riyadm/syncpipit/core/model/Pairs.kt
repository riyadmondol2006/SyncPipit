package com.riyadm.syncpipit.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SyncMethod(val uploads: Boolean, val downloads: Boolean) {
    TWO_WAY(true, true),
    UPLOAD_ONLY(true, false),
    UPLOAD_THEN_DELETE(true, false),
    UPLOAD_MIRROR(true, false),
    DOWNLOAD_ONLY(false, true),
    DOWNLOAD_THEN_DELETE(false, true),
    DOWNLOAD_MIRROR(false, true);

    /** The first run can remove files that exist today, so the user must see a preview before it runs unattended. */
    val needsReview: Boolean
        get() = this == UPLOAD_THEN_DELETE || this == UPLOAD_MIRROR || this == DOWNLOAD_THEN_DELETE || this == DOWNLOAD_MIRROR

    val writesLocal: Boolean get() = downloads || this == UPLOAD_THEN_DELETE
    val movesSource: Boolean get() = this == UPLOAD_THEN_DELETE || this == DOWNLOAD_THEN_DELETE
    val isMirror: Boolean get() = this == UPLOAD_MIRROR || this == DOWNLOAD_MIRROR
}

@Serializable
enum class ConflictPolicy { KEEP_BOTH, NEWEST_WINS, DEVICE_WINS, REMOTE_WINS, ASK }

@Serializable
data class FolderPair(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val position: Int = 0,
    /** Absolute path, or a content:// tree URI for folders reachable only through the system picker. */
    val localRoot: String,
    val accountId: String,
    /** Relative to the account root, no leading or trailing slash. Empty means the whole account. */
    val remoteRoot: String,
    val method: SyncMethod = SyncMethod.TWO_WAY,
    /** For the "then delete" methods: days to keep the source after a verified copy. 0 deletes at once. */
    val deleteDelayDays: Int = 0,
    val excludeHidden: Boolean = true,
    val excludeSubfolders: Boolean = false,
    val deleteEmptyFolders: Boolean = false,
    /** Bypass the service's recycle bin. */
    val permanentRemoteDelete: Boolean = false,
    val instantUpload: Boolean = false,
    /** One glob per entry, see core.util.NamePattern. */
    val includePatterns: List<String> = emptyList(),
    val excludePatterns: List<String> = emptyList(),
    val conflictPolicy: ConflictPolicy = ConflictPolicy.KEEP_BOTH,
    /** e.g. "{yyyy}/{MM}"; upload-only methods. Null keeps the folder structure. */
    val dateFolderTemplate: String? = null,
    /** Null uses the global schedule. */
    val schedule: Schedule? = null,
    /** Null uses [AppSettings.syncOptions]. */
    val options: SyncOptions? = null,
    val encryption: PairEncryption? = null,
    /** The user has seen a preview for the current folders and method. */
    val reviewed: Boolean = false,
    val hold: PairHold? = null,
    val createdAt: Long = 0,
    /** Counts how often the pair started over. What was synced under an earlier number is void, even with the same folders. */
    val generation: Int = 0,
)

/** Contents (and optionally names) are encrypted on the device in the rclone crypt format. The password is a secret, not stored here. */
@Serializable
data class PairEncryption(val encryptNames: Boolean = true)

/** Why unattended sync is paused for a pair until the user decides. */
@Serializable
data class PairHold(val reason: HoldReason, val deletes: Int = 0, val overwrites: Int = 0, val since: Long = 0)

@Serializable
enum class HoldReason { MASS_DELETE, SOURCE_EMPTY, NOT_REVIEWED }

@Serializable
enum class NetworkChoice { WIFI_ONLY, ANY }

/** Conditions and limits. A pair either uses the global set or carries its own copy. */
@Serializable
data class SyncOptions(
    val autosync: Boolean = true,
    val network: NetworkChoice = NetworkChoice.WIFI_ONLY,
    val allowMeteredWifi: Boolean = true,
    val allowRoaming: Boolean = false,
    val allowSlowMobile: Boolean = true,
    val allowedSsids: List<String> = emptyList(),
    val blockedSsids: List<String> = emptyList(),
    val chargingOnly: Boolean = false,
    val minBatteryPercent: Int = 30,
    val pauseInBatterySaver: Boolean = false,
    /** Bytes, 0 means no limit. */
    val maxUploadWifi: Long = 0,
    val maxDownloadWifi: Long = 0,
    val mobileLimitsSameAsWifi: Boolean = false,
    val maxUploadMobile: Long = 20L * 1024 * 1024,
    val maxDownloadMobile: Long = 20L * 1024 * 1024,
)

@Serializable
sealed interface Schedule {
    @Serializable
    data object Manual : Schedule

    @Serializable
    data class Every(val minutes: Int) : Schedule

    /** ISO day numbers (1 = Monday) and minutes after midnight. */
    @Serializable
    data class Weekly(val days: Set<Int>, val minutesOfDay: List<Int>) : Schedule
}
