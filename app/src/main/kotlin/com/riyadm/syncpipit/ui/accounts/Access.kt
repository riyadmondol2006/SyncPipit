package com.riyadm.syncpipit.ui.accounts

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.riyadm.syncpipit.ui.settings.openOrElse

/** What Android currently allows the app to do. */
data class AccessState(
    val files: Boolean,
    /** Where a photo was taken. Null below Android 10, which hides nothing. */
    val photoLocation: Boolean?,
    val notifications: Boolean,
    val battery: Boolean,
    /** Null where Android does not guard the local network. */
    val localNetwork: Boolean?,
) {
    /** The ones the app asks everybody for; the local network only matters for a NAS or a home server. */
    val missingCount get() = listOf(files, photoLocation ?: true, notifications, battery).count { !it }
}

/** Permission to reach devices on the same Wi-Fi, new in Android 17. */
val localNetworkPermission: String? = if (Build.VERSION.SDK_INT >= 37) Manifest.permission.ACCESS_LOCAL_NETWORK else null

fun Context.isGranted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

fun readAccess(context: Context) = AccessState(
    files = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else context.isGranted(Manifest.permission.WRITE_EXTERNAL_STORAGE),
    photoLocation = if (Build.VERSION.SDK_INT >= 29) context.isGranted(Manifest.permission.ACCESS_MEDIA_LOCATION) else null,
    notifications = NotificationManagerCompat.from(context).areNotificationsEnabled(),
    battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
    localNetwork = localNetworkPermission?.let(context::isGranted),
)

/** Read again whenever the user comes back, usually from a system settings page. */
@Composable
fun rememberAccessState(): AccessState {
    val context = LocalContext.current
    var state by remember { mutableStateOf(readAccess(context)) }
    LifecycleResumeEffect(Unit) {
        state = readAccess(context)
        onPauseOrDispose {}
    }
    return state
}

/** Asks for one permission; opens the matching settings page when Android no longer shows its question. */
class AccessRequests(val files: () -> Unit, val photoLocation: () -> Unit, val notifications: () -> Unit, val battery: () -> Unit, val localNetwork: () -> Unit)

@SuppressLint("BatteryLife")
@Composable
fun rememberAccessRequests(): AccessRequests {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var fallback by remember { mutableStateOf<(() -> Unit)?>(null) }
    var askedAt by remember { mutableLongStateOf(0L) }
    val permissions = rememberLauncherForActivityResult(RequestMultiplePermissions()) { results ->
        // Refused without a question: Android stopped asking, only the settings page is left.
        val silent = System.currentTimeMillis() - askedAt < 400
        if (results.values.any { !it } && silent) fallback?.invoke()
        fallback = null
    }
    fun ask(vararg names: String, otherwise: () -> Unit) {
        fallback = otherwise
        askedAt = System.currentTimeMillis()
        permissions.launch(arrayOf(*names))
    }
    val start = activity ?: context
    val packageUri = "package:${context.packageName}".toUri()
    val appDetails = { start.openOrElse(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)) {} }
    return remember(start) {
        AccessRequests(
            files = {
                if (Build.VERSION.SDK_INT >= 30) {
                    start.openOrElse(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)) {
                        start.openOrElse(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), appDetails)
                    }
                } else {
                    ask(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE, otherwise = appDetails)
                }
            },
            photoLocation = { if (Build.VERSION.SDK_INT >= 29) ask(Manifest.permission.ACCESS_MEDIA_LOCATION, otherwise = appDetails) },
            notifications = {
                val page = {
                    start.openOrElse(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName), appDetails)
                }
                if (Build.VERSION.SDK_INT >= 33 && !context.isGranted(Manifest.permission.POST_NOTIFICATIONS)) {
                    ask(Manifest.permission.POST_NOTIFICATIONS, otherwise = page)
                } else {
                    page()
                }
            },
            battery = {
                start.openOrElse(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)) {
                    start.openOrElse(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails)
                }
            },
            localNetwork = { localNetworkPermission?.let { ask(it, otherwise = appDetails) } },
        )
    }
}
