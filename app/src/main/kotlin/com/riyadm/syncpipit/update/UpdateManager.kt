package com.riyadm.syncpipit.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.riyadm.syncpipit.AppContainer
import com.riyadm.syncpipit.BuildConfig
import com.riyadm.syncpipit.appContainer
import com.riyadm.syncpipit.appScope
import com.riyadm.syncpipit.core.model.UpdateSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Checked(val result: CheckResult) : UpdateState
    data class Downloading(val version: AppVersion, val done: Long, val total: Long) : UpdateState
    data class Verifying(val version: AppVersion) : UpdateState

    /** Android does not let this app install apps yet. */
    data class NeedsPermission(val version: AppVersion) : UpdateState
    data class Installing(val version: AppVersion) : UpdateState
    data class Failed(val failure: UpdateFailure, val detail: String = "") : UpdateState
}

enum class UpdateFailure { DOWNLOAD, STORAGE_FULL, NO_DIGEST, DIGEST, NOT_GENUINE, NOT_NEWER, INSTALL_CANCELLED, INSTALL_BLOCKED, INSTALL_CONFLICT, INSTALL }

/** One update at a time for the whole process; screens and the notification only watch [state]. */
class UpdateManager private constructor(private val context: Context) {
    /** Encrypted connections only. The app as a whole allows plain http, for home servers that the user chose. */
    private val client by lazy {
        OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
    private val checker by lazy {
        UpdateChecker(client, BuildConfig.UPDATE_REPO, BuildConfig.VERSION_NAME, Build.SUPPORTED_ABIS.toList(), File(context.noBackupFilesDir, "update-check.json"))
    }
    private val downloader by lazy { UpdateDownloader(client, File(context.cacheDir, "update")) }
    private val notifier = UpdateNotifier(context)

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** The newer version found last, kept while it downloads or after a failure. */
    private val _available = MutableStateFlow<CheckResult.Available?>(null)
    val available: StateFlow<CheckResult.Available?> = _available.asStateFlow()

    private var job: Job? = null
    private var pendingConfirmation: Intent? = null

    fun start(container: AppContainer) {
        appScope.launch {
            container.settings.settings.map { it.updates.autoCheck }.distinctUntilChanged().collect { UpdateWorker.schedule(context, it) }
        }
        appScope.launch {
            ProcessLifecycleOwner.get().lifecycle.currentStateFlow.collect {
                if (it == Lifecycle.State.RESUMED) openPendingConfirmation()
            }
        }
    }

    fun check() {
        if (job?.isActive == true) return
        job = appScope.launch { runCheck() }
    }

    /** From the daily job: tells the user about a version once, unless they skipped it. */
    suspend fun checkInBackground(): CheckResult {
        if (job?.isActive == true) return CheckResult.Offline
        val result = runCheck()
        val settings = context.appContainer?.settings?.current()?.updates
        if (result is CheckResult.Available && settings != null && result.release.version.toString() != settings.skippedVersion) {
            notifier.showAvailable(result.release.version)
        }
        return result
    }

    private suspend fun runCheck(): CheckResult {
        _state.value = UpdateState.Checking
        val result = checker.check()
        _available.value = result as? CheckResult.Available
        _state.value = UpdateState.Checked(result)
        if (result !is CheckResult.Offline && result !is CheckResult.RateLimited) {
            updateSettings { it.copy(lastCheck = System.currentTimeMillis()) }
        }
        return result
    }

    fun skip(version: AppVersion) {
        notifier.cancel()
        appScope.launch { updateSettings { it.copy(skippedVersion = version.toString()) } }
    }

    /** Mobile data and paid Wi-Fi; the caller asks before downloading. */
    fun onMeteredNetwork(): Boolean = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    fun downloadAndInstall() {
        val update = _available.value ?: return
        if (job?.isActive == true) return
        notifier.cancel()
        job = appScope.launch {
            val version = update.release.version
            try {
                _state.value = UpdateState.Downloading(version, 0, update.apk.size)
                val digest = downloader.expectedDigest(update.release, update.apk)
                val apk = downloader.download(update.apk, digest) { done, total -> _state.value = UpdateState.Downloading(version, done, total) }
                _state.value = UpdateState.Verifying(version)
                val problem = withContext(Dispatchers.IO) { ApkVerifier(context).check(apk) }
                if (problem != null) {
                    downloader.clear()
                    _state.value = UpdateState.Failed(if (problem == ApkProblem.NOT_NEWER) UpdateFailure.NOT_NEWER else UpdateFailure.NOT_GENUINE, problem.name)
                    return@launch
                }
                if (!context.packageManager.canRequestPackageInstalls()) {
                    _state.value = UpdateState.NeedsPermission(version)
                    return@launch
                }
                _state.value = UpdateState.Installing(version)
                UpdateInstaller(context).install(apk)
            } catch (e: CancellationException) {
                _state.value = UpdateState.Checked(update)
                throw e
            } catch (e: NoDigestException) {
                _state.value = UpdateState.Failed(UpdateFailure.NO_DIGEST, e.message.orEmpty())
            } catch (e: DigestMismatchException) {
                _state.value = UpdateState.Failed(UpdateFailure.DIGEST, e.message.orEmpty())
            } catch (e: IOException) {
                val full = context.cacheDir.usableSpace < update.apk.size
                _state.value = UpdateState.Failed(if (full) UpdateFailure.STORAGE_FULL else UpdateFailure.DOWNLOAD, e.message.orEmpty())
            }
        }
    }

    /** Keeps what is already downloaded, so that starting again continues. */
    fun cancel() {
        job?.cancel()
    }

    internal fun confirmInstall(prompt: Intent) {
        pendingConfirmation = prompt
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            openPendingConfirmation()
        } else {
            notifier.showReady(PendingIntent.getActivity(context, 0, prompt, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
    }

    private fun openPendingConfirmation() {
        val prompt = pendingConfirmation ?: return
        pendingConfirmation = null
        notifier.cancel()
        context.startActivity(prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    internal fun installed() {
        notifier.cancel()
        downloader.clear()
        _available.value = null
        _state.value = UpdateState.Idle
    }

    internal fun installFailed(status: Int, message: String) {
        val failure = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateFailure.INSTALL_CANCELLED
            PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateFailure.INSTALL_BLOCKED
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> UpdateFailure.INSTALL_CONFLICT
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateFailure.STORAGE_FULL
            else -> UpdateFailure.INSTALL
        }
        _state.value = UpdateState.Failed(failure, message)
    }

    private suspend fun updateSettings(change: (UpdateSettings) -> UpdateSettings) {
        context.appContainer?.settings?.update { it.copy(updates = change(it.updates)) }
    }

    companion object {
        /** Holds the application context only. */
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: UpdateManager? = null

        fun get(context: Context): UpdateManager =
            instance ?: synchronized(this) { instance ?: UpdateManager(context.applicationContext).also { instance = it } }
    }
}
