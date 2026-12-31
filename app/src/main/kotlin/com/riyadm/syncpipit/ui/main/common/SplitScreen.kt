package com.riyadm.syncpipit.ui.main.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.ui.components.MessageHost
import com.riyadm.syncpipit.ui.components.ScreenPadding
import com.riyadm.syncpipit.ui.components.besideBars
import com.riyadm.syncpipit.ui.components.pipitItem

/**
 * A screen with one thing that matters most. On wide windows [lead] stands still at the side while [rest] scrolls; on
 * phones they are one list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitScreen(
    title: String,
    lead: @Composable () -> Unit,
    rest: LazyListScope.() -> Unit,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    if (onBack != null) IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.action_back)) }
                },
                actions = actions,
                scrollBehavior = scroll,
            )
        },
        snackbarHost = { MessageHost() },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().besideBars(insets), contentAlignment = Alignment.TopCenter) {
            val top = insets.calculateTopPadding() + 4.dp
            val bottom = insets.calculateBottomPadding() + 24.dp
            if (maxWidth < 760.dp) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = top, bottom = bottom),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    item(key = "lead") { Column(Modifier.pipitItem(), Arrangement.spacedBy(8.dp)) { lead() } }
                    rest()
                }
            } else {
                Row(Modifier.widthIn(max = 1200.dp).fillMaxSize()) {
                    Column(
                        Modifier.weight(0.42f).fillMaxHeight().verticalScroll(rememberScrollState())
                            .padding(start = ScreenPadding + 8.dp, end = ScreenPadding, top = top, bottom = bottom),
                        Arrangement.spacedBy(8.dp),
                    ) { lead() }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(0.58f).fillMaxHeight(),
                        contentPadding = PaddingValues(top = top + 8.dp, bottom = bottom),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        content = rest,
                    )
                }
            }
        }
    }
}
