package com.riyadm.syncpipit.ui.accounts

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.MainActivity
import com.riyadm.syncpipit.core.contract.ConnectStep
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One attempt to connect an account. Lives as long as its screen is on the back stack, so rotation does not end a sign-in. */
class ConnectModel(private val context: Context, private val app: AppContainer, val spec: ProviderSpec, private val accountId: String?) : ViewModel() {
    /** In memory only: it holds passwords. */
    val values = mutableStateMapOf<String, String>().apply { putAll(ProviderForm.defaults(spec)) }

    /** The user's own OAuth client, if they made one. */
    var clientId by mutableStateOf("")
    var clientSecret by mutableStateOf("")

    /** Null while the form is shown. */
    var step by mutableStateOf<ConnectStep?>(null)
        private set
    var showProblems by mutableStateOf(false)
        private set

    /** Null for a new account. */
    var existing by mutableStateOf<Account?>(null)
        private set

    /** The account led to another server, user or start folder before. */
    var moved by mutableStateOf(false)
        private set

    private var stored = emptyMap<String, String>()
    private var inBrowser = false
    private var job: Job? = null

    init {
        viewModelScope.launch {
            existing = accountId?.let { app.accounts.get(it) }?.also {
                stored = app.connector.formValues(it)
                values.putAll(ProviderForm.prefill(spec, it) + stored)
            }
            if (spec.supportsCustomClientId) {
                clientId = app.settings.current().oauthClientIds[spec.id].orEmpty()
                clientSecret = app.secrets.get(SecretStore.oauthSecret(spec.id)).orEmpty()
            }
        }
    }

    val problems get() = ProviderForm.problems(spec, values, reconnecting = accountId != null)

    /** False when the form has mistakes; they are shown then. */
    fun checkForm(): Boolean {
        showProblems = problems.isNotEmpty()
        return !showProblems
    }

    fun connect() {
        job?.cancel()
        step = ConnectStep.Working
        inBrowser = false
        job = viewModelScope.launch {
            try {
                saveOwnClient()
                app.connector.connect(spec, ProviderForm.result(spec, values), existing).collect { next -> show(if (next is ConnectStep.Done) ConnectStep.Done(save(next.account)) else next) }
            } catch (e: SyncException) {
                show(ConnectStep.Failed(e.error))
            } finally {
                ConnectService.stop()
            }
            if (step !is ConnectStep.Done && step !is ConnectStep.Failed) show(ConnectStep.Failed(SyncError(ErrorKind.UNKNOWN)))
        }
    }

    /** The connector only sets up the engine; keeping the account is up to us. Leaving the screen now must not lose it. */
    private suspend fun save(account: Account): Account = withContext(NonCancellable) {
        val before = existing
        val others = app.accounts.accounts.first().filter { it.id != account.id }
        val saved = if (before != null) account else account.copy(
            name = accountName(account, others.map { it.name }),
            position = (others.maxOfOrNull { it.position } ?: -1) + 1,
        )
        app.accounts.save(saved)
        if (before != null && ProviderForm.leadsElsewhere(spec, before, saved, stored, values)) {
            app.pairs.all().filter { it.accountId == saved.id }.forEach { pair ->
                moved = true
                app.pairs.startOver(pair.id)
            }
        }
        app.sync.reschedule()
        saved
    }

    private fun show(next: ConnectStep) {
        step = next
        if (next is ConnectStep.OpenBrowser) {
            inBrowser = true
            ConnectService.start(context, spec.displayName)
        } else if (inBrowser) {
            // The browser has answered; what follows happens here again.
            inBrowser = false
            returnToApp()
        }
    }

    /**
     * The sign-in is finished but the browser is still in front. Android allows this while the browser tab lies in our own
     * task; browsers that open a task of their own keep the front, and a notification leads back instead.
     */
    private fun returnToApp() {
        if (inFront()) return
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        viewModelScope.launch {
            delay(1_500)
            if (!inFront()) ConnectService.showFinished(context, spec.displayName)
        }
    }

    private fun inFront() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    /** The engine reads both from there. */
    private suspend fun saveOwnClient() {
        if (!spec.supportsCustomClientId) return
        val id = clientId.trim()
        val secret = clientSecret.trim()
        app.settings.update { it.copy(oauthClientIds = if (id.isEmpty()) it.oauthClientIds - spec.id else it.oauthClientIds + (spec.id to id)) }
        app.secrets.put(SecretStore.oauthSecret(spec.id), secret.takeIf { id.isNotEmpty() && it.isNotEmpty() })
    }

    fun answer(value: String) {
        step = ConnectStep.Working
        viewModelScope.launch { app.connector.answer(value) }
    }

    /** Back to the form, with everything still filled in. */
    fun cancel() {
        job?.cancel()
        step = null
    }

    override fun onCleared() = ConnectService.stop()
}
