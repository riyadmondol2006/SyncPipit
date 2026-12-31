package com.riyadm.syncpipit.sync

import android.content.BroadcastReceiver
import android.content.Context
import com.riyadm.syncpipit.core.contract.SyncController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Implemented by the Application class. Services, receivers and jobs reach the engine through it. */
interface SyncHost {
    /** What [SyncModule.create] returned. */
    val syncController: SyncController
}

/** Null when the system started the process without our Application class, as it does while restoring a backup. */
internal fun Context.syncController(): SyncController? = (applicationContext as? SyncHost)?.syncController

/** Lets a receiver suspend. The system allows about ten seconds before it considers the app stuck. */
internal fun BroadcastReceiver.async(block: suspend (BroadcastReceiver.PendingResult) -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch {
        try {
            withTimeoutOrNull(RECEIVER_LIMIT_MS) { block(pending) }
        } finally {
            pending.finish()
        }
    }
}

private const val RECEIVER_LIMIT_MS = 8_000L
