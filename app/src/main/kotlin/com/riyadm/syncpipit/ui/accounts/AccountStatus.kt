package com.riyadm.syncpipit.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.Quota
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.ui.components.StatusPill
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.settings.sizeText
import com.riyadm.syncpipit.ui.theme.tabular

/** Login and server, whichever are known. */
val Account.subtitle: String get() = listOf(userLabel, server).filter(String::isNotBlank).joinToString(" · ")

@Composable
fun AccountPill(status: AccountStatus) {
    when (status) {
        AccountStatus.CONNECTED -> StatusPill(stringResource(R.string.account_connected), Tone.SUCCESS, icon = painterResource(R.drawable.ic_check))
        AccountStatus.SIGN_IN_REQUIRED -> StatusPill(stringResource(R.string.account_sign_in), Tone.WARNING, icon = painterResource(R.drawable.ic_warning))
        AccountStatus.UNREACHABLE -> StatusPill(stringResource(R.string.account_unreachable), Tone.WARNING, icon = painterResource(R.drawable.ic_cloud_off))
    }
}

/** Used and total space. Turns to the warning colour when little is left; the text says how much. */
@Composable
fun QuotaBar(quota: Quota, modifier: Modifier = Modifier) {
    val used = quota.used ?: quota.total?.let { total -> quota.free?.let { total - it } } ?: return
    val total = quota.total?.takeIf { it > 0 }
    Column(modifier) {
        val nearlyFull = total != null && used >= total * 0.95
        if (total != null) {
            val fraction = (used.toFloat() / total).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                val color = if (nearlyFull) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(color, CircleShape))
            }
        }
        val text = when {
            total == null -> stringResource(R.string.quota_used, sizeText(used))
            nearlyFull -> stringResource(R.string.quota_nearly_full, sizeText((total - used).coerceAtLeast(0)), sizeText(total))
            else -> stringResource(R.string.quota_used_of, sizeText(used), sizeText(total))
        }
        Text(text, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall.tabular, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val QUOTA_AGE = 10 * 60_000L

/** Asks the service how much space is used, which also shows whether the sign-in still works. */
suspend fun refreshAccount(app: AppContainer, id: String, force: Boolean = false) {
    val account = app.accounts.get(id) ?: return
    val conditions = app.sync.conditions.value
    val now = System.currentTimeMillis()
    if (!conditions.online || account.onlyOnSsids.isNotEmpty() && conditions.ssid !in account.onlyOnSsids) return
    if (!force && now - (account.quota?.checkedAt ?: 0) < QUOTA_AGE) return
    val change: (Account) -> Account = try {
        // Null means the service does not tell, possibly without having been asked, so it proves nothing about the sign-in.
        val quota = app.remote.quota(account) ?: return
        ({ it.copy(quota = quota.copy(checkedAt = now), status = AccountStatus.CONNECTED) })
    } catch (e: SyncException) {
        when (e.error.kind) {
            ErrorKind.SIGN_IN_EXPIRED -> ({ it.copy(status = AccountStatus.SIGN_IN_REQUIRED) })
            ErrorKind.HOST_NOT_FOUND, ErrorKind.TIMEOUT -> ({ it.copy(status = AccountStatus.UNREACHABLE) })
            // Says nothing about the account; keep what is known.
            else -> return
        }
    }
    // Read again: the user may have edited it meanwhile.
    app.accounts.get(id)?.let { app.accounts.save(change(it)) }
}
