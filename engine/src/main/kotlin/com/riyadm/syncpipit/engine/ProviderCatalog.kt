package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.model.AuthKind
import com.riyadm.syncpipit.core.model.FieldKind
import com.riyadm.syncpipit.core.model.ProviderField
import com.riyadm.syncpipit.core.model.ProviderGroup
import com.riyadm.syncpipit.core.model.ProviderSpec

/** Form keys that [ConnectForm] interprets; every other key is an option of the rclone backend. */
internal object UiKey {
    /** Good for one sign-in; never shown again. */
    const val ONE_TIME_CODE = "2fa"
    const val INSECURE = "ui.insecure"
    const val PATH = "ui.path"
    const val BUCKET = "ui.bucket"

    /** "browser" or "password" */
    const val LOGIN = "ui.login"
    const val SHARED_DRIVE = "ui.shared_drive"
    const val SITE = "ui.site"

    /** "user" or "guest" */
    const val SMB_USER_TYPE = "ui.user_type"
    const val SMB_ENCRYPT = "ui.encrypt"

    /** "password", "key_text" or "key_file" */
    const val SSH_AUTH = "ui.auth"
    const val SSH_KEY_TEXT = "ui.key_text"

    /** content:// address, file path, or the key itself */
    const val SSH_KEY_FILE = "ui.key_file"

    /** "none", "explicit" or "implicit" */
    const val FTP_TLS = "ui.ftp_tls"

    /** "home", "root" or "other" (then [PATH]) */
    const val FTP_ROOT = "ui.ftp_root"
    const val LOGIN_TOKEN = "ui.login_token"
}

/**
 * Every service the app can connect to. Toggles use "true" and "false". A field that is hidden by
 * [ProviderField.visibleWhen] is neither required nor sent.
 */
object ProviderCatalog {
    val all: List<ProviderSpec> = listOf(
        ProviderSpec(
            "gdrive", "Google Drive", ProviderGroup.CLOUD, AuthKind.OAUTH, "drive",
            fields = listOf(ProviderField(UiKey.SHARED_DRIVE, FieldKind.TOGGLE, "field_shared_drive", "help_shared_drive", default = "false", advanced = true)),
            hasNativeTrash = true, hasNativeVersions = true, supportsPermanentDelete = true, supportsSmartChanges = true, supportsCustomClientId = true,
        ),
        ProviderSpec(
            "onedrive", "OneDrive", ProviderGroup.CLOUD, AuthKind.OAUTH, "onedrive",
            fields = listOf(microsoftCloud),
            hasNativeTrash = true, hasNativeVersions = true, supportsPermanentDelete = true, supportsSmartChanges = true, supportsCustomClientId = true,
        ),
        ProviderSpec(
            "sharepoint", "SharePoint", ProviderGroup.CLOUD, AuthKind.OAUTH, "onedrive",
            fields = listOf(ProviderField(UiKey.SITE, FieldKind.TEXT, "field_site", "help_site"), microsoftCloud),
            hasNativeTrash = true, hasNativeVersions = true, supportsPermanentDelete = true, supportsSmartChanges = true, supportsCustomClientId = true,
        ),
        ProviderSpec(
            "dropbox", "Dropbox", ProviderGroup.CLOUD, AuthKind.OAUTH, "dropbox",
            hasNativeTrash = true, hasNativeVersions = true, supportsSmartChanges = true, supportsCustomClientId = true,
        ),
        ProviderSpec("box", "Box", ProviderGroup.CLOUD, AuthKind.OAUTH, "box", hasNativeTrash = true, supportsCustomClientId = true),
        ProviderSpec(
            "mega", "MEGA", ProviderGroup.CLOUD, AuthKind.FORM, "mega",
            fields = listOf(text("user", "field_email", required = true), password("pass"), oneTimeCode),
            hasNativeTrash = true, supportsPermanentDelete = true,
        ),
        ProviderSpec(
            "pcloud", "pCloud", ProviderGroup.CLOUD, AuthKind.OAUTH, "pcloud",
            fields = listOf(
                choice(
                    "hostname", "field_data_region", "", "help_pcloud_region", advanced = true,
                    choices = listOf("" to "choice_automatic", "api.pcloud.com" to "choice_region_us", "eapi.pcloud.com" to "choice_region_eu"),
                ),
            ),
            hasNativeTrash = true, hasNativeVersions = true, supportsCustomClientId = true,
        ),
        ProviderSpec("yandex", "Yandex Disk", ProviderGroup.CLOUD, AuthKind.OAUTH, "yandex", hasNativeTrash = true, supportsPermanentDelete = true, supportsCustomClientId = true),
        ProviderSpec("hidrive", "HiDrive", ProviderGroup.CLOUD, AuthKind.OAUTH, "hidrive", supportsCustomClientId = true),
        ProviderSpec(
            "jottacloud", "Jottacloud", ProviderGroup.CLOUD, AuthKind.FORM, "jottacloud",
            fields = listOf(password(UiKey.LOGIN_TOKEN, "field_login_token", "help_login_token_jottacloud")),
            hasNativeTrash = true, hasNativeVersions = true, supportsPermanentDelete = true,
        ),
        ProviderSpec(
            "koofr", "Koofr", ProviderGroup.CLOUD, AuthKind.FORM, "koofr",
            fields = listOf(
                choice(
                    "provider", "field_service", "koofr",
                    choices = listOf("koofr" to "choice_koofr", "digistorage" to "choice_digistorage", "other" to "choice_other"),
                ),
                ProviderField("endpoint", FieldKind.URL, "field_server_url", required = true, visibleWhen = "provider" to setOf("other")),
                text("user", "field_email", required = true),
                password("password", "field_app_password", "help_app_password"),
            ),
        ),
        ProviderSpec(
            "kdrive", "kDrive", ProviderGroup.CLOUD, AuthKind.OAUTH, "kdrive",
            fields = listOf(text("drive_id", "field_drive_id", "help_drive_id_kdrive", required = true)),
            hasNativeTrash = true,
        ),
        ProviderSpec(
            "mailru", "Mail.ru Cloud", ProviderGroup.CLOUD, AuthKind.FORM, "mailru",
            fields = listOf(text("user", "field_email", required = true), password("pass", "field_app_password", "help_app_password_mailru")),
            hasNativeTrash = true,
        ),
        ProviderSpec("premiumizeme", "premiumize.me", ProviderGroup.CLOUD, AuthKind.OAUTH, "premiumizeme", supportsCustomClientId = true),
        ProviderSpec("putio", "put.io", ProviderGroup.CLOUD, AuthKind.OAUTH, "putio", supportsCustomClientId = true),
        ProviderSpec(
            "zoho", "Zoho WorkDrive", ProviderGroup.CLOUD, AuthKind.OAUTH, "zoho",
            fields = listOf(
                choice(
                    "region", "field_data_region", "com", "help_zoho_region",
                    choices = listOf(
                        "com" to "choice_region_global", "eu" to "choice_region_eu", "in" to "choice_region_india",
                        "jp" to "choice_region_japan", "com.cn" to "choice_region_china", "com.au" to "choice_region_australia",
                    ),
                ),
            ),
            hasNativeTrash = true, supportsCustomClientId = true,
        ),
        ProviderSpec(
            "icloud", "iCloud Drive", ProviderGroup.CLOUD, AuthKind.FORM, "iclouddrive",
            fields = listOf(text("apple_id", "field_apple_id", required = true), password("password", help = "help_password_icloud")),
            hasNativeTrash = true, beta = true,
        ),
        ProviderSpec(
            "protondrive", "Proton Drive", ProviderGroup.CLOUD, AuthKind.FORM, "protondrive",
            fields = listOf(
                text("username", "field_user", required = true),
                password("password"),
                password("mailbox_password", "field_mailbox_password", "help_mailbox_password", required = false, advanced = true),
                oneTimeCode,
            ),
            hasNativeTrash = true, beta = true,
        ),
        ProviderSpec(
            "internxt", "Internxt", ProviderGroup.CLOUD, AuthKind.FORM, "internxt",
            fields = listOf(text("email", "field_email", required = true), password("pass")),
            beta = true,
        ),

        ProviderSpec(
            "nextcloud", "Nextcloud", ProviderGroup.SELF_HOSTED, AuthKind.NEXTCLOUD_LOGIN, "webdav",
            fields = cloudServerFields("browser"),
            hasNativeTrash = true, hasNativeVersions = true, supportsSmartChanges = true, isLan = true,
        ),
        ProviderSpec(
            "owncloud", "ownCloud", ProviderGroup.SELF_HOSTED, AuthKind.NEXTCLOUD_LOGIN, "webdav",
            fields = cloudServerFields("password"),
            hasNativeTrash = true, hasNativeVersions = true, supportsSmartChanges = true, isLan = true,
        ),
        ProviderSpec(
            "webdav", "WebDAV", ProviderGroup.SELF_HOSTED, AuthKind.FORM, "webdav",
            fields = listOf(
                ProviderField("url", FieldKind.URL, "field_server_url", "help_webdav_url", required = true),
                text("user", "field_user"),
                password("pass", required = false),
                insecure,
            ),
            isLan = true,
        ),

        ProviderSpec(
            "smb", "SMB / Windows share", ProviderGroup.NETWORK, AuthKind.FORM, "smb",
            fields = listOf(
                ProviderField("host", FieldKind.HOST, "field_server", "help_smb_server", required = true),
                text(UiKey.PATH, "field_share", "help_share"),
                choice(UiKey.SMB_USER_TYPE, "field_sign_in_as", "user", choices = listOf("user" to "choice_registered_user", "guest" to "choice_guest")),
                ProviderField("user", FieldKind.TEXT, "field_user", required = true, visibleWhen = UiKey.SMB_USER_TYPE to setOf("user")),
                ProviderField("pass", FieldKind.PASSWORD, "field_password", visibleWhen = UiKey.SMB_USER_TYPE to setOf("user")),
                ProviderField("domain", FieldKind.TEXT, "field_domain", "help_domain", advanced = true, visibleWhen = UiKey.SMB_USER_TYPE to setOf("user")),
                ProviderField("port", FieldKind.PORT, "field_port", default = "445", advanced = true),
                ProviderField(UiKey.SMB_ENCRYPT, FieldKind.TOGGLE, "field_smb_encrypt", "help_smb_encrypt", default = "false", advanced = true),
            ),
            isLan = true,
        ),
        ProviderSpec(
            "sftp", "SFTP", ProviderGroup.NETWORK, AuthKind.FORM, "sftp",
            fields = listOf(
                ProviderField("host", FieldKind.HOST, "field_server", required = true),
                ProviderField("port", FieldKind.PORT, "field_port", default = "22"),
                text("user", "field_user", required = true),
                choice(
                    UiKey.SSH_AUTH, "field_sign_in_with", "password",
                    choices = listOf("password" to "choice_password", "key_text" to "choice_key_text", "key_file" to "choice_key_file"),
                ),
                ProviderField("pass", FieldKind.PASSWORD, "field_password", required = true, visibleWhen = UiKey.SSH_AUTH to setOf("password")),
                ProviderField(UiKey.SSH_KEY_TEXT, FieldKind.MULTILINE_SECRET, "field_private_key", "help_private_key", required = true, visibleWhen = UiKey.SSH_AUTH to setOf("key_text")),
                ProviderField(UiKey.SSH_KEY_FILE, FieldKind.FILE, "field_private_key_file", "help_private_key", required = true, visibleWhen = UiKey.SSH_AUTH to setOf("key_file")),
                ProviderField("key_file_pass", FieldKind.PASSWORD, "field_key_passphrase", "help_key_passphrase", visibleWhen = UiKey.SSH_AUTH to setOf("key_text", "key_file")),
                ProviderField(UiKey.PATH, FieldKind.TEXT, "field_start_folder", "help_start_folder", advanced = true),
            ),
            isLan = true,
        ),
        ProviderSpec(
            "ftp", "FTP", ProviderGroup.NETWORK, AuthKind.FORM, "ftp",
            fields = listOf(
                ProviderField("host", FieldKind.HOST, "field_server", required = true),
                choice(
                    UiKey.FTP_TLS, "field_ftp_security", "explicit", "help_ftp_security",
                    choices = listOf("explicit" to "choice_ftps_explicit", "implicit" to "choice_ftps_implicit", "none" to "choice_ftp_plain"),
                ),
                ProviderField("port", FieldKind.PORT, "field_port", "help_ftp_port"),
                text("user", "field_user", "help_ftp_user"),
                password("pass", required = false),
                choice(
                    UiKey.FTP_ROOT, "field_start_folder", "home", advanced = true,
                    choices = listOf("home" to "choice_home_folder", "root" to "choice_root_folder", "other" to "choice_other"),
                ),
                ProviderField(UiKey.PATH, FieldKind.TEXT, "field_folder_path", required = true, advanced = true, visibleWhen = UiKey.FTP_ROOT to setOf("other")),
            ),
            isLan = true,
        ),

        ProviderSpec(
            "s3", "Amazon S3 / compatible", ProviderGroup.OBJECT_STORAGE, AuthKind.FORM, "s3",
            fields = listOf(
                choice("provider", "field_service", "AWS", choices = s3Services),
                ProviderField(
                    "endpoint", FieldKind.URL, "field_endpoint", "help_endpoint", required = true,
                    visibleWhen = "provider" to s3Services.map { it.first }.toSet() - "AWS",
                ),
                text("region", "field_region", "help_region"),
                text("access_key_id", "field_access_key", required = true),
                password("secret_access_key", "field_secret_key"),
                text(UiKey.BUCKET, "field_bucket", "help_bucket"),
                insecure,
            ),
        ),
        ProviderSpec(
            "b2", "Backblaze B2", ProviderGroup.OBJECT_STORAGE, AuthKind.FORM, "b2",
            fields = listOf(
                text("account", "field_key_id", "help_key_id_b2", required = true),
                password("key", "field_application_key"),
                text(UiKey.BUCKET, "field_bucket", "help_bucket"),
            ),
            hasNativeTrash = true, hasNativeVersions = true, supportsPermanentDelete = true,
        ),
    )

    private val byId = all.associateBy { it.id }

    fun find(id: String): ProviderSpec? = byId[id]
}

// Top-level so that they are initialised before the catalogue above uses them.

private val insecure = ProviderField(UiKey.INSECURE, FieldKind.TOGGLE, "field_insecure", "help_insecure", default = "false", advanced = true)

private val oneTimeCode = ProviderField(UiKey.ONE_TIME_CODE, FieldKind.TEXT, "field_one_time_code", "help_one_time_code")

private val microsoftCloud = ProviderField(
    "region", FieldKind.CHOICE, "field_microsoft_cloud", default = "global", advanced = true,
    choices = listOf("global" to "choice_region_global", "us" to "choice_microsoft_us_government", "cn" to "choice_region_china"),
)

/** rclone's names for the services, which decide about their quirks. */
private val s3Services = listOf(
    "AWS" to "choice_s3_aws",
    "Cloudflare" to "choice_s3_cloudflare",
    "DigitalOcean" to "choice_s3_digitalocean",
    "Hetzner" to "choice_s3_hetzner",
    "IDrive" to "choice_s3_idrive",
    "IONOS" to "choice_s3_ionos",
    "Linode" to "choice_s3_linode",
    "Minio" to "choice_s3_minio",
    "OVHcloud" to "choice_s3_ovhcloud",
    "Scaleway" to "choice_s3_scaleway",
    "Storj" to "choice_s3_storj",
    "Synology" to "choice_s3_synology",
    "Wasabi" to "choice_s3_wasabi",
    "Other" to "choice_other",
)

private fun text(key: String, label: String, help: String? = null, required: Boolean = false) =
    ProviderField(key, FieldKind.TEXT, label, help, required)

private fun password(key: String, label: String = "field_password", help: String? = null, required: Boolean = true, advanced: Boolean = false) =
    ProviderField(key, FieldKind.PASSWORD, label, help, required, advanced = advanced)

private fun choice(key: String, label: String, default: String, help: String? = null, advanced: Boolean = false, choices: List<Pair<String, String>>) =
    ProviderField(key, FieldKind.CHOICE, label, help, default = default, choices = choices, advanced = advanced)

private fun cloudServerFields(defaultLogin: String) = listOf(
    ProviderField("url", FieldKind.URL, "field_server_url", "help_cloud_server_url", required = true),
    choice(
        UiKey.LOGIN, "field_sign_in_with", defaultLogin, "help_browser_login",
        choices = listOf("browser" to "choice_browser", "password" to "choice_user_and_app_password"),
    ),
    ProviderField("user", FieldKind.TEXT, "field_user", required = true, visibleWhen = UiKey.LOGIN to setOf("password")),
    ProviderField("pass", FieldKind.PASSWORD, "field_app_password", "help_app_password", required = true, visibleWhen = UiKey.LOGIN to setOf("password")),
    insecure,
)
