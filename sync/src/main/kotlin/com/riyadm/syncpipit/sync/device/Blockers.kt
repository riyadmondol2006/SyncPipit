package com.riyadm.syncpipit.sync.device

import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.contract.DeviceConditions
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.NetworkChoice

internal object Blockers {
    /** Everything that keeps [pair] from syncing by itself now, in the order of the enum. */
    fun of(pair: FolderPair, account: Account?, settings: AppSettings, device: DeviceConditions, picked: Boolean): List<Blocker> {
        val options = pair.options ?: settings.syncOptions
        val ssidRule = options.allowedSsids.isNotEmpty() || options.blockedSsids.isNotEmpty()
        val homeOnly = account?.onlyOnSsids.orEmpty()
        val onMobile = device.online && !device.wifi
        return buildSet {
            if (!settings.autosync) add(Blocker.AUTOSYNC_OFF)
            if (!pair.enabled) add(Blocker.PAIR_OFF)
            if (!options.autosync) add(Blocker.PAIR_AUTOSYNC_OFF)
            if (pair.hold != null) add(Blocker.NEEDS_REVIEW)
            // A picked folder carries its own permission, which is checked when it is opened.
            if (!picked && !device.storageAccess) add(Blocker.STORAGE_PERMISSION)
            if (account == null || account.status == AccountStatus.SIGN_IN_REQUIRED) add(Blocker.SIGN_IN_REQUIRED)
            if (!device.online) add(Blocker.NO_INTERNET)
            if (device.online && !device.wifi && options.network == NetworkChoice.WIFI_ONLY) add(Blocker.WAITING_FOR_WIFI)
            if (device.wifi) {
                if (device.metered && !options.allowMeteredWifi) add(Blocker.METERED_WIFI)
                val name = device.ssid
                if (name == null) {
                    // Without a rule the name does not matter; with one, an unknown network counts as not allowed.
                    if (ssidRule || homeOnly.isNotEmpty()) add(Blocker.WIFI_NAME_UNKNOWN)
                } else if (options.allowedSsids.isNotEmpty() && name !in options.allowedSsids || name in options.blockedSsids) {
                    add(Blocker.WIFI_NOT_ALLOWED)
                }
            }
            if (onMobile && device.roaming && !options.allowRoaming) add(Blocker.ROAMING)
            if (onMobile && device.slowMobile && !options.allowSlowMobile) add(Blocker.SLOW_MOBILE)
            if (options.chargingOnly && !device.charging) add(Blocker.NOT_CHARGING)
            if (!device.charging && device.batteryPercent < options.minBatteryPercent) add(Blocker.BATTERY_LOW)
            if (options.pauseInBatterySaver && device.batterySaver) add(Blocker.BATTERY_SAVER)
            if (homeOnly.isNotEmpty() && device.online && (!device.wifi || device.ssid != null && device.ssid !in homeOnly)) add(Blocker.ACCOUNT_WIFI_ONLY)
        }.sorted()
    }

    /** These go away by themselves, so it is worth watching for the moment they do. */
    val passing = setOf(
        Blocker.NO_INTERNET, Blocker.WAITING_FOR_WIFI, Blocker.METERED_WIFI, Blocker.WIFI_NOT_ALLOWED, Blocker.WIFI_NAME_UNKNOWN, Blocker.ROAMING,
        Blocker.SLOW_MOBILE, Blocker.NOT_CHARGING, Blocker.BATTERY_LOW, Blocker.BATTERY_SAVER, Blocker.ACCOUNT_WIFI_ONLY,
    )

    /** What still matters when the user asked for the run and it only failed the first time. */
    val forRequested = setOf(Blocker.STORAGE_PERMISSION, Blocker.SIGN_IN_REQUIRED, Blocker.NO_INTERNET)
}
