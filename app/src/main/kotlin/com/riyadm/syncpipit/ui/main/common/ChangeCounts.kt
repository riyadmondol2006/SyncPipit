package com.riyadm.syncpipit.ui.main.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.ui.components.Formats
import com.riyadm.syncpipit.ui.components.isLargeText
import com.riyadm.syncpipit.ui.theme.tabular

/** What one run did, always in the same four places so it can be read at a glance. */
@Composable
fun ChangeCounts(run: SyncRun, formats: Formats, modifier: Modifier = Modifier) {
    FlowRow(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(16.dp), maxItemsInEachRow = if (isLargeText()) 1 else 2) {
        Count(run.uploaded, R.string.count_uploaded, R.drawable.ic_upload, formats, Modifier.weight(1f))
        Count(run.downloaded, R.string.count_downloaded, R.drawable.ic_download, formats, Modifier.weight(1f))
        Count(run.deletedLocal, R.string.count_deleted_device, R.drawable.ic_smartphone, formats, Modifier.weight(1f))
        Count(run.deletedRemote, R.string.count_deleted_remote, R.drawable.ic_cloud, formats, Modifier.weight(1f))
    }
}

@Composable
private fun Count(count: Int, label: Int, @DrawableRes icon: Int, formats: Formats, modifier: Modifier) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.semantics(true) {}, Arrangement.spacedBy(10.dp)) {
        Icon(painterResource(icon), null, Modifier.padding(top = 4.dp).size(20.dp), tint = quiet)
        Column {
            Text(formats.count(count), style = MaterialTheme.typography.titleLarge.tabular, color = if (count == 0) quiet else MaterialTheme.colorScheme.onSurface)
            Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = quiet)
        }
    }
}
