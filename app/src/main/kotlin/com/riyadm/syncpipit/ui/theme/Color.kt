package com.riyadm.syncpipit.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Ink and apricot: the pipit's dark back and warm breast. Neutrals carry a hint of the ink blue.
private val Ink = Color(0xFF14212B)
private val Apricot = Color(0xFFFF8A50)

internal val LightColors = lightColorScheme(
    primary = Ink,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDCCA),
    onPrimaryContainer = Color(0xFF3A1505),
    inversePrimary = Color(0xFFFFB58F),
    secondary = Color(0xFFB4481A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4EAEF),
    onSecondaryContainer = Ink,
    tertiary = Apricot,
    onTertiary = Color(0xFF331000),
    tertiaryContainer = Color(0xFFFFE9DF),
    onTertiaryContainer = Color(0xFF4A1C08),
    background = Color.White,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE8EDF1),
    onSurfaceVariant = Color(0xFF50606C),
    surfaceDim = Color(0xFFDDE3E8),
    surfaceBright = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F8FA),
    surfaceContainer = Color(0xFFF0F3F6),
    surfaceContainerHigh = Color(0xFFE9EEF2),
    surfaceContainerHighest = Color(0xFFE2E8ED),
    outline = Color(0xFF7C8B96),
    outlineVariant = Color(0xFFD3DBE1),
    inverseSurface = Ink,
    inverseOnSurface = Color(0xFFF0F3F6),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFFCE1DE),
    onErrorContainer = Color(0xFF5C0E09),
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFFFA477),
    onPrimary = Color(0xFF3A1505),
    primaryContainer = Color(0xFF5C2C14),
    onPrimaryContainer = Color(0xFFFFDCCA),
    inversePrimary = Color(0xFFB4481A),
    secondary = Color(0xFFFFB58F),
    onSecondary = Color(0xFF4A1C08),
    secondaryContainer = Color(0xFF26343F),
    onSecondaryContainer = Color(0xFFDCE6ED),
    tertiary = Apricot,
    onTertiary = Color(0xFF331000),
    tertiaryContainer = Color(0xFF46230F),
    onTertiaryContainer = Color(0xFFFFDCCA),
    background = Color(0xFF0F1519),
    onBackground = Color(0xFFE6ECF0),
    surface = Color(0xFF0F1519),
    onSurface = Color(0xFFE6ECF0),
    surfaceVariant = Color(0xFF26323B),
    onSurfaceVariant = Color(0xFFA6B4BE),
    surfaceDim = Color(0xFF0F1519),
    surfaceBright = Color(0xFF333F48),
    surfaceContainerLowest = Color(0xFF0A0F12),
    surfaceContainerLow = Color(0xFF161E24),
    surfaceContainer = Color(0xFF1A232A),
    surfaceContainerHigh = Color(0xFF232E36),
    surfaceContainerHighest = Color(0xFF2D3942),
    outline = Color(0xFF77868F),
    outlineVariant = Color(0xFF34414A),
    inverseSurface = Color(0xFFE2E8ED),
    inverseOnSurface = Ink,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5C1712),
    onErrorContainer = Color(0xFFFFDAD6),
)

/** Status colours that Material has no slot for. Always paired with an icon or word, never colour alone. */
@Immutable
data class StatusColors(
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

internal val LightStatus = StatusColors(
    success = Color(0xFF1C7A47),
    successContainer = Color(0xFFDDF3E5),
    onSuccessContainer = Color(0xFF0B3A20),
    warning = Color(0xFF8A6100),
    warningContainer = Color(0xFFFFF0C9),
    onWarningContainer = Color(0xFF3F2C00),
)

internal val DarkStatus = StatusColors(
    success = Color(0xFF7FD6A1),
    successContainer = Color(0xFF12402A),
    onSuccessContainer = Color(0xFFCFF3DD),
    warning = Color(0xFFF2C658),
    warningContainer = Color(0xFF43330A),
    onWarningContainer = Color(0xFFFFEBB8),
)
