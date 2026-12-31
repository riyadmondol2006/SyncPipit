package com.riyadm.syncpipit.ui.main.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.ui.components.LocalMessages

/**
 * Starts a sync the user asked for. On mobile data it asks first, because a manual sync ignores the network rules.
 * Pass no ids for all pairs.
 */
@Composable
fun rememberSyncNow(): (List<String>) -> Unit {
    val app = LocalApp.current
    val messages = LocalMessages.current
    val settings by app.settings.settings.collectAsStateWithLifecycle(null)
    val conditions by app.sync.conditions.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf<List<String>?>(null) }

    asking?.let { ids ->
        MobileDataSheet(
            onSync = { dontAskAgain ->
                asking = null
                app.sync.syncNow(ids)
                if (dontAskAgain) messages?.launch { app.settings.update { it.copy(warnManualSyncOnMobile = false) } }
            },
            onDismiss = { asking = null },
        )
    }
    return remember(app) {
        { ids ->
            // A wired connection is neither Wi-Fi nor something to warn about.
            val onMobile = conditions.online && !conditions.wifi && conditions.metered
            if (onMobile && settings?.warnManualSyncOnMobile != false) asking = ids else app.sync.syncNow(ids)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MobileDataSheet(onSync: (Boolean) -> Unit, onDismiss: () -> Unit) {
    var dontAsk by rememberSaveable { mutableStateOf(false) }
    // Before Android 11 the sheet's own window does not know about the navigation bar.
    val bars = WindowInsets.navigationBars
    ModalBottomSheet(onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp).windowInsetsPadding(bars),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.mobile_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.mobile_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(dontAsk, role = Role.Checkbox) { dontAsk = it },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(dontAsk, null)
                Text(stringResource(R.string.mobile_dont_ask), style = MaterialTheme.typography.bodyLarge)
            }
            Button({ onSync(dontAsk) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.mobile_sync)) }
            TextButton(onDismiss, Modifier.fillMaxWidth()) { Text(stringResource(R.string.mobile_wait)) }
        }
    }
}
