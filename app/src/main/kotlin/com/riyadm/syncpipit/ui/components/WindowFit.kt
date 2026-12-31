package com.riyadm.syncpipit.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** True when the user reads with a font so large that things side by side should go below each other. */
@Composable
fun isLargeText(): Boolean = LocalDensity.current.fontScale >= 1.5f

@Composable
fun windowWidth(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }

@Composable
fun windowHeight(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

/** Two equal buttons side by side, or stacked for large text. Each gets the modifier it has to use. */
@Composable
fun ButtonPair(modifier: Modifier = Modifier, first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (isLargeText()) {
        Column(modifier, Arrangement.spacedBy(8.dp)) {
            val wide = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            first(wide)
            second(wide)
        }
    } else {
        Row(modifier, Arrangement.spacedBy(8.dp)) {
            val half = Modifier.weight(1f).heightIn(min = 52.dp)
            first(half)
            second(half)
        }
    }
}
