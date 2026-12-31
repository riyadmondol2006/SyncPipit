package com.riyadm.syncpipit.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One-line messages at the bottom of whatever screen is visible, and the place to start work that must finish even if the
 * user leaves the screen that asked for it. One per activity; reach it through [LocalMessages].
 */
class Messages : ViewModel() {
    internal val host = SnackbarHostState()
    private var showing: Job? = null

    fun show(text: String, action: String? = null, onAction: () -> Unit = {}) = show(Line(text, action), onAction)

    fun show(error: SyncError) = show(Line("", null, error.kind)) {}

    /** Runs [block]; a failure is reported here, success only when [done] is given. */
    fun launch(done: String? = null, block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            // Closing the app in the middle must not leave a pair half saved or half deleted.
            withContext(NonCancellable) { block() }
            if (done != null) show(done)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SyncException) {
            show(e.error)
        } catch (e: Exception) {
            show(SyncError(ErrorKind.UNKNOWN, e.toString()))
        }
    }

    private fun show(line: Line, onAction: () -> Unit) {
        // The newest message is the one the user is waiting for.
        showing?.cancel()
        showing = viewModelScope.launch {
            if (host.showSnackbar(line) == SnackbarResult.ActionPerformed) onAction()
        }
    }

    internal data class Line(override val message: String, override val actionLabel: String?, val error: ErrorKind? = null) : SnackbarVisuals {
        override val withDismissAction = false
        override val duration = if (actionLabel == null) SnackbarDuration.Short else SnackbarDuration.Long
    }
}

/** Null outside the app shell (previews, tests of single composables). */
val LocalMessages = staticCompositionLocalOf<Messages?> { null }

/** Two panes on screen, one snackbar: the pane that must stay quiet sets this to false. */
val LocalShowsMessages = staticCompositionLocalOf { true }

@Composable
fun MessageHost() {
    val messages = LocalMessages.current ?: return
    if (!LocalShowsMessages.current) return
    SnackbarHost(messages.host) { data ->
        val line = data.visuals as? Messages.Line
        Snackbar(
            Modifier.padding(12.dp),
            shape = MaterialTheme.shapes.small,
            action = line?.actionLabel?.let { label ->
                { TextButton(data::performAction) { Text(label, color = MaterialTheme.colorScheme.inversePrimary) } }
            },
        ) {
            Text(line?.error?.let { stringResource(it.sentence) } ?: data.visuals.message, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
