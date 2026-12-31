package com.riyadm.syncpipit.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/**
 * A file name or path for display. In right-to-left languages it is marked as a left-to-right island, otherwise
 * "2026.xlsx" would read "xlsx.2026". For display only: the marks must not end up in the clipboard.
 */
@Composable
fun fileText(path: String): String = if (LocalLayoutDirection.current == LayoutDirection.Rtl && path.isNotEmpty()) "\u2066$path\u2069" else path
