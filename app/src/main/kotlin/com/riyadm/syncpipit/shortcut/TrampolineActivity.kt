package com.riyadm.syncpipit.shortcut

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.appContainer
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.nav.Route
import kotlinx.coroutines.launch

/**
 * Starts a sync from a launcher shortcut without opening the app.
 *
 * Guarded by a signature permission: launchers start shortcuts under this app's own identity, other apps are refused and have
 * to use the automation interface with its secret.
 */
class TrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        val container = appContainer
        if (container != null && intent.action == ACTION_SYNC_NOW) {
            val pairId = intent.getStringExtra(EXTRA_PAIR)
            appScope.launch { sync(app, container, pairId) }
        }
        finish()
    }

    private suspend fun sync(context: Context, container: AppContainer, pairId: String?) {
        val pairs = container.pairs.all()
        val pair = pairs.find { it.id == pairId }
        val message = when {
            pairId != null && pair == null -> context.getString(R.string.shortcut_pair_gone)
            pairs.none { it.enabled } && pair == null -> context.getString(R.string.shortcut_nothing_to_sync)
            pair != null -> context.getString(R.string.shortcut_syncing_pair, pair.name)
            else -> context.getString(R.string.shortcut_syncing_all)
        }
        when {
            pair != null -> container.sync.syncNow(listOf(pair.id))
            pairId == null && pairs.any { it.enabled } -> container.sync.syncNow()
            else -> context.startActivity(AppLinks.open(context, Route.Folders))
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val ACTION_SYNC_NOW = "com.riyadm.syncpipit.action.SYNC_NOW"
        const val EXTRA_PAIR = "pair"

        fun intent(context: Context, pairId: String?): Intent = Intent(context, TrampolineActivity::class.java)
            .setAction(ACTION_SYNC_NOW)
            .apply { if (pairId != null) putExtra(EXTRA_PAIR, pairId) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
}
