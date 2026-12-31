package com.riyadm.syncpipit.core.contract

import com.riyadm.syncpipit.core.model.Conflict
import com.riyadm.syncpipit.core.model.ConflictChoice
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.core.plan.SyncPlan
import kotlinx.coroutines.flow.StateFlow

enum class SyncPhase { IDLE, WAKING_SERVER, SCANNING_DEVICE, SCANNING_REMOTE, COMPARING, TRANSFERRING, CLEANING_UP, CANCELLING }

data class ActiveTransfer(val path: String, val upload: Boolean, val bytes: Long, val total: Long, val bytesPerSecond: Long)

data class SyncState(
    val phase: SyncPhase = SyncPhase.IDLE,
    val pairId: String? = null,
    val trigger: Trigger? = null,
    val queued: List<String> = emptyList(),
    val filesDone: Int = 0,
    val filesTotal: Int = 0,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val bytesPerSecond: Long = 0,
    val transfers: List<ActiveTransfer> = emptyList(),
    val startedAt: Long = 0,
) {
    val running get() = phase != SyncPhase.IDLE
}

/** Something that stops unattended sync right now, most important first. */
enum class Blocker {
    AUTOSYNC_OFF, PAIR_OFF, PAIR_AUTOSYNC_OFF, NEEDS_REVIEW, STORAGE_PERMISSION, SIGN_IN_REQUIRED, NO_INTERNET,
    WAITING_FOR_WIFI, METERED_WIFI, WIFI_NOT_ALLOWED, WIFI_NAME_UNKNOWN, ROAMING, SLOW_MOBILE,
    NOT_CHARGING, BATTERY_LOW, BATTERY_SAVER, ACCOUNT_WIFI_ONLY,
}

data class DeviceConditions(
    val online: Boolean = false,
    val wifi: Boolean = false,
    val metered: Boolean = true,
    val roaming: Boolean = false,
    val slowMobile: Boolean = false,
    /** Null when unknown: no permission, location off, or not on Wi-Fi. */
    val ssid: String? = null,
    val charging: Boolean = false,
    val batteryPercent: Int = 100,
    val batterySaver: Boolean = false,
    val batteryOptimised: Boolean = false,
    val storageAccess: Boolean = false,
)

interface SyncController {
    val state: StateFlow<SyncState>
    val conditions: StateFlow<DeviceConditions>

    /** Next planned unattended run per pair, epoch ms. */
    val nextRuns: StateFlow<Map<String, Long>>

    /** Empty [pairIds] means every enabled pair. Manual runs ignore power and network conditions. */
    fun syncNow(pairIds: List<String> = emptyList(), trigger: Trigger = Trigger.MANUAL)
    fun cancel()

    /** Plans without changing anything. */
    suspend fun preview(pair: FolderPair): SyncPlan

    /** The user accepted the preview or the held deletes; clears the hold and runs. */
    suspend fun approve(pairId: String)

    /** The user rejected held deletes: missing files are copied back on the next run. */
    suspend fun restoreMissing(pairId: String)
    suspend fun resolve(conflict: Conflict, choice: ConflictChoice)
    suspend fun restoreFromTrash(items: List<TrashItem>)
    suspend fun emptyTrash(items: List<TrashItem>)

    /** Reasons this pair would not sync by itself now. Empty = good to go. */
    fun blockers(pair: FolderPair): List<Blocker>

    /** Re-reads settings and pairs, re-arms alarms and folder watching. Call after any change. */
    fun reschedule()

    /** Where the file at [path] on the device lives on the remote; differs from [path] in date folders. */
    suspend fun remotePath(pairId: String, path: String): String
    suspend fun createTestPair(accountId: String): FolderPair
    suspend fun sendWakeOnLan(macAddress: String, broadcastAddress: String, port: Int)

    /** Writes a log file for sharing; secrets are always removed, paths when [redactPaths]. */
    suspend fun exportLog(redactPaths: Boolean): java.io.File
}
