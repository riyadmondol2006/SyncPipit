package com.riyadm.syncpipit.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.BuildConfig
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.pipitItem

internal const val REPO_URL = "https://github.com/" + BuildConfig.UPDATE_REPO

@Composable
fun AboutScreen(nav: Navigator) {
    val context = LocalContext.current
    PipitScreen(stringResource(R.string.about_title), onBack = nav::back) {
        item {
            Row(Modifier.pipitItem().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Image(painterResource(R.drawable.pipit_mark), null, Modifier.size(72.dp))
                Column {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                    Text(stringResource(R.string.version_number, BuildConfig.VERSION_NAME), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(stringResource(R.string.about_text), Modifier.pipitItem(), style = MaterialTheme.typography.bodyLarge)
        }
        item {
            Section(null, Modifier.pipitItem()) {
                PipitRow(
                    stringResource(R.string.about_source), summary = REPO_URL.removePrefix("https://"), icon = painterResource(R.drawable.ic_code),
                    onClick = { context.openUrl(REPO_URL) }, trailing = { RowIcon(R.drawable.ic_open_in) },
                )
                PipitRow(
                    stringResource(R.string.licenses_title), summary = stringResource(R.string.about_licenses_summary), icon = painterResource(R.drawable.ic_license),
                    onClick = { nav.open(Route.Licenses) }, trailing = { RowIcon(R.drawable.ic_chevron) },
                )
            }
        }
        item {
            Section(stringResource(R.string.privacy_title), Modifier.pipitItem()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(R.string.privacy_files, R.string.privacy_no_tracking, R.string.privacy_contacts, R.string.privacy_secrets, R.string.privacy_location, R.string.privacy_delete)
                        .forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
        item { FootNote(stringResource(R.string.about_trademarks), Modifier.pipitItem()) }
    }
}
