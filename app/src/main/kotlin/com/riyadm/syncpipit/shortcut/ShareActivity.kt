package com.riyadm.syncpipit.shortcut

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.ui.settings.RowIcon
import com.riyadm.syncpipit.appContainer
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.ui.accounts.ProviderMark
import com.riyadm.syncpipit.ui.accounts.subtitle
import com.riyadm.syncpipit.ui.components.EmptyState
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.PipitScreen
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import com.riyadm.syncpipit.ui.lock.LockGate
import com.riyadm.syncpipit.ui.settings.FootNote
import com.riyadm.syncpipit.ui.theme.SyncPipitTheme
import com.riyadm.syncpipit.ui.theme.isDark
import com.riyadm.syncpipit.ui.theme.showBars
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** "Upload to a synced folder" in the share sheet of other apps. */
class ShareActivity : AppCompatActivity() {
    private val model by viewModels<ShareModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = appContainer
        val items = sharedItems(intent)
        if (container == null || items.isEmpty() && sharedText(intent) == null) {
            Toast.makeText(this, R.string.share_nothing, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle(null)
            val current = settings ?: return@setContent
            val dark = isDark(current.theme)
            LaunchedEffect(dark) { showBars(dark) }
            SyncPipitTheme(current.theme, current.dynamicColor) {
                CompositionLocalProvider(LocalApp provides container) {
                    LockGate { ShareScreen(items.size.coerceAtLeast(1), model, ::finish) { model.copy(applicationContext, items, sharedText(intent), it) } }
                }
            }
            LaunchedEffect(model.done) { if (model.done) finish() }
        }
    }

    /** Only files that another app serves: a path or our own provider would let a caller upload the app's private files. */
    private fun sharedItems(intent: Intent): List<Uri> {
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        return uris.filter { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority?.substringAfterLast('@')?.startsWith(packageName) == false }
    }

    /** A shared link or note becomes a text file. */
    private fun sharedText(intent: Intent): Pair<String, String>? {
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { intent.action == Intent.ACTION_SEND && it.isNotBlank() } ?: return null
        val name = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf(String::isNotBlank) ?: getString(R.string.share_text_name)
        return "$name.txt" to text
    }
}

class ShareModel : ViewModel() {
    /** Files copied so far, or null while the user chooses. */
    var copied by mutableStateOf<Int?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var done by mutableStateOf(false)
        private set

    /** Takes the files over while this activity still may read them, then leaves the rest to a background job. */
    fun copy(context: Context, items: List<Uri>, text: Pair<String, String>?, destination: ShareDestination) {
        if (copied != null) return
        copied = 0
        failed = false
        viewModelScope.launch {
            val job = withContext(Dispatchers.IO) { ShareJob.create(context) }
            try {
                withContext(Dispatchers.IO) {
                    if (items.isEmpty() && text != null) job.newFile(text.first).writeText(text.second)
                    items.forEachIndexed { index, uri ->
                        ensureActive()
                        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open")
                        input.use { source -> job.newFile(displayName(context, uri)).outputStream().use(source::copyTo) }
                        withContext(Dispatchers.Main) { copied = index + 1 }
                    }
                    job.setDestination(destination)
                }
                ShareUploadWorker.enqueue(context, job)
                Toast.makeText(context, context.getString(R.string.share_started, destination.label), Toast.LENGTH_SHORT).show()
                done = true
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { job.delete() }
                throw e
            } catch (e: Exception) {
                // The sharing app decides what is thrown when a file is gone or no longer allowed.
                Log.w("ShareActivity", "Cannot read a shared file", e)
                withContext(Dispatchers.IO) { job.delete() }
                failed = true
                copied = null
            }
        }
    }

    private fun displayName(context: Context, uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment.orEmpty()
}

@Composable
private fun ShareScreen(count: Int, model: ShareModel, onClose: () -> Unit, onChoose: (ShareDestination) -> Unit) {
    val app = LocalApp.current
    val pairs by app.pairs.pairs.collectAsStateWithLifecycle(emptyList())
    val accounts by app.accounts.accounts.collectAsStateWithLifecycle(emptyList())
    var browsing by rememberSaveable { mutableStateOf<String?>(null) }
    val account = accounts.find { it.id == browsing }
    if (account != null && model.copied == null) return FolderChooser(app, account, { browsing = null }, onChoose)

    PipitScreen(pluralStringResource(R.plurals.share_title, count, count), onBack = onClose) {
        val copied = model.copied
        if (copied != null) {
            item {
                Row(Modifier.pipitItem().padding(vertical = 24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.share_copying, copied, count))
                }
            }
            return@PipitScreen
        }
        if (model.failed) item { Notice(stringResource(R.string.share_read_failed), Tone.ERROR, Modifier.pipitItem(), icon = painterResource(R.drawable.ic_error)) }
        if (accounts.isEmpty()) {
            item { EmptyState(painterResource(R.drawable.ic_cloud), stringResource(R.string.accounts_empty), stringResource(R.string.share_no_account), Modifier.pipitItem()) }
            return@PipitScreen
        }
        val usable = pairs.filter { it.enabled }
        if (usable.isNotEmpty()) {
            item {
                Section(stringResource(R.string.share_pairs), Modifier.pipitItem()) {
                    usable.forEach { pair ->
                        val target = accounts.find { it.id == pair.accountId }?.name.orEmpty()
                        PipitRow(
                            pair.name, summary = listOf(target, pair.remoteRoot).filter(String::isNotEmpty).joinToString(" · "), icon = painterResource(R.drawable.ic_folder),
                            onClick = { onChoose(ShareDestination(pairId = pair.id, label = pair.name)) },
                        )
                    }
                }
                FootNote(stringResource(R.string.share_pairs_note), Modifier.pipitItem().padding(top = 8.dp))
            }
        }
        item {
            Section(stringResource(R.string.share_accounts), Modifier.pipitItem()) {
                accounts.filter { it.status != AccountStatus.SIGN_IN_REQUIRED }.forEach { item -> AccountRow(app, item) { browsing = item.id } }
            }
        }
    }
}

@Composable
private fun AccountRow(app: AppContainer, account: Account, onClick: () -> Unit) {
    Surface(onClick, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            ProviderMark(app.connector.provider(account.providerId))
            Column(Modifier.weight(1f)) {
                Text(account.name, style = MaterialTheme.typography.bodyLarge)
                if (account.subtitle.isNotEmpty()) Text(account.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RowIcon(R.drawable.ic_chevron)
        }
    }
}

@Composable
private fun FolderChooser(app: AppContainer, account: Account, onClose: () -> Unit, onChoose: (ShareDestination) -> Unit) {
    var path by rememberSaveable { mutableStateOf("") }
    var folders by remember { mutableStateOf<List<String>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(path, attempt) {
        folders = null
        failed = false
        try {
            folders = app.remote.folders(account, path).sortedWith(String.CASE_INSENSITIVE_ORDER)
        } catch (_: SyncException) {
            failed = true
        }
    }
    val up = { if (path.isEmpty()) onClose() else path = RelPath.parent(path) }
    BackHandler(onBack = up)
    PipitScreen(
        if (path.isEmpty()) account.name else RelPath.name(path), onBack = up,
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), horizontalArrangement = Arrangement.End) {
                    // The top of some services holds shares or buckets, where no file can be put.
                    Button({ onChoose(ShareDestination(accountId = account.id, folder = path, label = RelPath.name(path))) }, enabled = path.isNotEmpty() && folders != null) {
                        Text(stringResource(R.string.share_here))
                    }
                }
            }
        },
    ) {
        if (path.isNotEmpty()) item { FootNote(account.name + "/" + path, Modifier.pipitItem()) }
        val list = folders
        when {
            failed -> item {
                Notice(stringResource(R.string.share_list_failed), Tone.ERROR, Modifier.pipitItem(), icon = painterResource(R.drawable.ic_error)) {
                    TextButton({ attempt++ }) { Text(stringResource(R.string.action_try_again)) }
                }
            }
            list == null -> item { CircularProgressIndicator(Modifier.padding(32.dp)) }
            list.isEmpty() -> item { FootNote(stringResource(R.string.share_no_folders), Modifier.pipitItem()) }
            else -> item {
                Section(null, Modifier.pipitItem()) {
                    list.forEach { name -> PipitRow(name, icon = painterResource(R.drawable.ic_folder), onClick = { path = RelPath.join(path, name) }) }
                }
            }
        }
    }
}
