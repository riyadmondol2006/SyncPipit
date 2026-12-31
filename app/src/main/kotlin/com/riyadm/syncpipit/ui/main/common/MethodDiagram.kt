package com.riyadm.syncpipit.ui.main.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.core.model.SyncMethod

/** What happens to a file, drawn as one bar in a container. */
private enum class Bar { KEPT, COPIED, REMOVED }

/**
 * The device (upright) and the remote (wide) with three files each. Solid bars stay, accent bars are the copies, dashed bars
 * are files this method removes. The text beside it says the same, so it has no description of its own.
 */
@Composable
fun MethodDiagram(method: SyncMethod, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.outline
    val kept = MaterialTheme.colorScheme.onSurfaceVariant
    val copied = MaterialTheme.colorScheme.tertiary
    val removed = MaterialTheme.colorScheme.error
    val (device, remote) = when (method) {
        SyncMethod.TWO_WAY -> listOf(Bar.KEPT, Bar.COPIED, Bar.KEPT) to listOf(Bar.COPIED, Bar.KEPT, Bar.KEPT)
        SyncMethod.UPLOAD_ONLY -> listOf(Bar.KEPT, Bar.KEPT, Bar.KEPT) to listOf(Bar.COPIED, Bar.COPIED, Bar.COPIED)
        SyncMethod.UPLOAD_THEN_DELETE -> listOf(Bar.REMOVED, Bar.REMOVED, Bar.REMOVED) to listOf(Bar.COPIED, Bar.COPIED, Bar.COPIED)
        SyncMethod.UPLOAD_MIRROR -> listOf(Bar.KEPT, Bar.KEPT) to listOf(Bar.COPIED, Bar.COPIED, Bar.REMOVED)
        SyncMethod.DOWNLOAD_ONLY -> listOf(Bar.COPIED, Bar.COPIED, Bar.COPIED) to listOf(Bar.KEPT, Bar.KEPT, Bar.KEPT)
        SyncMethod.DOWNLOAD_THEN_DELETE -> listOf(Bar.COPIED, Bar.COPIED, Bar.COPIED) to listOf(Bar.REMOVED, Bar.REMOVED, Bar.REMOVED)
        SyncMethod.DOWNLOAD_MIRROR -> listOf(Bar.COPIED, Bar.COPIED, Bar.REMOVED) to listOf(Bar.KEPT, Bar.KEPT)
    }
    val color = { bar: Bar -> when (bar) { Bar.KEPT -> kept; Bar.COPIED -> copied; Bar.REMOVED -> removed } }
    Canvas(modifier.size(76.dp, 36.dp)) {
        // The device is on the reading side, also in right-to-left languages.
        scale(scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, scaleY = 1f) {
            container(Offset(1.dp.toPx(), 1.dp.toPx()), Size(22.dp.toPx(), 34.dp.toPx()), 5.dp.toPx(), line, device, color)
            container(Offset(45.dp.toPx(), 5.dp.toPx()), Size(30.dp.toPx(), 26.dp.toPx()), 8.dp.toPx(), line, remote, color)
            if (method.uploads && method.downloads) {
                arrow(14.dp.toPx(), kept, toRemote = true)
                arrow(22.dp.toPx(), kept, toRemote = false)
            } else {
                arrow(18.dp.toPx(), kept, toRemote = method.uploads)
            }
        }
    }
}

private fun DrawScope.container(at: Offset, size: Size, radius: Float, line: Color, bars: List<Bar>, color: (Bar) -> Color) {
    drawRoundRect(line, at, size, CornerRadius(radius), Stroke(1.5.dp.toPx()))
    val inset = 6.dp.toPx()
    val step = 6.dp.toPx()
    val middle = at.y + size.height / 2
    repeat(3) { i ->
        val bar = bars.getOrNull(i) ?: return@repeat
        val y = middle + (i - 1) * step
        val dash = if (bar == Bar.REMOVED) PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.5.dp.toPx())) else null
        drawLine(color(bar), Offset(at.x + inset, y), Offset(at.x + size.width - inset, y), 2.5.dp.toPx(), StrokeCap.Round, dash)
    }
}

private fun DrawScope.arrow(y: Float, color: Color, toRemote: Boolean) {
    val from = 28.dp.toPx()
    val to = 40.dp.toPx()
    val tip = if (toRemote) to else from
    val back = if (toRemote) -3.dp.toPx() else 3.dp.toPx()
    val width = 1.75.dp.toPx()
    drawLine(color, Offset(from, y), Offset(to, y), width, StrokeCap.Round)
    drawLine(color, Offset(tip, y), Offset(tip + back, y - 3.dp.toPx()), width, StrokeCap.Round)
    drawLine(color, Offset(tip, y), Offset(tip + back, y + 3.dp.toPx()), width, StrokeCap.Round)
}
