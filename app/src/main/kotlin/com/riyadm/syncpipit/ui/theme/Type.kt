package com.riyadm.syncpipit.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.riyadm.syncpipit.R

@OptIn(ExperimentalTextApi::class)
private fun hanken(weight: FontWeight) =
    Font(R.font.hanken_grotesk, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

/** Scripts the font does not cover (Bengali, Arabic, CJK...) fall back to the system font. */
val Hanken = FontFamily(hanken(FontWeight.Normal), hanken(FontWeight.Medium), hanken(FontWeight.SemiBold), hanken(FontWeight.Bold))

/** Material's tracking is tuned for Roboto; Hanken Grotesk is spaced for text as it is and only looks loose with it. */
private fun TextStyle.pipit(weight: FontWeight? = null) = copy(fontFamily = Hanken, fontWeight = weight ?: fontWeight, letterSpacing = 0.sp)

internal val PipitTypography = Typography().run {
    copy(
        displayLarge = displayLarge.pipit(FontWeight.SemiBold),
        displayMedium = displayMedium.pipit(FontWeight.SemiBold),
        displaySmall = displaySmall.pipit(FontWeight.SemiBold),
        headlineLarge = headlineLarge.pipit(FontWeight.SemiBold),
        headlineMedium = headlineMedium.pipit(FontWeight.SemiBold),
        headlineSmall = headlineSmall.pipit(FontWeight.SemiBold),
        titleLarge = titleLarge.pipit(FontWeight.SemiBold),
        titleMedium = titleMedium.pipit(FontWeight.SemiBold),
        titleSmall = titleSmall.pipit(FontWeight.SemiBold),
        bodyLarge = bodyLarge.pipit(),
        bodyMedium = bodyMedium.pipit(),
        bodySmall = bodySmall.pipit(),
        labelLarge = labelLarge.pipit(FontWeight.SemiBold),
        labelMedium = labelMedium.pipit(FontWeight.Medium),
        labelSmall = labelSmall.pipit(FontWeight.Medium),
    )
}

/** For counters, sizes and times that update in place. */
val TextStyle.tabular: TextStyle get() = copy(fontFeatureSettings = "tnum")
