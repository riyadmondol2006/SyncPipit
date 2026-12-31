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
import kotlinx.coroutines.launch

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

    private var job: Job? = null

    init {
        viewModelScope.launch {
            existing = accountId?.let { app.accounts.get(it) }?.also { values.putAll(ProviderForm.prefill(spec, it)) }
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
        job = viewModelScope.launch {
            try {
                saveOwnClient()
                app.connector.connect(spec, ProviderForm.result(spec, values), existing).collect(::show)
            } catch (e: SyncException) {
                show(ConnectStep.Failed(e.error))
            } finally {
                ConnectService.stop()
            }
            if (step !is ConnectStep.Done && step !is ConnectStep.Failed) show(ConnectStep.Failed(SyncError(ErrorKind.UNKNOWN)))
        }
    }

    private fun show(next: ConnectStep) {
        if (next is ConnectStep.OpenBrowser) ConnectService.start(context, spec.displayName)
        val wasInBrowser = step is ConnectStep.OpenBrowser
        step = next
        if (wasInBrowser && next !is ConnectStep.Working && next !is ConnectStep.OpenBrowser) returnToApp()
    }

    /** The sign-in is finished but the browser is still in front. Allowed because our task lies right below it. */
    private fun returnToApp() {
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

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
