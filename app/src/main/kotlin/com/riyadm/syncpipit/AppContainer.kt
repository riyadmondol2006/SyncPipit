package com.riyadm.syncpipit

import androidx.compose.runtime.staticCompositionLocalOf
import com.riyadm.syncpipit.core.contract.AccountConnector
import com.riyadm.syncpipit.core.contract.AccountRepository
import com.riyadm.syncpipit.core.contract.ActivityRepository
import com.riyadm.syncpipit.core.contract.BackupManager
import com.riyadm.syncpipit.core.contract.ConflictRepository
import com.riyadm.syncpipit.core.contract.PairRepository
import com.riyadm.syncpipit.core.contract.RemoteStorage
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.contract.SettingsRepository
import com.riyadm.syncpipit.core.contract.SyncController
import com.riyadm.syncpipit.core.contract.TrashRepository

/** Everything the UI may use. One instance per process, created by [SyncPipitApp]. */
interface AppContainer {
    val accounts: AccountRepository
    val pairs: PairRepository
    val activity: ActivityRepository
    val conflicts: ConflictRepository
    val trash: TrashRepository
    val settings: SettingsRepository
    val secrets: SecretStore
    val backup: BackupManager
    val remote: RemoteStorage
    val connector: AccountConnector
    val sync: SyncController
}

val LocalApp = staticCompositionLocalOf<AppContainer> { error("No AppContainer") }
