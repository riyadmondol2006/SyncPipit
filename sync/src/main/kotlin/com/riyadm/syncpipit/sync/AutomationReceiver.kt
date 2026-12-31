package com.riyadm.syncpipit.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.riyadm.syncpipit.core.model.SyncRun

/**
 * Lets automation apps control sync. Disabled as a component until the user turns automation on in the settings.
 *
 * `am broadcast -n <package>/com.riyadm.syncpipit.sync.AutomationReceiver -a syncNow --es secret … --es folderPairs "Camera,Doc*"`
 */
class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val engine = context.syncController() as? AutomationTarget ?: return
        val command = AutomationCommand(
            action = intent.action.orEmpty(),
            secret = intent.getStringExtra(EXTRA_SECRET).orEmpty(),
            folderPairs = intent.getStringExtra(EXTRA_PAIRS) ?: intent.getStringExtra(EXTRA_PAIR).orEmpty(),
        )
        val wantsResult = isOrderedBroadcast
        async { pending ->
            val answer = engine.automate(command)
            if (wantsResult) pending.resultData = answer
        }
    }

    companion object {
        const val EXTRA_SECRET = "secret"
        const val EXTRA_PAIRS = "folderPairs"
        const val EXTRA_PAIR = "folderPair"

        /** Sent after every run while automation is on. */
        const val ACTION_FINISHED = "com.riyadm.syncpipit.SYNC_FINISHED"
        const val EXTRA_RESULT = "result"
        const val EXTRA_UPLOADED = "uploaded"
        const val EXTRA_DOWNLOADED = "downloaded"
        const val EXTRA_DELETED = "deleted"
        const val EXTRA_FAILED = "failed"

        internal fun finished(run: SyncRun) = Intent(ACTION_FINISHED)
            .putExtra(EXTRA_PAIR, run.pairName)
            .putExtra(EXTRA_RESULT, run.result.name)
            .putExtra(EXTRA_UPLOADED, run.uploaded)
            .putExtra(EXTRA_DOWNLOADED, run.downloaded)
            .putExtra(EXTRA_DELETED, run.deletedLocal + run.deletedRemote)
            .putExtra(EXTRA_FAILED, run.failed)
    }
}

internal interface AutomationTarget {
    suspend fun automate(command: AutomationCommand): String
}
