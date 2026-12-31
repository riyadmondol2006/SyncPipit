package com.riyadm.syncpipit.sync.run

import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.contract.RemoteStorage
import com.riyadm.syncpipit.core.contract.TrashRepository
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.SafetySettings
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.plan.Entry
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.core.util.ReservedNames
import com.riyadm.syncpipit.sync.fs.LocalFs
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps what sync is about to delete or overwrite, in `.syncpipit-trash/<date>/<time>/<path>` on the same side.
 * Services with a recycle bin or version history of their own do this better, so they are left to it.
 */
internal class Trash(
    private val pair: FolderPair,
    private val fs: LocalFs,
    private val remote: RemoteStorage,
    private val root: RemoteRoot,
    private val index: TrashRepository,
    private val safety: SafetySettings,
    private val provider: ProviderSpec?,
    private val now: () -> Long,
    zone: ZoneId,
) {
    /** One folder per run, so the same file can be replaced many times a day without any name clash. */
    private val folder = "${ReservedNames.TRASH_DIR}/" + STAMP.format(Instant.ofEpochMilli(now()).atZone(zone))

    /** Restoring several versions of one file replaces it several times in the same run. */
    private val used = ConcurrentHashMap.newKeySet<String>()

    /** Moves the file away, or returns null when it is not kept and the caller deletes or overwrites it. */
    suspend fun keepLocal(path: String, entry: Entry, replaced: Boolean): TrashItem? {
        if (!safety.localTrash) return null
        return keep(path, entry, onDevice = true, replaced) { fs.move(path, it) }
    }

    suspend fun keepRemote(path: String, entry: Entry, replaced: Boolean): TrashItem? {
        val service = if (replaced) provider?.hasNativeVersions == true else provider?.hasNativeTrash == true || root.permanentDelete
        if (service || !safety.remoteTrash) return null
        return keep(path, entry, onDevice = false, replaced) { remote.move(root, path, it) }
    }

    private suspend fun keep(path: String, entry: Entry, onDevice: Boolean, replaced: Boolean, move: suspend (String) -> Unit): TrashItem {
        val place = generateSequence(1) { it + 1 }.map { if (it == 1) folder else "$folder-$it" }.first { used.add("$it/$path".lowercase(Locale.ROOT)) }
        val item = TrashItem(
            pairId = pair.id, onDevice = onDevice, originalPath = path, trashPath = "$place/$path",
            size = entry.size.coerceAtLeast(0), removedAt = now(), replaced = replaced,
            localRoot = pair.localRoot, accountId = pair.accountId, remoteRoot = pair.remoteRoot,
        )
        // Listed first. Should the process end in between, a file missing from the list could never be found again.
        withContext(NonCancellable) { index.add(item) }
        try {
            move(item.trashPath)
        } catch (e: Exception) {
            withContext(NonCancellable) { unlist(item) }
            throw e
        }
        return item
    }

    /** Undoes [keepLocal] or [keepRemote] after the replacement failed. If that fails too, the file stays in the trash list. */
    suspend fun putBack(item: TrashItem) = withContext(NonCancellable) {
        try {
            if (item.onDevice) fs.move(item.trashPath, item.originalPath) else remote.move(root, item.trashPath, item.originalPath)
        } catch (_: SyncException) {
            return@withContext
        }
        unlist(item)
        tidy(listOf(item))
    }

    private suspend fun unlist(item: TrashItem) =
        index.remove(index.items.first().filter { it.pairId == pair.id && it.onDevice == item.onDevice && it.trashPath == item.trashPath }.map { it.id })

    /** Brings [item] back; call [tidy] after the last one. A file that has taken its place meanwhile goes to the trash instead. */
    suspend fun restore(item: TrashItem) {
        if (item.onDevice) {
            if (fs.stat(item.trashPath) == null) throw gone(item)
            val current = fs.stat(item.originalPath)
            val kept = current?.let { keepLocal(item.originalPath, it, replaced = true) }
            if (current != null && kept == null) fs.delete(item.originalPath)
            try {
                fs.move(item.trashPath, item.originalPath)
            } catch (e: SyncException) {
                kept?.let { putBack(it) }
                throw e
            }
        } else {
            if (remote.stat(root, item.trashPath) == null) throw gone(item)
            val current = remote.stat(root, item.originalPath)
            val kept = current?.let { keepRemote(item.originalPath, it, replaced = true) }
            if (current != null && kept == null) remote.delete(root, item.originalPath)
            try {
                remote.move(root, item.trashPath, item.originalPath)
            } catch (e: SyncException) {
                kept?.let { putBack(it) }
                throw e
            }
        }
        withContext(NonCancellable) { index.remove(listOf(item.id)) }
    }

    /** Deletes [item] for good; call [tidy] after the last one. One that is already gone only leaves the list. */
    suspend fun purge(item: TrashItem) {
        if (!item.trashPath.startsWith("${ReservedNames.TRASH_DIR}/")) throw SyncException(ErrorKind.UNKNOWN, "Not a trash path: ${item.trashPath}")
        if (item.onDevice) {
            if (fs.stat(item.trashPath) != null) fs.delete(item.trashPath)
        } else if (remote.stat(root, item.trashPath) != null) {
            remote.delete(root, item.trashPath)
        }
        withContext(NonCancellable) { index.remove(listOf(item.id)) }
    }

    /** Removes the folders that held [items], as far as they are empty now. */
    suspend fun tidy(items: List<TrashItem>) {
        for ((onDevice, group) in items.groupBy { it.onDevice }) {
            val folders = group.flatMapTo(HashSet()) { RelPath.ancestors(it.trashPath) }.sortedByDescending { path -> path.count { it == '/' } }
            for (folder in folders) {
                try {
                    if (onDevice) fs.removeEmptyDir(folder) else remote.removeDir(root, folder)
                } catch (_: SyncException) {
                    return // tidied up another time
                }
            }
        }
    }

    private suspend fun gone(item: TrashItem): SyncException {
        index.remove(listOf(item.id))
        return SyncException(ErrorKind.FILE_CHANGED, "${item.originalPath} is no longer in the trash")
    }

    private companion object {
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd/HHmmssSSS", Locale.ROOT)
    }
}
