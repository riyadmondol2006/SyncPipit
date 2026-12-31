package com.riyadm.syncpipit.ui.lock

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.core.model.LockSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Whether the app is locked. A new process starts locked; leaving the app for longer than the timeout locks it again. */
object AppLock {
    private val _settings = MutableStateFlow<LockSettings?>(null)

    /** Null until read. Show nothing private before that. */
    val settings: StateFlow<LockSettings?> = _settings.asStateFlow()

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    private val _attempts = MutableStateFlow(PinAttempts())
    val attempts: StateFlow<PinAttempts> = _attempts.asStateFlow()

    private var leftAt: Long? = null
    private var source: AppContainer? = null
    private var reading: Job? = null

    /** Safe to call again. Another [container], as in debug builds with sample data, replaces the first one. */
    fun start(context: Context, container: AppContainer) {
        if (source === container) return
        if (source == null) prepare(context.applicationContext)
        source = container
        reading?.cancel()
        reading = appScope.launch {
            container.settings.settings.map { it.lock }.distinctUntilChanged().collect { lock ->
                // Without a stored PIN nobody could ever get in again.
                _settings.value = if (lock.enabled && !container.secrets.hasPin()) lock.copy(enabled = false) else lock
            }
        }
    }

    private fun prepare(context: Context) {
        val store = context.getSharedPreferences("lock", Context.MODE_PRIVATE)
        _attempts.value = PinAttempts(store.getInt("failures", 0), store.getLong("last", 0)).afterRestart(SystemClock.elapsedRealtime())
        appScope.launch {
            _attempts.collect { store.edit { putInt("failures", it.failures).putLong("last", it.lastFailure) } }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                leftAt = SystemClock.elapsedRealtime()
            }

            override fun onStart(owner: LifecycleOwner) {
                val timeout = (_settings.value?.timeoutSeconds ?: 0) * 1000L
                if (leftAt?.let { SystemClock.elapsedRealtime() - it >= timeout } == true) _unlocked.value = false
            }
        })
    }

    /** Also used right after the lock is set up, by the person who just chose the PIN. */
    fun unlock() {
        _attempts.value = PinAttempts()
        _unlocked.value = true
    }

    /** Checks [pin] unless a wait is running. */
    suspend fun tryPin(container: AppContainer, pin: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (_attempts.value.waitMillis(now) > 0) return false
        // Counted before the check, so that ending the process during it does not give a free try.
        _attempts.value = _attempts.value.failed(now)
        if (!container.secrets.checkPin(pin)) return false
        unlock()
        return true
    }
}
