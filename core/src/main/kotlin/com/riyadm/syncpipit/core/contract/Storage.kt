package com.riyadm.syncpipit.core.contract

import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.Quota
import com.riyadm.syncpipit.core.plan.Entry
import kotlinx.coroutines.flow.Flow
import java.io.File

/** What a remote can do; drives comparison and verification. */
data class RemoteTraits(
    /** Milliseconds; null when the service cannot store modification times. */
    val timePrecisionMs: Long?,
    val hashes: Set<String>,
    val canServerSideMove: Boolean,
    val caseInsensitive: Boolean,
    val storesEmptyDirs: Boolean,
)

/** A folder on a connected account. Encrypted pairs resolve to their decrypted view. */
data class RemoteRoot(val account: Account, val path: String, val encryptedPairId: String? = null, val permanentDelete: Boolean = false)

fun FolderPair.remote(account: Account) =
    RemoteRoot(account, remoteRoot, if (encryption != null) id else null, permanentRemoteDelete)

data class TransferProgress(val bytes: Long, val total: Long, val bytesPerSecond: Long)

/**
 * Everything the app does on a remote. All calls suspend, are cancellable (cancelling stops the transfer),
 * and throw [com.riyadm.syncpipit.core.model.SyncException].
 */
interface RemoteStorage {
    suspend fun traits(root: RemoteRoot): RemoteTraits

    /** Complete listing. Throws if any folder could not be read; never returns a partial result. Same path twice = duplicate on the service. */
    suspend fun list(root: RemoteRoot, recursive: Boolean, withHashes: Boolean = false): List<Entry>

    /** Direct child folders of [path] below the account root, for the folder picker. */
    suspend fun folders(account: Account, path: String): List<String>
    suspend fun stat(root: RemoteRoot, path: String): Entry?

    /** Content comparison through a common hash, or null when none exists. */
    suspend fun sameContent(root: RemoteRoot, path: String, local: File): Boolean?

    /** With [isNew], fails with FILE_CHANGED instead of replacing a file that is there after all. */
    suspend fun upload(root: RemoteRoot, local: File, path: String, isNew: Boolean = false, onProgress: (TransferProgress) -> Unit = {}): Entry

    /** Downloads to a temporary name beside [target], verifies, sets the time, then renames over [target]. */
    suspend fun download(root: RemoteRoot, path: String, target: File, onProgress: (TransferProgress) -> Unit = {}): Entry
    suspend fun move(root: RemoteRoot, from: String, to: String)
    suspend fun delete(root: RemoteRoot, path: String)
    suspend fun makeDir(root: RemoteRoot, path: String)

    /** Removes the folder only if it is empty. */
    suspend fun removeDir(root: RemoteRoot, path: String)
    suspend fun quota(account: Account): Quota?
    suspend fun publicLink(root: RemoteRoot, path: String): String?

    /** Opaque cursor for "has anything below root changed since", or null when unsupported. */
    suspend fun changeCursor(root: RemoteRoot): String?
    suspend fun changedSince(root: RemoteRoot, cursor: String): Boolean
    suspend fun setBandwidthLimit(kibPerSecond: Int)

    /** Recent engine log lines, cleared by reading. */
    suspend fun drainLog(): List<String>
}

sealed interface ConnectStep {
    data object Working : ConnectStep

    /** Open this address in a browser tab; the flow continues by itself. */
    data class OpenBrowser(val url: String) : ConnectStep

    /** Unknown or changed certificate / SSH host key. Answer through [AccountConnector.answer] with "yes" or "no". */
    data class ConfirmIdentity(val server: String, val fingerprint: String, val changed: Boolean, val isSsh: Boolean) : ConnectStep

    /** One-time code; answer with the code. */
    data class NeedsCode(val message: String) : ConnectStep

    /** e.g. which OneDrive / SharePoint library; answer with the value of a choice. */
    data class Choose(val title: String, val choices: List<Pair<String, String>>) : ConnectStep
    data class Done(val account: Account) : ConnectStep
    data class Failed(val error: com.riyadm.syncpipit.core.model.SyncError) : ConnectStep
}

interface AccountConnector {
    val providers: List<ProviderSpec>
    fun provider(id: String): ProviderSpec

    /** Starts connecting (or reconnecting [existing]). Cancelling collection aborts and cleans up. */
    fun connect(spec: ProviderSpec, values: Map<String, String>, existing: Account? = null): Flow<ConnectStep>
    suspend fun answer(value: String)

    /**
     * What the form was filled in with when [account] was connected, by [com.riyadm.syncpipit.core.model.ProviderField.key] and
     * without secrets, so that reconnecting does not silently change the server or start folder. Empty when unknown.
     */
    suspend fun formValues(account: Account): Map<String, String> = emptyMap()
    suspend fun disconnect(account: Account)
    suspend fun setPairPassword(pairId: String, account: Account, remoteRoot: String, password: String?, encryptNames: Boolean)

    /** Encrypted dump of all remotes for a backup, and its counterpart. */
    suspend fun exportConfig(): String
    suspend fun importConfig(json: String)
}
