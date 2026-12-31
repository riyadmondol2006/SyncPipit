package com.riyadm.syncpipit.ui.accounts

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.ui.settings.RowIcon
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.ContentMaxWidth
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.settings.ChoiceDialog
import kotlinx.coroutines.launch

private const val STEPS = 4

/** Four short steps. Every one can be skipped, and everything here can be done later from "More". */
@Composable
fun OnboardingScreen(nav: Navigator) {
    val app = LocalApp.current
    val accounts by app.accounts.accounts.collectAsStateWithLifecycle(emptyList())
    var step by rememberSaveable { mutableIntStateOf(0) }
    val finish: (Route?) -> Unit = { next ->
        appScope.launch {
            app.settings.update { it.copy(onboardingDone = true) }
            app.sync.reschedule()
            nav.reset(Route.Home)
            if (next != null) nav.open(next)
        }
    }
    BackHandler(enabled = step > 0) { step-- }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Progress(step, Modifier.weight(1f))
                TextButton({ finish(null) }) { Text(stringResource(R.string.onboarding_skip)) }
            }
            val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
            AnimatedContent(
                step,
                Modifier.weight(1f),
                transitionSpec = {
                    val direction = if (targetState > initialState) forward else -forward
                    slideInHorizontally(tween(220)) { direction * it / 12 } + fadeIn(tween(180)) togetherWith fadeOut(tween(100))
                },
                contentAlignment = Alignment.TopCenter,
            ) { shown ->
                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        when (shown) {
                            0 -> Welcome()
                            1 -> { Heading(R.string.onboarding_permissions, R.string.onboarding_permissions_text); PermissionCards() }
                            2 -> Storage(accounts, nav)
                            else -> WhatToSync(accounts, nav, finish)
                        }
                    }
                }
            }
            Row(
                Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) OutlinedButton({ step-- }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_back)) }
                if (step < STEPS - 1) {
                    val label = when {
                        step == 0 -> R.string.onboarding_start
                        step == 2 && accounts.isEmpty() -> R.string.onboarding_later
                        else -> R.string.action_continue
                    }
                    Button({ step++ }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(label)) }
                }
            }
        }
    }
}

@Composable
private fun Progress(step: Int, modifier: Modifier) {
    val description = stringResource(R.string.onboarding_step, step + 1, STEPS)
    Row(modifier.clearAndSetSemantics { contentDescription = description }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(STEPS) { index ->
            val color = if (index <= step) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.surfaceContainerHighest
            Box(Modifier.weight(1f, fill = false).widthIn(max = 44.dp).fillMaxWidth().height(4.dp).background(color, CircleShape))
        }
    }
}

@Composable
private fun Heading(title: Int, text: Int?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        if (text != null) Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Welcome() {
    Image(painterResource(R.drawable.pipit_mark), null, Modifier.padding(top = 24.dp).size(96.dp))
    Heading(R.string.onboarding_welcome, R.string.onboarding_welcome_text)
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Point(R.drawable.ic_smartphone, R.string.onboarding_direct, R.string.onboarding_direct_text)
        Point(R.drawable.ic_restore, R.string.onboarding_safe, R.string.onboarding_safe_text)
        Point(R.drawable.ic_code, R.string.onboarding_open, R.string.onboarding_open_text)
    }
}

@Composable
private fun Point(icon: Int, title: Int, text: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.secondary)
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The services most people have, then the full list. */
private val common = listOf("gdrive", "onedrive", "dropbox", "nextcloud", "smb", "webdav")

@Composable
private fun Storage(accounts: List<Account>, nav: Navigator) {
    val connector = LocalApp.current.connector
    Heading(R.string.onboarding_storage, R.string.onboarding_storage_text)
    if (accounts.isNotEmpty()) {
        Section(null) {
            accounts.forEach { account ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    ProviderMark(connector.provider(account.providerId))
                    Column(Modifier.weight(1f)) {
                        Text(account.name, style = MaterialTheme.typography.bodyLarge)
                        if (account.subtitle.isNotEmpty()) Text(account.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AccountPill(account.status)
                }
            }
        }
        OutlinedButton({ nav.open(Route.ChooseProvider) }) { Text(stringResource(R.string.onboarding_another)) }
        return
    }
    Section(null) {
        connector.providers.filter { it.id in common }.sortedBy { common.indexOf(it.id) }.forEach { spec -> ProviderRow(spec) { nav.open(Route.Connect(spec.id)) } }
        val more = connector.providers.size - common.size
        PipitRow(
            stringResource(R.string.onboarding_all_services), summary = if (more > 0) stringResource(R.string.onboarding_all_services_text) else null,
            icon = painterResource(R.drawable.ic_search), onClick = { nav.open(Route.ChooseProvider) },
            trailing = { RowIcon(R.drawable.ic_chevron) },
        )
    }
}

@Composable
private fun WhatToSync(accounts: List<Account>, nav: Navigator, finish: (Route?) -> Unit) {
    val app = LocalApp.current
    var choosing by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val access = rememberAccessState()
    val ask = rememberAccessRequests()
    val ready = accounts.isNotEmpty() && access.files
    fun createTest(accountId: String) {
        busy = true
        failed = false
        appScope.launch {
            try {
                finish(Route.PairDetail(app.sync.createTestPair(accountId).id))
            } catch (_: SyncException) {
                failed = true
            }
            busy = false
        }
    }

    Heading(R.string.onboarding_what, R.string.onboarding_what_text)
    if (accounts.isEmpty()) Notice(stringResource(R.string.onboarding_no_account), Tone.NEUTRAL, icon = painterResource(R.drawable.ic_cloud_off))
    else if (!access.files) {
        Notice(stringResource(R.string.onboarding_no_files), Tone.WARNING, icon = painterResource(R.drawable.ic_folder_open)) {
            TextButton(ask.files) { Text(stringResource(R.string.action_allow)) }
        }
    }
    if (failed) Notice(stringResource(R.string.onboarding_test_failed), Tone.ERROR, icon = painterResource(R.drawable.ic_error))
    Option(R.drawable.ic_check_circle, R.string.onboarding_test, R.string.onboarding_test_text, ready && !busy, busy) {
        if (accounts.size == 1) createTest(accounts.first().id) else choosing = true
    }
    Option(R.drawable.ic_create_folder, R.string.onboarding_own, R.string.onboarding_own_text, ready) { finish(Route.PairEditor(accountId = accounts.singleOrNull()?.id)) }
    Option(R.drawable.ic_restore, R.string.onboarding_restore, R.string.onboarding_restore_text, true) { nav.open(Route.Backup) }
    Option(R.drawable.ic_home, R.string.onboarding_look, R.string.onboarding_look_text, true) { finish(null) }
    if (choosing) {
        ChoiceDialog(stringResource(R.string.onboarding_test_where), null, accounts, { it.name }, { choosing = false; createTest(it.id) }, { choosing = false })
    }
}

@Composable
private fun Option(icon: Int, title: Int, text: Int, enabled: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Surface(onClick, enabled = enabled, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        PipitRow(
            stringResource(title), summary = stringResource(text), icon = painterResource(icon), enabled = enabled || busy,
            trailing = {
                if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                else RowIcon(R.drawable.ic_chevron)
            },
        )
    }
}
