package com.riyadm.syncpipit.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.ui.settings.RowIcon
import com.riyadm.syncpipit.core.model.ProviderGroup
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.StatusPill
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem

@Composable
fun ChooseProviderScreen(nav: Navigator) {
    val providers = LocalApp.current.connector.providers
    var query by rememberSaveable { mutableStateOf("") }
    val found = providers.filter { it.matches(query) }
    PipitScreen(stringResource(R.string.choose_title), onBack = nav::back) {
        item(key = "search") {
            OutlinedTextField(
                query, { query = it }, Modifier.pipitItem(),
                placeholder = { Text(stringResource(R.string.choose_search)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.choose_clear)) } },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            )
        }
        ProviderGroup.entries.forEach { group ->
            val members = found.filter { it.group == group }
            if (members.isNotEmpty()) item(key = group.name) {
                Section(groupTitle(group), Modifier.pipitItem()) { members.forEach { ProviderRow(it) { nav.open(Route.Connect(it.id)) } } }
            }
        }
        if (found.isEmpty()) {
            item(key = "none") { EmptyState(painterResource(R.drawable.ic_search), stringResource(R.string.choose_none, query.trim()), stringResource(R.string.choose_none_text)) }
        }
    }
}

/** Also finds a service by the protocol behind it: "webdav" lists Nextcloud. */
private fun ProviderSpec.matches(query: String): Boolean {
    val text = query.trim()
    return text.isEmpty() || displayName.contains(text, ignoreCase = true) || backend.contains(text, ignoreCase = true) || id.contains(text, ignoreCase = true)
}

@Composable
private fun groupTitle(group: ProviderGroup) = stringResource(
    when (group) {
        ProviderGroup.CLOUD -> R.string.group_cloud
        ProviderGroup.SELF_HOSTED -> R.string.group_self_hosted
        ProviderGroup.NETWORK -> R.string.group_network
        ProviderGroup.OBJECT_STORAGE -> R.string.group_object
    },
)

@Composable
fun ProviderRow(spec: ProviderSpec, onClick: () -> Unit) {
    MarkedRow({ ProviderMark(spec) }, onClick) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(spec.displayName, style = MaterialTheme.typography.bodyLarge)
            if (spec.beta) StatusPill(stringResource(R.string.beta), Tone.NEUTRAL)
        }
    }
}

/** Leads from a short list of services to all of them; lined up with the rows of [ProviderRow]. */
@Composable
fun AllProvidersRow(onClick: () -> Unit) {
    MarkedRow({ Icon(painterResource(R.drawable.ic_search), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }, onClick) {
        Text(stringResource(R.string.onboarding_all_services), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(R.string.onboarding_all_services_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MarkedRow(mark: @Composable () -> Unit, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Surface(onClick, color = Color.Transparent) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { mark() }
            Column(Modifier.weight(1f), content = content)
            RowIcon(R.drawable.ic_chevron)
        }
    }
}
