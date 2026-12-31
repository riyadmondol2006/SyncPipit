package com.riyadm.syncpipit.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.ThemeMode
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.SwitchRow
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.theme.DarkColors
import com.riyadm.syncpipit.ui.theme.LightColors
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

@Composable
fun AppearanceScreen(nav: Navigator) {
    SettingsScreen(stringResource(R.string.appearance_title), nav::back) { settings ->
        val s = settings.value
        item {
            Section(stringResource(R.string.theme_title), Modifier.pipitItem()) {
                ThemePicker(s.theme) { mode -> settings.update { it.copy(theme = mode) } }
                if (Build.VERSION.SDK_INT >= 31) {
                    SwitchRow(
                        stringResource(R.string.dynamic_color), s.dynamicColor, { on -> settings.update { it.copy(dynamicColor = on) } },
                        summary = stringResource(R.string.dynamic_color_summary),
                    )
                }
            }
        }
        item {
            Section(stringResource(R.string.language_title), Modifier.pipitItem()) {
                LanguageRow(s.language) { tag -> settings.update { it.copy(language = tag) } }
            }
        }
        item {
            Section(stringResource(R.string.behaviour_title), Modifier.pipitItem()) {
                SwitchRow(stringResource(R.string.swipe_tabs), s.swipeTabs, { on -> settings.update { it.copy(swipeTabs = on) } }, summary = stringResource(R.string.swipe_tabs_summary))
                SwitchRow(
                    stringResource(R.string.hide_skipped), s.hideSkippedInActivity, { on -> settings.update { it.copy(hideSkippedInActivity = on) } },
                    summary = stringResource(R.string.hide_skipped_summary),
                )
            }
        }
    }
}

@Composable
private fun ThemePicker(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val large = LocalDensity.current.fontScale > 1.3f
    val modes = ThemeMode.entries
    Column(Modifier.selectableGroup().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Four names do not fit side by side in large type.
        modes.chunked(if (large) 2 else 4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { mode -> ThemeOption(mode, mode == selected, { onSelect(mode) }, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ThemeOption(mode: ThemeMode, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier.clip(MaterialTheme.shapes.medium).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.tertiary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.fillMaxWidth().height(76.dp).clip(MaterialTheme.shapes.small).border(border, MaterialTheme.shapes.small)) {
            when (mode) {
                ThemeMode.SYSTEM -> Row {
                    Miniature(LightColors, LightColors.surface, Modifier.weight(1f))
                    Miniature(DarkColors, DarkColors.surface, Modifier.weight(1f))
                }
                ThemeMode.LIGHT -> Miniature(LightColors, LightColors.surface)
                ThemeMode.DARK -> Miniature(DarkColors, DarkColors.surface)
                ThemeMode.BLACK -> Miniature(DarkColors, Color.Black)
            }
        }
        Text(
            themeText(mode), Modifier.padding(top = 6.dp, bottom = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

/** The real colours of the theme on a tiny list. */
@Composable
private fun Miniature(colors: ColorScheme, background: Color, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().fillMaxHeight().background(background).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth(0.6f).height(6.dp).background(colors.onSurface, CircleShape))
        Box(Modifier.fillMaxWidth().height(18.dp).background(colors.surfaceContainerHigh, MaterialTheme.shapes.extraSmall))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(12.dp).background(colors.tertiary, CircleShape))
            Box(Modifier.weight(1f).height(4.dp).background(colors.outlineVariant, CircleShape))
        }
    }
}

@Composable
private fun LanguageRow(tag: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val tags = remember { appLanguages(context) }
    val system = stringResource(R.string.language_system)
    var open by rememberSaveable { mutableStateOf(false) }
    PipitRow(
        stringResource(R.string.language_app),
        summary = if (tag.isEmpty()) system else languageName(tag),
        icon = painterResource(R.drawable.ic_language),
        onClick = { open = true },
    )
    if (open) {
        ChoiceDialog(
            stringResource(R.string.language_title), tag, listOf("") + tags, { if (it.isEmpty()) system else languageName(it) },
            { chosen ->
                open = false
                onChange(chosen)
                AppCompatDelegate.setApplicationLocales(if (chosen.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(chosen))
            },
            { open = false },
            text = if (tags.size < 2) stringResource(R.string.language_more) else null,
        )
    }
}

/** In its own language, so that people find theirs. */
private fun languageName(tag: String): String {
    val locale = Locale.forLanguageTag(tag)
    return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
}

/** The languages this build has texts for, from the list that the build generates. */
@SuppressLint("DiscouragedApi")
private fun appLanguages(context: Context): List<String> {
    val resources = context.resources
    val id = resources.getIdentifier("_generated_res_locale_config", "xml", resources.getResourcePackageName(R.string.app_name))
    if (id == 0) return listOf("en")
    val tags = mutableListOf<String>()
    resources.getXml(id).use { xml ->
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == XmlPullParser.START_TAG && xml.name == "locale") {
                xml.getAttributeValue("http://schemas.android.com/apk/res/android", "name")?.let(tags::add)
            }
        }
    }
    return tags.sortedBy(::languageName)
}
