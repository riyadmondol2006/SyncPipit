package com.riyadm.syncpipit.ui.main.editor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.ui.components.LocalMessages
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.PipitRow
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem

/** Browses shared storage, SD cards and USB drives. [onChoose] gets a path, or a content address from the system picker. */
@Composable
fun DeviceFolderPicker(folders: DeviceFolders, start: String, onPermissions: () -> Unit, onChoose: (String) -> Unit, onClose: () -> Unit) {
    val app = LocalApp.current
    val messages = LocalMessages.current
    val conditions by app.sync.conditions.collectAsStateWithLifecycle()
    var roots by remember { mutableStateOf<List<StorageRoot>?>(null) }
    var path by rememberSaveable { mutableStateOf(start.takeIf { it.startsWith("/") }.orEmpty()) }
    var listing by remember { mutableStateOf<Listing>(Listing.Loading) }
    var attempt by remember { mutableIntStateOf(0) }
    val system = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) messages?.launch { onChoose(folders.adopt(uri)) }
    }

    LaunchedEffect(Unit) { roots = folders.roots() }
    LaunchedEffect(path, attempt, conditions.storageAccess) {
        if (path.isEmpty()) return@LaunchedEffect
        listing = Listing.Loading
        listing = try {
            Listing.Folders(folders.children(path))
        } catch (e: SyncException) {
            Listing.Failed(e.error)
        }
    }

    val known = roots
    val volume = known?.filter { path == it.path || path.startsWith("${it.path}/") }?.maxByOrNull { it.path.length }
    val top = stringResource(R.string.picker_storages)
    val inside = if (volume == null) emptyList() else path.removePrefix(volume.path).split('/').filter { it.isNotEmpty() }
    val crumbs = buildList {
        add(Crumb(top) { path = "" })
        if (volume != null) {
            add(Crumb(volume.name) { path = volume.path })
            inside.forEachIndexed { index, name -> add(Crumb(name) { path = volume.path + "/" + inside.take(index + 1).joinToString("/") }) }
        }
    }
    val atTop = path.isEmpty()
    FolderBrowser(
        title = stringResource(R.string.picker_device_title),
        crumbs = crumbs,
        listing = if (known == null) Listing.Loading else listing,
        onOpen = { path = "$path/$it" },
        onUp = if (atTop) null else { { path = if (volume == null || path == volume.path) "" else path.substringBeforeLast('/') } },
        onClose = onClose,
        onRetry = { attempt++ },
        choose = stringResource(R.string.picker_use, inside.lastOrNull() ?: volume?.name.orEmpty()),
        onChoose = if (atTop) null else { { onChoose(path) } },
        onCreate = if (atTop) null else { { name -> messages?.launch { path = folders.create(path, name) } } },
        entrance = if (!atTop || known == null) null else {
            {
                if (!conditions.storageAccess) {
                    item {
                        Notice(stringResource(R.string.card_storage_text), Tone.WARNING, Modifier.pipitItem().padding(vertical = 8.dp), title = stringResource(R.string.card_storage_title)) {
                            TextButton(onPermissions) { Text(stringResource(R.string.card_allow)) }
                        }
                    }
                }
                items(known, key = { it.path }) { root ->
                    PipitRow(root.name, Modifier.pipitItem(), icon = painterResource(if (root.removable) R.drawable.ic_sd_card else R.drawable.ic_smartphone), onClick = { path = root.path })
                }
                item {
                    PipitRow(
                        stringResource(R.string.picker_system),
                        Modifier.pipitItem(),
                        summary = stringResource(R.string.picker_system_text),
                        icon = painterResource(R.drawable.ic_folder_open),
                        onClick = { system.launch(null) },
                    )
                }
            }
        },
    )
}

/** Browses a connected account. Folders already seen are shown at once when going back. */
@Composable
fun RemoteFolderPicker(account: Account, start: String, onChoose: (String) -> Unit, onClose: () -> Unit) {
    val app = LocalApp.current
    val messages = LocalMessages.current
    var path by rememberSaveable { mutableStateOf(start) }
    var attempt by remember { mutableIntStateOf(0) }
    val seen = remember { mutableStateMapOf<String, Listing>() }

    LaunchedEffect(path, attempt) {
        if (seen[path] is Listing.Folders) return@LaunchedEffect
        seen[path] = Listing.Loading
        seen[path] = try {
            Listing.Folders(app.remote.folders(account, path).sortedWith(String.CASE_INSENSITIVE_ORDER))
        } catch (e: SyncException) {
            Listing.Failed(e.error)
        }
    }

    val parts = path.split('/').filter { it.isNotEmpty() }
    FolderBrowser(
        title = stringResource(R.string.picker_remote_title),
        crumbs = listOf(Crumb(account.name) { path = "" }) + parts.mapIndexed { index, name -> Crumb(name) { path = parts.take(index + 1).joinToString("/") } },
        listing = seen[path] ?: Listing.Loading,
        onOpen = { path = RelPath.join(path, it) },
        onUp = if (path.isEmpty()) null else { { path = RelPath.parent(path) } },
        onClose = onClose,
        onRetry = { attempt++ },
        choose = if (path.isEmpty()) stringResource(R.string.picker_use_account) else stringResource(R.string.picker_use, parts.last()),
        onChoose = if (seen[path] is Listing.Folders) { { onChoose(path) } } else null,
        onCreate = { name ->
            messages?.launch {
                val made = RelPath.join(path, name)
                app.remote.makeDir(RemoteRoot(account, ""), made)
                (seen[path] as? Listing.Folders)?.let { seen[path] = Listing.Folders((it.names + name).distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)) }
                // It was just made, so it is known to be empty.
                seen[made] = Listing.Folders(emptyList())
                path = made
            }
        },
    )
}
