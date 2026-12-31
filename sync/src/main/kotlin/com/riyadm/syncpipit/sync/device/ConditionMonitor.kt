package com.riyadm.syncpipit.sync.device

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.riyadm.syncpipit.core.contract.DeviceConditions
import com.riyadm.syncpipit.sync.fs.StorageAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps [conditions] current for as long as the process lives. Listening costs nothing while nothing changes. */
internal class ConditionMonitor(private val context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val _conditions = MutableStateFlow(DeviceConditions())
    val conditions: StateFlow<DeviceConditions> = _conditions.asStateFlow()

    /** Last capabilities of the Wi-Fi network itself. With a VPN on, the default network no longer tells the Wi-Fi name. */
    @Volatile
    private var wifiName: String? = null

    /** The device's default network as the system reported it, whether or not this app may use it right now. */
    @Volatile
    private var defaultNetwork: NetworkCapabilities? = null

    /**
     * True while the device is online but the system keeps this app off the network, as Android 15 does with a process that
     * was only just woken in the background. It ends as soon as the service is in the foreground.
     */
    private val blocked = MutableStateFlow(false)

    fun start() {
        val onDefault = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                defaultNetwork = capabilities
                readNetwork(capabilities)
            }
            override fun onBlockedStatusChanged(network: Network, isBlocked: Boolean) {
                blocked.value = isBlocked
            }
            override fun onLost(network: Network) {
                defaultNetwork = null
                blocked.value = false
                readNetwork(null)
            }
        }
        try {
            connectivity.registerDefaultNetworkCallback(onDefault)
            connectivity.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiCallback())
        } catch (e: RuntimeException) {
            // Some devices limit callbacks per app and crash the caller; the state is then read on refresh().
            Log.w(TAG, "Network changes are not reported", e)
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = readPower(intent.takeIf { it.action == Intent.ACTION_BATTERY_CHANGED })
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
    }

    /** Reads everything again. Permissions and battery optimisation change without any broadcast. */
    fun refresh() {
        // While the app is blocked the system claims that there is no active network. That is not the same as being offline.
        readNetwork(connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities) ?: defaultNetwork)
        readPower(null)
        _conditions.update { it.copy(storageAccess = StorageAccess.granted(context), batteryOptimised = !power.isIgnoringBatteryOptimizations(context.packageName)) }
    }

    /** Returns once the app may use the network, or after a few seconds at the latest; the run then reports what is wrong. */
    suspend fun awaitNetworkAccess() {
        withTimeoutOrNull(UNBLOCK_WAIT_MS) { blocked.first { !it } }
    }

    private fun wifiCallback(): ConnectivityManager.NetworkCallback {
        fun update(capabilities: NetworkCapabilities) {
            wifiName = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) (capabilities.transportInfo as? WifiInfo)?.ssid else legacyName()).cleanSsid()
            _conditions.update { if (it.wifi) it.copy(ssid = wifiName) else it }
        }
        fun lost() {
            wifiName = null
        }
        // From Android 12 the name is only included on request, and only with location permission and location switched on.
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = update(capabilities)
                override fun onLost(network: Network) = lost()
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = update(capabilities)
                override fun onLost(network: Network) = lost()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyName(): String? = wifiManager?.connectionInfo?.ssid

    private fun readNetwork(capabilities: NetworkCapabilities?) {
        val online = capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        // A cable counts as Wi-Fi: what people mean by "Wi-Fi only" is "not over my mobile data".
        val wifi = online && (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        val free = online && (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED))
        if (wifi && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) wifiName = legacyName().cleanSsid()
        _conditions.update {
            it.copy(
                online = online, wifi = wifi, metered = !free, roaming = online && !wifi && isRoaming(capabilities),
                slowMobile = online && !wifi && isSlow(capabilities), ssid = if (wifi) wifiName else null,
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun isRoaming(capabilities: NetworkCapabilities) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
        else connectivity.activeNetworkInfo?.isRoaming == true

    /** 2G, by name where the system tells and by the estimated speed otherwise. Neither needs a permission the user must grant. */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun isSlow(capabilities: NetworkCapabilities): Boolean {
        val type = connectivity.activeNetworkInfo?.subtype ?: TelephonyManager.NETWORK_TYPE_UNKNOWN
        if (type in SLOW_TYPES) return true
        return type == TelephonyManager.NETWORK_TYPE_UNKNOWN && capabilities.linkDownstreamBandwidthKbps in 1..SLOW_KBPS
    }

    private fun readPower(changed: Intent?) {
        val status = changed ?: ContextCompat.registerReceiver(context, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val plugged = (status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        _conditions.update {
            it.copy(
                // "Plugged in" on purpose: a full battery on the charger reports that it is not charging.
                charging = plugged || battery.isCharging,
                batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else it.batteryPercent,
                batterySaver = power.isPowerSaveMode,
            )
        }
    }

    companion object {
        private const val TAG = "ConditionMonitor"
        private const val SLOW_KBPS = 240
        private const val UNBLOCK_WAIT_MS = 10_000L

        @Suppress("DEPRECATION")
        private val SLOW_TYPES = setOf(
            TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_CDMA,
            TelephonyManager.NETWORK_TYPE_1xRTT, TelephonyManager.NETWORK_TYPE_IDEN, TelephonyManager.NETWORK_TYPE_GSM,
        )

        /** Names come quoted, names that are not text come as hex without quotes, and "unknown" comes as a placeholder. */
        fun String?.cleanSsid(): String? = when {
            this == null || isEmpty() || this == "<unknown ssid>" || this == "0x" -> null
            length >= 2 && startsWith('"') && endsWith('"') -> substring(1, length - 1).ifEmpty { null }
            else -> this
        }
    }
}
