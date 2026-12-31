package com.riyadm.syncpipit.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

// Used before Android 10; later versions draw their own, and only where there are buttons.
private val LightVeil = Color.argb(0xe6, 0xff, 0xff, 0xff)
private val DarkVeil = Color.argb(0xcc, 0x1b, 0x1b, 0x1b)

/** Lets the app draw behind the system bars, with icons that suit the app's theme, which need not be the system's. */
fun ComponentActivity.showBars(dark: Boolean) {
    val status = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
    // Lists scroll behind the buttons of the navigation bar; both stay readable only with a veil between them.
    enableEdgeToEdge(status, SystemBarStyle.auto(LightVeil, DarkVeil) { dark })
}
