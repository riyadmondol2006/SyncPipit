package com.riyadm.syncpipit.ui.main.editor

import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.core.contract.AccountRepository
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.model.SyncMethod
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PairDraft(val pair: FolderPair, val remoteChosen: Boolean, /** The user pressed Save; from then on missing fields are marked. */ val attempted: Boolean = false)

data class EditorState(
    val draft: PairDraft,
    /** The pair as stored, or null for a new one. */
    val original: FolderPair?,
    val accounts: List<Account>,
    val settings: AppSettings,
    val deviceWritable: Boolean?,
    val findings: List<Finding>,
    val changed: Boolean,
    /** An encrypted pair keeps the password it was created with; after restoring a backup it may have to be typed again. */
    val hasPassword: Boolean,
) {
    val pair get() = draft.pair
    val account get() = accounts.find { it.id == pair.accountId }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PairEditorModel(
    private val app: AppContainer,
    context: Context,
    private val saved: SavedStateHandle,
    pairId: String?,
    accountId: String?,
) : ViewModel() {
    val folders = DeviceFolders(context)
    private val draft = MutableStateFlow<PairDraft?>(null)
    private val start = MutableStateFlow<Start?>(null)

    /** Kept in memory only: the saved state of an activity ends up on disk, and a password must not. */
    val password = TextFieldState()
    val passwordAgain = TextFieldState()

    /** What the form looked like when it was opened. */
    private class Start(val draft: PairDraft, val original: FolderPair?, val hasPassword: Boolean)

    init {
        viewModelScope.launch {
            val original = pairId?.let { app.pairs.get(it) }
            val opened = if (original != null) PairDraft(original, remoteChosen = true) else PairDraft(blank(accountId), remoteChosen = false)
            val hasPassword = original?.encryption != null && app.secrets.get(SecretStore.pairPassword(original.id)) != null
            start.value = Start(opened, original, hasPassword)
            draft.value = saved.get<String>(DRAFT)?.let { Json.decodeFromString(PairDraft.serializer(), it) } ?: opened
        }
    }

    private suspend fun blank(accountId: String?): FolderPair {
        val pairs = app.pairs.all()
        // With a single account there is nothing to choose.
        val account = accountId ?: app.accounts.accountsNow().singleOrNull()?.id.orEmpty()
        return FolderPair(
            id = UUID.randomUUID().toString(),
            name = "",
            position = (pairs.maxOfOrNull { it.position } ?: -1) + 1,
            localRoot = "",
            accountId = account,
            remoteRoot = "",
            createdAt = System.currentTimeMillis(),
        )
    }

    private val writable = draft.filterNotNull().map { it.pair.localRoot }.distinctUntilChanged()
        .mapLatest { if (it.isEmpty()) null else folders.isWritable(it) }
    private val typed = snapshotFlow { password.text.toString() to passwordAgain.text.toString() }
    private val stored = combine(app.pairs.pairs, app.accounts.accounts, app.settings.settings, ::Triple)

    val state: StateFlow<EditorState?> = combine(draft.filterNotNull(), start.filterNotNull(), stored, writable, typed) { draft, start, (pairs, accounts, settings), writable, (first, second) ->
        val newPassword = draft.pair.encryption != null && !start.hasPassword
        // An account can be removed while the form is open, or before an old pair is edited.
        val pair = if (accounts.any { it.id == draft.pair.accountId }) draft.pair else draft.pair.copy(accountId = "")
        val input = PairInput(pair, draft.remoteChosen, writable, first.takeIf { newPassword }, second.takeIf { newPassword })
        EditorState(
            draft = draft,
            original = start.original,
            accounts = accounts,
            settings = settings,
            deviceWritable = writable,
            findings = findings(input, pairs),
            changed = draft.copy(attempted = false) != start.draft || newPassword && first.isNotEmpty(),
            hasPassword = start.hasPassword,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun edit(change: (FolderPair) -> FolderPair) = put { it.copy(pair = change(it.pair)) }

    /** The remote folder belongs to the account it was picked from. */
    fun setAccount(id: String) = put { if (it.pair.accountId == id) it else it.copy(pair = it.pair.copy(accountId = id, remoteRoot = ""), remoteChosen = false) }
    fun setRemote(path: String) = put { it.copy(pair = it.pair.copy(remoteRoot = path), remoteChosen = true) }
    fun setMethod(method: SyncMethod) = edit { it.copy(method = method) }
    fun markAttempted() = put { it.copy(attempted = true) }

    private fun put(change: (PairDraft) -> PairDraft) {
        val next = change(draft.value ?: return)
        draft.value = next
        saved[DRAFT] = Json.encodeToString(PairDraft.serializer(), next)
    }

    /** Stores the pair and returns it as stored. */
    suspend fun save(): FolderPair {
        val state = checkNotNull(state.value)
        val account = state.account ?: throw SyncException(ErrorKind.REMOTE_FOLDER_MISSING)
        val original = state.original
        val tidy = state.pair.tidy(app.connector.provider(account.providerId))
        val sameWork = original != null && original.method == tidy.method && original.localRoot == tidy.localRoot &&
            original.accountId == tidy.accountId && original.remoteRoot == tidy.remoteRoot
        // An accepted preview, or a question about deletes, is only about the folders and method it was made for.
        val pair = if (sameWork) tidy else tidy.copy(reviewed = false, hold = null)

        val encryption = pair.encryption
        if (encryption != null) {
            val key = SecretStore.pairPassword(pair.id)
            val secret = if (state.hasPassword) app.secrets.get(key) else password.text.toString()
            // Before the pair itself: a sync that starts right after saving must never find it without its password.
            app.connector.setPairPassword(pair.id, account, pair.remoteRoot, secret, encryption.encryptNames)
            app.secrets.put(key, secret)
        }
        app.pairs.save(pair)
        if (encryption == null && original?.encryption != null) {
            app.connector.setPairPassword(pair.id, account, pair.remoteRoot, null, original.encryption!!.encryptNames)
            app.secrets.put(SecretStore.pairPassword(pair.id), null)
        }
        app.sync.reschedule()
        return app.pairs.get(pair.id) ?: pair
    }

    /** The password this pair uses or will use. */
    suspend fun currentPassword(): String? =
        if (state.value?.hasPassword == true) app.secrets.get(SecretStore.pairPassword(state.value!!.pair.id)) else password.text.toString().ifEmpty { null }

    private companion object {
        const val DRAFT = "draft"
    }
}

private suspend fun AccountRepository.accountsNow(): List<Account> = accounts.first()
