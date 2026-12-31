package com.riyadm.syncpipit.data

import android.content.Context
import com.riyadm.syncpipit.core.contract.AccountConnector
import com.riyadm.syncpipit.core.contract.BackupManager
import com.riyadm.syncpipit.data.db.SyncDatabase

/** Everything the app stores on the device. Create one per process; nothing is opened before its first use. */
class DataModule(context: Context) {
    private val db = SyncDatabase.open(context)
    private val appFolder = context.dataDir
    val settings = DataStoreSettings(context)
    val secrets = KeystoreSecretStore(context)
    val pairs = RoomPairRepository(db, secrets)
    val accounts = RoomAccountRepository(db, pairs)
    val baseline = RoomBaselineRepository(db)
    val activity = RoomActivityRepository(db)
    val conflicts = RoomConflictRepository(db)
    val trash = RoomTrashRepository(db)

    fun backup(connector: AccountConnector): BackupManager = JsonBackupManager(db, accounts, pairs, settings, secrets, connector, appFolder)
}
