package com.riyadm.syncpipit.core.model

import kotlinx.serialization.Serializable

/** A connected storage service. Credentials are never stored here; they live in the engine's encrypted config. */
@Serializable
data class Account(
    val id: String,
    /** [ProviderSpec.id], e.g. "gdrive", "nextcloud", "smb". */
    val providerId: String,
    val name: String,
    /** Login name or e-mail, for display only. */
    val userLabel: String = "",
    /** Host or URL for self-hosted services, for display only. */
    val server: String = "",
    val position: Int = 0,
    /** Connect only while on one of these Wi-Fi networks. Empty means anywhere. */
    val onlyOnSsids: List<String> = emptyList(),
    val wakeOnLan: WakeOnLan? = null,
    /** Skip the full remote scan when the service reports that nothing changed. */
    val smartChangeDetection: Boolean = true,
    val quota: Quota? = null,
    val status: AccountStatus = AccountStatus.CONNECTED,
)

enum class AccountStatus { CONNECTED, SIGN_IN_REQUIRED, UNREACHABLE }

@Serializable
data class Quota(val used: Long? = null, val total: Long? = null, val free: Long? = null, val checkedAt: Long = 0)

@Serializable
data class WakeOnLan(
    val macAddress: String,
    val broadcastAddress: String = "255.255.255.255",
    val port: Int = 9,
    val waitSeconds: Int = 20,
)

enum class ProviderGroup { CLOUD, SELF_HOSTED, NETWORK, OBJECT_STORAGE }

enum class AuthKind {
    /** Opens the browser and returns to the app. */
    OAUTH,

    /** Nextcloud / ownCloud browser login that yields an app password. */
    NEXTCLOUD_LOGIN,

    /** A form filled in by the user. */
    FORM,
}

enum class FieldKind { TEXT, URL, HOST, PORT, PASSWORD, MULTILINE_SECRET, FILE, TOGGLE, CHOICE }

data class ProviderField(
    /** Key in the engine configuration, or a "ui." prefixed key that the engine module interprets itself. */
    val key: String,
    val kind: FieldKind,
    /** String resource name in :app, e.g. "field_server". */
    val labelRes: String,
    val helpRes: String? = null,
    val required: Boolean = false,
    val default: String = "",
    /** value -> string resource name. */
    val choices: List<Pair<String, String>> = emptyList(),
    val advanced: Boolean = false,
    /** Show only while another field has one of these values. */
    val visibleWhen: Pair<String, Set<String>>? = null,
)

data class ProviderSpec(
    val id: String,
    /** Brand name, never translated. */
    val displayName: String,
    val group: ProviderGroup,
    val auth: AuthKind,
    /** rclone backend type. */
    val backend: String,
    val fields: List<ProviderField> = emptyList(),
    /** Service keeps deleted files in its own recycle bin. */
    val hasNativeTrash: Boolean = false,
    /** Service keeps earlier versions of overwritten files. */
    val hasNativeVersions: Boolean = false,
    /** Allows "delete permanently, skip the recycle bin". */
    val supportsPermanentDelete: Boolean = false,
    val supportsSmartChanges: Boolean = false,
    /** Lives on the local network, so Wake-on-LAN makes sense. */
    val isLan: Boolean = false,
    /** Accepts the user's own OAuth client id and secret. */
    val supportsCustomClientId: Boolean = false,
    /** Relies on an unofficial API; shown with a "beta" label. */
    val beta: Boolean = false,
)
