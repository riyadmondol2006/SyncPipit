package com.riyadm.syncpipit.ui.main.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.SyncMethod
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.main.common.MethodDiagram
import com.riyadm.syncpipit.ui.main.common.explanation
import com.riyadm.syncpipit.ui.main.common.title

/** The seven ways to sync, grouped by direction. */
@Composable
fun MethodPicker(selected: SyncMethod, deviceWritable: Boolean, onChoose: (SyncMethod) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    PipitScreen(stringResource(R.string.method_picker), onBack = onClose, spacing = 8.dp) {
        if (!deviceWritable) {
            item { Notice(stringResource(R.string.method_read_only), Tone.WARNING, Modifier.pipitItem(), icon = painterResource(R.drawable.ic_lock)) }
        }
        val groups = SyncMethod.entries.groupBy { if (it.uploads && it.downloads) R.string.method_group_both else if (it.uploads) R.string.method_group_up else R.string.method_group_down }
        groups.forEach { (title, methods) ->
            item(key = "group-$title") {
                Text(
                    stringResource(title),
                    Modifier.pipitItem().padding(start = 4.dp, top = 12.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            methods.forEach { method ->
                item(key = method.name) { MethodOption(method, method == selected, deviceWritable || !method.writesLocal) { onChoose(method) } }
            }
        }
    }
}

@Composable
private fun MethodOption(method: SyncMethod, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.pipitItem().semantics { role = Role.RadioButton },
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.tertiary) else null,
    ) {
        MethodSummary(method, Modifier.padding(16.dp).alpha(if (enabled) 1f else 0.45f))
    }
}

@Composable
fun MethodSummary(method: SyncMethod, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        MethodDiagram(method, Modifier.padding(top = 2.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(method.title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(method.explanation), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
