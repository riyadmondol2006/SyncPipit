package com.riyadm.syncpipit.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.ProviderGroup
import com.riyadm.syncpipit.core.model.ProviderSpec

/**
 * Stands in for a service's logo, which is not ours to ship: initials for services, a glyph for protocols. The outline says
 * what kind of storage it is.
 */
@Composable
fun ProviderMark(spec: ProviderSpec, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val shape = when (spec.group) {
        ProviderGroup.CLOUD -> CircleShape
        ProviderGroup.SELF_HOSTED -> RoundedCornerShape(size * 0.3f)
        ProviderGroup.NETWORK -> RoundedCornerShape(size * 0.16f)
        ProviderGroup.OBJECT_STORAGE -> CutCornerShape(size * 0.22f)
    }
    val color = MaterialTheme.colorScheme.onSecondaryContainer
    // The name is always next to it.
    Box(modifier.size(size).background(MaterialTheme.colorScheme.secondaryContainer, shape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val glyph = when (spec.group) {
            ProviderGroup.NETWORK -> if (spec.backend == "smb") R.drawable.ic_lan else R.drawable.ic_dns
            ProviderGroup.OBJECT_STORAGE -> R.drawable.ic_database
            ProviderGroup.CLOUD, ProviderGroup.SELF_HOSTED -> null
        }
        if (glyph != null) {
            Icon(painterResource(glyph), null, Modifier.size(size * 0.5f), tint = color)
        } else {
            // Part of a picture: it must not outgrow its shape in large type.
            val text = with(LocalDensity.current) { (size * 0.38f).toSp() }
            Text(monogram(spec.displayName), color = color, fontSize = text, lineHeight = text, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** "Google Drive" -> "GD", "OneDrive" -> "OD", "Nextcloud" -> "Ne", "pCloud" -> "pC". */
internal fun monogram(name: String): String {
    val words = name.split(' ', '-', '.').filter { it.firstOrNull()?.isLetterOrDigit() == true }
    if (words.size > 1) return words.take(2).joinToString("") { it.take(1).uppercase() }
    val word = words.firstOrNull() ?: return "?"
    val capital = word.drop(1).indexOfFirst(Char::isUpperCase)
    return if (capital >= 0 && word.any(Char::isLowerCase)) "${word[0]}${word[capital + 1]}" else word.take(2)
}
