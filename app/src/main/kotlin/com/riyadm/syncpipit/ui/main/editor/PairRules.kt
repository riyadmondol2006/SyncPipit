package com.riyadm.syncpipit.ui.main.editor

import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.SyncMethod
import com.riyadm.syncpipit.core.plan.SyncPlanner
import com.riyadm.syncpipit.core.util.DateFolders
import com.riyadm.syncpipit.ui.main.common.deletesRemote
import com.riyadm.syncpipit.ui.main.common.displayName
import java.net.URLDecoder

const val MIN_PASSWORD = 8

/** Something wrong with a pair as it is being edited. [blocking] ones must be solved, the others confirmed. */
data class Finding(val kind: Kind, val other: FolderPair? = null) {
    enum class Kind(val blocking: Boolean) {
        NO_DEVICE_FOLDER(true),
        NO_ACCOUNT(true),
        NO_REMOTE_FOLDER(true),
        SAME_PAIR(true),
        DEVICE_READ_ONLY(true),

        /** One pair copies files into a folder that the other keeps an exact copy, so it would delete them again. */
        MIRROR_DELETES_DEVICE(true),
        MIRROR_DELETES_REMOTE(true),
        PASSWORD_SHORT(true),
        PASSWORD_DIFFERENT(true),
        BAD_DATE_FOLDER(true),

        /** Two pairs look after the same files. That works, but a delete in one travels through the other. */
        SHARED_DEVICE(false),
        SHARED_REMOTE(false),
    }
}

/** What the form holds besides the pair itself. */
data class PairInput(
    val pair: FolderPair,
    /** An empty remote folder means the whole account, so "not chosen yet" has to be told apart. */
    val remoteChosen: Boolean,
    /** Null while it is not known. */
    val deviceWritable: Boolean?,
    /** Only when a password has to be entered. */
    val password: String? = null,
    val passwordAgain: String? = null,
)

fun findings(input: PairInput, others: List<FolderPair>): List<Finding> = buildList {
    val pair = input.pair
    if (pair.localRoot.isEmpty()) add(Finding(Finding.Kind.NO_DEVICE_FOLDER))
    if (pair.accountId.isEmpty()) add(Finding(Finding.Kind.NO_ACCOUNT)) else if (!input.remoteChosen) add(Finding(Finding.Kind.NO_REMOTE_FOLDER))
    if (pair.localRoot.isNotEmpty() && input.deviceWritable == false && pair.method.writesLocal) add(Finding(Finding.Kind.DEVICE_READ_ONLY))
    val template = pair.dateFolderTemplate
    if (template != null && SyncPlanner.supportsDateFolders(pair.method) && !DateFolders.isValid(template)) add(Finding(Finding.Kind.BAD_DATE_FOLDER))
    if (pair.encryption != null && input.password != null) {
        if (input.password.length < MIN_PASSWORD) add(Finding(Finding.Kind.PASSWORD_SHORT))
        else if (input.password != input.passwordAgain) add(Finding(Finding.Kind.PASSWORD_DIFFERENT))
    }
    others.filter { it.id != pair.id }.forEach { other -> clash(pair, input.remoteChosen, other)?.let { add(Finding(it, other)) } }
}

/** The most serious way in which two pairs get in each other's way, if any. */
private fun clash(pair: FolderPair, remoteChosen: Boolean, other: FolderPair): Finding.Kind? {
    val device = pair.localRoot.isNotEmpty() && overlap(deviceKey(pair.localRoot), pair.excludeSubfolders, deviceKey(other.localRoot), other.excludeSubfolders)
    val remote = remoteChosen && pair.accountId == other.accountId && overlap(pair.remoteRoot, pair.excludeSubfolders, other.remoteRoot, other.excludeSubfolders)
    val methods = setOf(pair.method, other.method)
    val follows = methods.any { it == SyncMethod.TWO_WAY || it.isMirror }
    return when {
        remote && deviceKey(pair.localRoot).equals(deviceKey(other.localRoot), ignoreCase = true) && pair.remoteRoot.equals(other.remoteRoot, ignoreCase = true) ->
            Finding.Kind.SAME_PAIR
        device && SyncMethod.DOWNLOAD_MIRROR in methods && pair.method.downloads && other.method.downloads -> Finding.Kind.MIRROR_DELETES_DEVICE
        remote && SyncMethod.UPLOAD_MIRROR in methods && pair.method.uploads && other.method.uploads -> Finding.Kind.MIRROR_DELETES_REMOTE
        device && follows -> Finding.Kind.SHARED_DEVICE
        remote && follows -> Finding.Kind.SHARED_REMOTE
        else -> null
    }
}

/** True when one folder is, or lies inside, the other. A pair without subfolders does not reach into nested ones. */
private fun overlap(a: String, aFlat: Boolean, b: String, bFlat: Boolean): Boolean =
    a.equals(b, ignoreCase = true) || (!aFlat && isInside(b, a)) || (!bFlat && isInside(a, b))

private fun isInside(child: String, parent: String) = parent.isEmpty() || child.startsWith("$parent/", ignoreCase = true)

private val volumeTree = Regex("^content://com\\.android\\.externalstorage\\.documents/tree/([^/]+).*$")

/** The same folder can be known by its path or by an address from the system picker; both give the same key. */
internal fun deviceKey(root: String): String {
    val id = volumeTree.matchEntire(root)?.groupValues?.get(1)?.let { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
    val path = when {
        id == null -> root
        id.startsWith("primary:") -> "/storage/emulated/0/${id.substringAfter(':')}"
        else -> "/storage/${id.substringBefore(':')}/${id.substringAfter(':')}"
    }
    return path.trimEnd('/')
}

/** Drops settings that the chosen method or service does not use, so they cannot come back unnoticed later. */
fun FolderPair.tidy(provider: ProviderSpec?): FolderPair = copy(
    name = name.trim().ifEmpty { displayName() },
    deleteDelayDays = if (method.movesSource) deleteDelayDays else 0,
    instantUpload = instantUpload && method.uploads,
    dateFolderTemplate = dateFolderTemplate?.trim()?.trim('/')?.takeIf { SyncPlanner.supportsDateFolders(method) },
    permanentRemoteDelete = permanentRemoteDelete && method.deletesRemote && provider?.supportsPermanentDelete == true,
    includePatterns = includePatterns.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
    excludePatterns = excludePatterns.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
)
