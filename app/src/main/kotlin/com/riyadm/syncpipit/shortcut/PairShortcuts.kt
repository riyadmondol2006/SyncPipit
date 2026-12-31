package com.riyadm.syncpipit.shortcut

import android.content.Context
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.core.model.FolderPair
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Home-screen shortcuts that sync one folder pair. */
object PairShortcuts {
    private const val PREFIX = "pair-"

    fun isSupported(context: Context) = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** The launcher asks the user where to put it. */
    fun pin(context: Context, pair: FolderPair) {
        ShortcutManagerCompat.requestPinShortcut(context, info(context, pair.id, pair.name), null)
    }

    /** Keeps the names of pinned shortcuts current and greys out those whose pair is gone. */
    fun start(context: Context, container: AppContainer) {
        appScope.launch {
            container.pairs.pairs.map { pairs -> pairs.associate { it.id to it.name } }.distinctUntilChanged().collect { refresh(context, it) }
        }
    }

    private fun refresh(context: Context, pairs: Map<String, String>) {
        val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
            .map { it.id }
            .filter { it.startsWith(PREFIX) }
        val (alive, gone) = pinned.partition { it.removePrefix(PREFIX) in pairs }
        if (gone.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(context, gone, context.getString(R.string.shortcut_pair_gone))
        if (alive.isNotEmpty()) {
            // Restoring a backup brings a pair back under its old id.
            val shortcuts = alive.map { id -> id.removePrefix(PREFIX).let { info(context, it, pairs.getValue(it)) } }
            ShortcutManagerCompat.enableShortcuts(context, shortcuts)
            ShortcutManagerCompat.updateShortcuts(context, shortcuts)
        }
    }

    private fun info(context: Context, pairId: String, name: String) = ShortcutInfoCompat.Builder(context, PREFIX + pairId)
        .setShortLabel(name)
        .setLongLabel(context.getString(R.string.shortcut_sync_pair, name))
        .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_sync))
        .setIntent(TrampolineActivity.intent(context, pairId))
        .build()
}
