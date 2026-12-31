package com.riyadm.syncpipit.ui.main.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.ui.components.LocalShowsMessages

/** True inside a pane that stands beside the list it was opened from; such a pane needs no back arrow. */
val LocalInSecondPane = staticCompositionLocalOf { false }

/** True for a list that shows the chosen item beside it instead of opening it on top. */
val LocalHasSecondPane = staticCompositionLocalOf { false }

/** On wide windows, shows the folder pair list and the opened pair side by side. */
class TwoPaneStrategy(private val enabled: Boolean) : SceneStrategy<NavKey> {
    override fun SceneStrategyScope<NavKey>.calculateScene(entries: List<NavEntry<NavKey>>): Scene<NavKey>? {
        if (!enabled) return null
        val last = entries.lastOrNull() ?: return null
        val detail = last.takeIf { it.metadata[DETAIL] == true }
        val list = (if (detail == null) last else entries.getOrNull(entries.lastIndex - 1)) ?: return null
        val isList = list.metadata[LIST] as? Boolean ?: return null
        // A pair opened from another tab gets the whole window.
        if (detail != null && !isList) return null
        return TwoPaneScene(list, detail, isList, entries.dropLast(1))
    }

    companion object {
        private const val LIST = "pane.list"
        private const val DETAIL = "pane.detail"

        /** For the tabs: [isList] is true while the open tab has something to show beside it. */
        fun list(isList: Boolean): Map<String, Any> = mapOf(LIST to isList)
        val detail: Map<String, Any> = mapOf(DETAIL to true)
    }
}

private data class TwoPaneScene(
    val list: NavEntry<NavKey>,
    val detail: NavEntry<NavKey>?,
    val split: Boolean,
    override val previousEntries: List<NavEntry<NavKey>>,
) : Scene<NavKey> {
    override val key: Any = list.contentKey
    override val entries: List<NavEntry<NavKey>> = listOfNotNull(list, detail)
    override val content: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val listWidth = if (split) (maxWidth * 0.4f).coerceIn(340.dp, 480.dp) else maxWidth
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(listWidth).fillMaxHeight()) {
                    CompositionLocalProvider(LocalHasSecondPane provides split, LocalShowsMessages provides (detail == null)) { list.Content() }
                }
                if (split) {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        if (detail == null) NothingChosen() else CompositionLocalProvider(LocalInSecondPane provides true) { key(detail.contentKey) { detail.Content() } }
                    }
                }
            }
        }
    }
}

@Composable
private fun NothingChosen() {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            stringResource(R.string.folders_choose_one),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
