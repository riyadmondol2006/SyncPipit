package com.riyadm.syncpipit.ui.main.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.theme.tabular

/** A label and its value on one line; the value drops below when both do not fit. */
@Composable
fun Fact(label: String, value: String, modifier: Modifier = Modifier) {
    FlowRow(modifier.fillMaxWidth().semantics(true) {}, Arrangement.SpaceBetween) {
        Text(label, Modifier.padding(end = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium.tabular)
    }
}

class Fix(val label: String, val go: () -> Unit)

/** The screen where the user can solve this kind of error, if there is one. */
@Composable
fun fixFor(kind: ErrorKind, pair: FolderPair?, nav: Navigator): Fix? = when (kind) {
    ErrorKind.SIGN_IN_EXPIRED, ErrorKind.CERTIFICATE, ErrorKind.HOST_KEY, ErrorKind.NOT_ENCRYPTED, ErrorKind.HOST_NOT_FOUND ->
        pair?.let { Fix(stringResource(R.string.fix_open_account)) { nav.open(Route.AccountEditor(it.accountId)) } }
    ErrorKind.STORAGE_PERMISSION -> Fix(stringResource(R.string.fix_open_permissions)) { nav.open(Route.Permissions) }
    ErrorKind.LOCAL_FOLDER_MISSING, ErrorKind.REMOTE_FOLDER_MISSING, ErrorKind.LOCAL_NOT_WRITABLE, ErrorKind.FILE_TOO_LARGE, ErrorKind.INVALID_NAME ->
        pair?.let { Fix(stringResource(R.string.fix_open_pair)) { nav.open(Route.PairEditor(it.id)) } }
    ErrorKind.NO_NETWORK, ErrorKind.TIMEOUT, ErrorKind.ACCESS_DENIED, ErrorKind.QUOTA_FULL, ErrorKind.DEVICE_FULL, ErrorKind.RATE_LIMITED,
    ErrorKind.FILE_CHANGED, ErrorKind.VERIFY_FAILED, ErrorKind.SERVER_ERROR, ErrorKind.CANCELLED, ErrorKind.TIMES_NOT_KEPT,
    ErrorKind.UNKNOWN,
    -> null
}
