package com.riyadm.syncpipit.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK, BLACK }

@Serializable
enum class RetryMode { ALWAYS, AUTOSYNC_ONLY, NEVER }

@Serializable
data class AppSettings(
    val onboardingDone: Boolean = false,
    val autosync: Boolean = true,
    val schedule: Schedule = Schedule.Every(120),
    val syncOptions: SyncOptions = SyncOptions(),
    val excludePatterns: List<String> = DEFAULT_EXCLUDES,
    val warnManualSyncOnMobile: Boolean = true,
    val retry: RetryMode = RetryMode.ALWAYS,
    val retryWaitMinutes: Int = 5,
    val retryMax: Int = 3,
    val parallelUploads: Boolean = true,
    val parallelDownloads: Boolean = true,
    /** KiB per second, 0 = unlimited. */
    val bandwidthWifiKib: Int = 0,
    val bandwidthMobileKib: Int = 0,
    val safety: SafetySettings = SafetySettings(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    /** BCP 47 tag, empty = system. */
    val language: String = "",
    val swipeTabs: Boolean = false,
    val hideSkippedInActivity: Boolean = true,
    val lock: LockSettings = LockSettings(),
    val automation: AutomationSettings = AutomationSettings(),
    val notifications: NotificationSettings = NotificationSettings(),
    val updates: UpdateSettings = UpdateSettings(),
    val loggingEnabled: Boolean = false,
    /** providerId -> own OAuth client id. The secret is kept in the secret store. */
    val oauthClientIds: Map<String, String> = emptyMap(),
    val historyDays: Int = 30,
) {
    companion object {
        val DEFAULT_EXCLUDES = listOf(".thumbnails", ".trashed-*", ".pending-*", "*.tmp", "Thumbs.db", "desktop.ini", ".DS_Store")
    }
}

@Serializable
data class SafetySettings(
    /** Hold a run that would remove at least [minDeletes] files and [deletePercent] % of the pair. */
    val massDeleteGuard: Boolean = true,
    val minDeletes: Int = 10,
    val deletePercent: Int = 20,
    /** Keep files that sync deletes or overwrites on the device. */
    val localTrash: Boolean = true,
    /** Same on remotes that have no recycle bin of their own. */
    val remoteTrash: Boolean = true,
    val trashDays: Int = 30,
)

@Serializable
data class LockSettings(
    val enabled: Boolean = false,
    val timeoutSeconds: Int = 120,
    val biometrics: Boolean = false,
    val settingsOnly: Boolean = false,
)

@Serializable
data class AutomationSettings(val enabled: Boolean = false, val secret: String = "")

@Serializable
data class NotificationSettings(
    val onChanges: Boolean = false,
    val onErrors: Boolean = true,
    /** Warn when a pair has had no successful sync for this many days. 0 = off. */
    val staleDays: Int = 3,
)

@Serializable
data class UpdateSettings(
    val autoCheck: Boolean = true,
    val wifiOnlyDownload: Boolean = true,
    val skippedVersion: String = "",
    val lastCheck: Long = 0,
)
