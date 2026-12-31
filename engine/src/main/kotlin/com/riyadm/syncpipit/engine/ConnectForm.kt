package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.model.AuthKind
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FieldKind
import com.riyadm.syncpipit.core.model.ProviderField
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.SyncException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What a filled-in form means for the engine. Pure logic; nothing here touches the network. */
internal class ConnectForm private constructor(
    /** rclone options and [SettingKey]s in plain text. */
    val options: Map<String, String>,
    /** Keys of [options] that rclone expects obscured. */
    val obscured: Set<String>,
    /** Secrets left empty on purpose while reconnecting: the stored ones stay. */
    val keep: Set<String>,
    /** Address of a server whose certificate has to be checked. */
    val url: HttpUrl?,
    /** host:port */
    val ssh: String?,
    val ftps: Ftps?,
    val user: String,
    val server: String,
) {
    class Ftps(val address: String, val explicit: Boolean)

    val root: String get() = options[SettingKey.ROOT].orEmpty()

    companion object {
        /** Password fields that rclone stores as they are. The config file as a whole is encrypted. */
        internal val PLAIN_SECRETS = setOf("secret_access_key", "key")

        /** Values that suit a phone: small buffers, no files the app cannot sync, no surprise requests. */
        private val tuning: Map<String, Map<String, String>> = mapOf(
            "drive" to mapOf("scope" to "drive", "skip_gdocs" to "true"),
            "dropbox" to mapOf("chunk_size" to "16Mi", "skip_exports" to "true"),
            "kdrive" to mapOf("chunk_size" to "10Mi", "upload_concurrency" to "2"),
            "s3" to mapOf(
                "env_auth" to "false", "no_check_bucket" to "true", "chunk_size" to "8Mi", "upload_concurrency" to "2",
                // Reading rclone's own time stamp would take one request per file.
                "override.use_server_modtime" to "true",
            ),
            "b2" to mapOf("chunk_size" to "8Mi", "upload_concurrency" to "2"),
        )

        /**
         * [previous] is the stored section of the account that is being reconnected.
         * [readFile] returns the text behind a content:// address or a path.
         */
        fun parse(spec: ProviderSpec, values: Map<String, String>, previous: Map<String, String>?, readFile: (String) -> String): ConnectForm {
            val visible = spec.fields.filter { isVisible(it, spec, values) }
            val filled = visible.associate { field ->
                val raw = values[field.key] ?: field.default
                field.key to if (field.kind.isSecret) raw else raw.trim()
            }
            fun ui(key: String) = filled[key].orEmpty()

            val options = LinkedHashMap(tuning[spec.backend].orEmpty())
            val keep = mutableSetOf<String>()
            for (field in visible) {
                val value = filled.getValue(field.key)
                val stored = if (field.key == UiKey.SSH_KEY_TEXT || field.key == UiKey.SSH_KEY_FILE) "key_pem" else field.key
                if (value.isEmpty()) {
                    if (field.kind.isSecret && previous?.get(stored) != null) keep += stored
                    else if (field.required) throw SyncException(ErrorKind.UNKNOWN, "${field.key.removePrefix("ui.")} is empty")
                } else if (!field.key.startsWith("ui.")) {
                    options[field.key] = value
                }
            }

            var url: HttpUrl? = null
            var ssh: String? = null
            var ftps: Ftps? = null
            var user = listOf("user", "email", "username", "apple_id").firstNotNullOfOrNull { options[it] }.orEmpty()
            var server = ""

            when (spec.backend) {
                "webdav" -> {
                    url = ServerUrl.parse(ui("url"), ui(UiKey.INSECURE) == "true")
                    options["url"] = url.toString()
                    if (user.isEmpty() && "pass" in keep) keep -= "pass"
                    server = url.host
                }
                "smb" -> {
                    val typed = ui("host").replace('\\', '/').removePrefix("smb:").trim('/')
                    val host = typed.substringBefore('/')
                    if (host.isEmpty()) throw SyncException(ErrorKind.HOST_NOT_FOUND, "This is not a valid server address")
                    options["host"] = bracketed(host)
                    options["port"] = port(ui("port"), 445)
                    if (ui(UiKey.SMB_USER_TYPE) == "guest") options["user"] = "guest"
                    user = options["user"].orEmpty()
                    val path = Remotes.join(typed.substringAfter('/', "").trim('/'), ui(UiKey.PATH).replace('\\', '/').trim('/'))
                    if (path.isNotEmpty()) options[SettingKey.ROOT] = path
                    if (ui(UiKey.SMB_ENCRYPT) == "true") options[SettingKey.SMB_ENCRYPT] = "true"
                    server = host
                }
                "sftp" -> {
                    server = plainHost(ui("host"))
                    options["host"] = bracketed(server)
                    options["port"] = port(ui("port"), 22)
                    ssh = "${options["host"]}:${options["port"]}"
                    val key = ui(UiKey.SSH_KEY_TEXT).ifBlank { ui(UiKey.SSH_KEY_FILE).takeIf { it.isNotBlank() }?.let { if ("PRIVATE KEY" in it) it else readFile(it) }.orEmpty() }
                    if (key.isNotBlank()) options["key_pem"] = pemLine(key)
                    if (ui(UiKey.PATH).isNotEmpty()) options[SettingKey.ROOT] = path(ui(UiKey.PATH))
                }
                "ftp" -> {
                    server = plainHost(ui("host"))
                    options["host"] = server
                    val tls = ui(UiKey.FTP_TLS)
                    options["tls"] = (tls == "implicit").toString()
                    options["explicit_tls"] = (tls == "explicit").toString()
                    options["port"] = port(ui("port"), if (tls == "implicit") 990 else 21)
                    if (tls != "none") ftps = Ftps("${bracketed(server)}:${options["port"]}", tls == "explicit")
                    if (user.isEmpty()) {
                        user = "anonymous"
                        options["user"] = user
                        options["pass"] = user
                        keep -= "pass"
                    }
                    when (ui(UiKey.FTP_ROOT)) {
                        "root" -> options[SettingKey.ROOT] = "/"
                        "other" -> options[SettingKey.ROOT] = path(ui(UiKey.PATH))
                    }
                }
                "s3" -> {
                    ui("endpoint").takeIf { it.isNotEmpty() }?.let {
                        url = ServerUrl.parse(it, ui(UiKey.INSECURE) == "true")
                        options["endpoint"] = url.toString().trimEnd('/')
                        server = url.host
                    }
                    user = options["access_key_id"].orEmpty()
                }
                "koofr" -> options["endpoint"]?.let { options["endpoint"] = ServerUrl.parse(it, false).toString().trimEnd('/') }
                "b2" -> user = options["account"].orEmpty()
            }
            ui(UiKey.BUCKET).trim('/').takeIf { it.isNotEmpty() }?.let { options[SettingKey.ROOT] = it }

            val obscured = visible.filter { it.kind == FieldKind.PASSWORD && !it.key.startsWith("ui.") && it.key !in PLAIN_SECRETS }.map { it.key }.toSet()
            return ConnectForm(options, obscured.intersect(options.keys), keep, url, ssh, ftps, user, server)
        }

        /** The reverse of [parse]: the values that lead to the stored [section], leaving out secrets and one-time codes. */
        fun describe(spec: ProviderSpec, section: Map<String, String>): Map<String, String> {
            val values = LinkedHashMap<String, String>()
            for (field in spec.fields) {
                if (field.kind.isSecret || field.key.startsWith("ui.") || field.key == UiKey.ONE_TIME_CODE) continue
                section[field.key]?.takeIf { it.isNotEmpty() }?.let { values[field.key] = it }
            }
            val root = section[SettingKey.ROOT].orEmpty()
            fun isHttp(key: String) = section[key].orEmpty().startsWith("http://").toString()
            when (spec.backend) {
                "webdav" -> {
                    values[UiKey.INSECURE] = isHttp("url")
                    if (spec.auth == AuthKind.NEXTCLOUD_LOGIN) {
                        section["url"]?.toHttpUrlOrNull()?.let { values["url"] = ServerUrl.cloudBase(it).toString() }
                    }
                }
                "smb" -> {
                    values[UiKey.SMB_USER_TYPE] = if (section["user"] == "guest") "guest" else "user"
                    values[UiKey.PATH] = root
                    values[UiKey.SMB_ENCRYPT] = (section[SettingKey.SMB_ENCRYPT] == "true").toString()
                }
                "sftp" -> {
                    values[UiKey.SSH_AUTH] = if (section["key_pem"].isNullOrEmpty()) "password" else "key_text"
                    values[UiKey.PATH] = root
                }
                "ftp" -> {
                    values[UiKey.FTP_TLS] = when {
                        section["tls"] == "true" -> "implicit"
                        section["explicit_tls"] == "true" -> "explicit"
                        else -> "none"
                    }
                    values[UiKey.FTP_ROOT] = when (root) {
                        "" -> "home"
                        "/" -> "root"
                        else -> "other"
                    }
                    if (values[UiKey.FTP_ROOT] == "other") values[UiKey.PATH] = root
                    if (section["user"] == "anonymous") values -= "user"
                }
                "s3" -> {
                    values[UiKey.INSECURE] = isHttp("endpoint")
                    values[UiKey.BUCKET] = root
                }
                "b2" -> values[UiKey.BUCKET] = root
                "drive" -> values[UiKey.SHARED_DRIVE] = (!section["team_drive"].isNullOrEmpty()).toString()
            }
            return values
        }

        private val FieldKind.isSecret get() = this == FieldKind.PASSWORD || this == FieldKind.MULTILINE_SECRET || this == FieldKind.FILE

        private fun isVisible(field: ProviderField, spec: ProviderSpec, values: Map<String, String>): Boolean {
            val (key, wanted) = field.visibleWhen ?: return true
            return (values[key] ?: spec.fields.first { it.key == key }.default) in wanted
        }

        private fun plainHost(typed: String): String {
            val host = typed.substringAfter("://").trimEnd('/').removeSurrounding("[", "]")
            if (host.isEmpty() || host.any { it == '/' || it.isWhitespace() }) throw SyncException(ErrorKind.HOST_NOT_FOUND, "This is not a valid server address")
            return host
        }

        /** IPv6 addresses need brackets in front of a port. */
        private fun bracketed(host: String) = if (':' in host && !host.startsWith("[")) "[$host]" else host

        private fun port(typed: String, default: Int): String {
            if (typed.isEmpty()) return default.toString()
            val port = typed.toIntOrNull()?.takeIf { it in 1..65535 } ?: throw SyncException(ErrorKind.HOST_NOT_FOUND, "Port $typed is not valid")
            return port.toString()
        }

        private fun path(typed: String) = if (typed.trim('/').isEmpty()) typed.take(1) else typed.trimEnd('/')

        /** rclone wants the key on one line, with "\n" written out. */
        private fun pemLine(key: String) = key.trim().lines().joinToString("\\n") { it.trim() } + "\\n"
    }
}

/** What people type or paste as the address of a server. */
internal object ServerUrl {
    fun parse(typed: String, allowHttp: Boolean): HttpUrl {
        val text = typed.trim()
        val url = (if ("://" in text) text else "https://$text").toHttpUrlOrNull()
            ?: throw SyncException(ErrorKind.HOST_NOT_FOUND, "This is not a valid server address")
        if (!url.isHttps && !allowHttp) throw SyncException(ErrorKind.CERTIFICATE, "Unencrypted http is not allowed for this account")
        return url.newBuilder().query(null).fragment(null).username("").password("").build()
    }

    /** The address Nextcloud or ownCloud is installed at, from any address inside it. */
    fun cloudBase(url: HttpUrl): HttpUrl {
        val end = url.pathSegments.indexOfFirst { it in APP_PATHS }
        val kept = (if (end < 0) url.pathSegments else url.pathSegments.take(end)).filter { it.isNotEmpty() }
        return url.newBuilder().encodedPath("/").apply { kept.forEach(::addPathSegment) }.build()
    }

    fun davFiles(base: HttpUrl, userId: String): HttpUrl =
        base.newBuilder().addPathSegments("remote.php/dav/files").addPathSegment(userId).build()

    fun HttpUrl.hostAndPort() = (if (':' in host) "[$host]" else host) + ":" + port

    private val APP_PATHS = setOf("index.php", "remote.php", "apps", "login", "settings", "s", "f")
}
