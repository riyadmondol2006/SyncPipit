package com.riyadm.syncpipit.sync.run

import com.riyadm.syncpipit.core.contract.ActivityRepository
import com.riyadm.syncpipit.core.contract.BaselineRepository
import com.riyadm.syncpipit.core.contract.ConflictRepository
import com.riyadm.syncpipit.core.contract.PairRepository
import com.riyadm.syncpipit.core.contract.RemoteStorage
import com.riyadm.syncpipit.core.contract.TrashRepository
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.ConflictChoice
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.PairHold
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.core.model.WakeOnLan
import com.riyadm.syncpipit.sync.fs.LocalFs
import java.io.File
import java.io.InputStream
import java.time.ZoneId

/** What a run needs from the rest of the app. Everything Android-specific comes in as a function, so runs can be tested on a computer. */
internal class RunnerDeps(
    val remote: RemoteStorage,
    val pairs: PairRepository,
    val baseline: BaselineRepository,
    val activity: ActivityRepository,
    val conflicts: ConflictRepository,
    val trash: TrashRepository,
    val openFs: (FolderPair) -> LocalFs,
    val provider: (String) -> ProviderSpec? = { null },
    val wake: suspend (WakeOnLan) -> Unit = {},
    /** Wall-clock text of the EXIF date, or null. */
    val captureTime: (InputStream, ZoneId) -> Long? = { _, _ -> null },
    /** Files that appeared, changed or went away, for galleries and music players. */
    val mediaChanged: (List<File>) -> Unit = {},
    val deviceName: () -> String = { "device" },
    val now: () -> Long = System::currentTimeMillis,
    val zone: () -> ZoneId = ZoneId::systemDefault,
)

internal sealed interface RunMode {
    data object Normal : RunMode

    /** The user accepted the removals. [deletes] is how many they were shown; far more than that asks again. */
    data class Approved(val deletes: Int?) : RunMode

    /** The user rejected the removals: what one side is missing is copied back from the other. */
    data object RestoreMissing : RunMode

    /** The user decided the conflict about the one path in [RunRequest.paths]. */
    data class Resolve(val choice: ConflictChoice) : RunMode
}

internal class RunRequest(
    val pair: FolderPair,
    val account: Account,
    val settings: AppSettings,
    val trigger: Trigger,
    val onMobile: Boolean = false,
    val mode: RunMode = RunMode.Normal,
    /** Only these device files, without listing either side. Null for the whole pair. */
    val paths: Set<String>? = null,
)

internal class RunReport(
    val run: SyncRun,
    /** The same run may do better later: something was temporary or a file was in use. */
    val retry: Boolean,
    /** Set when this run put the pair on hold. */
    val newHold: PairHold?,
    val newConflicts: Int,
    /** What stopped the run, or else the first file that failed. */
    val problem: SyncError?,
)
