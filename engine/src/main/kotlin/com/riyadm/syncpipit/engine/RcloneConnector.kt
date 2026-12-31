package com.riyadm.syncpipit.engine

import android.content.Context
import androidx.core.net.toUri
import com.riyadm.syncpipit.core.contract.AccountConnector
import com.riyadm.syncpipit.core.contract.ConnectStep
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.AuthKind
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.engine.ServerUrl.hostAndPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Sets accounts up in the engine's config. It never stores [Account]s: the caller saves the one from
 * [ConnectStep.Done] and deletes it after [disconnect].
 *
 * [defaultClient] returns the OAuth client id and secret for a provider id: the user's own if set, otherwise
 * the one built into the app, or null to use rclone's.
 */
class RcloneConnector(
    context: Context,
    private val rc: RcClient,
    private val storage: RcloneStorage,
    private val defaultClient: suspend (providerId: String) -> Pair<String, String>? = { null },
) : AccountConnector {
    private val context = context.applicationContext

    override val providers: List<ProviderSpec> get() = ProviderCatalog.all

    override fun provider(id: String): ProviderSpec = ProviderCatalog.find(id) ?: throw IllegalArgumentException("Unknown provider $id")

    // The engine's sign-in server has one fixed port, so there can only be one attempt at a time.
    private val oneAtATime = Mutex()

    @Volatile
    private var answers: Channel<String>? = null

    override suspend fun answer(value: String) {
        answers?.send(value)
    }

    override fun connect(spec: ProviderSpec, values: Map<String, String>, existing: Account?): Flow<ConnectStep> = channelFlow {
        oneAtATime.withLock {
            val replies = Channel<String>(Channel.UNLIMITED).also { answers = it }
            val attempt = Attempt(spec, values, existing, channel, replies)
            try {
                send(ConnectStep.Working)
                send(ConnectStep.Done(attempt.run()))
            } catch (e: SyncException) {
                send(ConnectStep.Failed(e.error))
            } finally {
                answers = null
                withContext(NonCancellable) { optional { deleteUnfinished() } }
            }
        }
    }.flowOn(Dispatchers.Default)

    /** One attempt works on a temporary section, so that an account keeps working if reconnecting it fails. */
    private inner class Attempt(
        private val spec: ProviderSpec,
        private val values: Map<String, String>,
        private val existing: Account?,
        private val steps: SendChannel<ConnectStep>,
        private val replies: Channel<String>,
    ) {
        private val accountId = existing?.id ?: UUID.randomUUID().toString().replace("-", "")
        private val section = TEMPORARY + accountId
        private var user = ""

        suspend fun run(): Account {
            deleteUnfinished()
            val previous = existing?.let { section(Remotes.account(it.id)).ifEmpty { null } }
            val form = withContext(Dispatchers.IO) { ConnectForm.parse(spec, values, previous, ::readKeyFile) }
            user = form.user

            val options = LinkedHashMap<String, String>()
            if (spec.auth == AuthKind.OAUTH && previous != null) options += previous - RENEWED
            options["type"] = spec.backend
            options += form.options
            if (spec.supportsCustomClientId) defaultClient(spec.id)?.let { (id, secret) ->
                options["client_id"] = id
                options["client_secret"] = secret
            }
            val identity = checkIdentity(form, previous)
            options += identity
            val obscured = form.obscured.toMutableSet()
            if (spec.backend == "webdav") {
                val kept = if ("pass" in form.keep) reveal(previous, "pass") else null
                options += webDav(form, options["pass"] ?: kept, identity[SettingKey.TLS_PIN])
                if ("pass" in options) obscured += "pass"
            }

            putSection(section, options, obscured, replace = true)
            // Kept secrets are already in the form rclone stores.
            putSection(section, form.keep.filterNot { it in options }.associateWith { previous!!.getValue(it) })
            setUp()

            val fs = Remotes.fs(section, form.root)
            validate(fs)
            if (options[SettingKey.SMB_ENCRYPT] == "true") storage.requireSmbEncryption(section, form.root)
            if (user.isEmpty()) user = signedInAs()
            val quota = optional { storage.quota(fs) }

            rc.call("syncpipit/config-rename", objectOf("from" to section, "to" to Remotes.account(accountId)))
            storage.forget(accountId)
            val account = existing ?: Account(accountId, spec.id, spec.displayName)
            return account.copy(userLabel = user, server = form.server, status = AccountStatus.CONNECTED, quota = quota)
        }

        private suspend fun ask(step: ConnectStep): String {
            while (replies.tryReceive().isSuccess) Unit // a double tap on the previous question
            steps.send(step)
            return replies.receive().also { steps.send(ConnectStep.Working) }
        }

        // region Certificates and host keys

        private suspend fun checkIdentity(form: ConnectForm, previous: Map<String, String>?): Map<String, String> {
            form.ssh?.let { address ->
                val known = previous?.get("host_keys").orEmpty()
                val probe = rc.run("syncpipit/probe-ssh", objectOf("address" to address, "known" to known))
                if (probe["matches"]?.jsonPrimitive?.booleanOrNull == true) return mapOf("host_keys" to known)
                confirm(address, probe.text("fingerprint").orEmpty(), changed = known.isNotEmpty(), isSsh = true, ErrorKind.HOST_KEY)
                return mapOf("host_keys" to probe.text("key").orEmpty())
            }
            val address = form.ftps?.address ?: form.url?.takeIf { it.isHttps }?.hostAndPort() ?: return emptyMap()
            val probe = rc.run("syncpipit/probe-tls", objectOf("address" to address, "starttls" to if (form.ftps?.explicit == true) "ftp" else ""))
            if (probe["trusted"]?.jsonPrimitive?.booleanOrNull == true) return emptyMap()
            val fingerprint = probe.text("sha256").orEmpty()
            val pinned = previous?.get(SettingKey.TLS_PIN)
            if (fingerprint != pinned || !address.equals(previous?.get(SettingKey.TLS_HOST), ignoreCase = true)) {
                val shown = "SHA-256 " + fingerprint.uppercase().chunked(2).joinToString(":")
                // An account without a pin had a publicly valid certificate until now, unless it moved to another server.
                val changed = previous != null && (pinned != null || existing?.server == form.server)
                confirm(address, shown, changed, isSsh = false, ErrorKind.CERTIFICATE)
            }
            return mapOf(SettingKey.TLS_HOST to address, SettingKey.TLS_PIN to fingerprint)
        }

        private suspend fun confirm(server: String, fingerprint: String, changed: Boolean, isSsh: Boolean, refused: ErrorKind) {
            if (ask(ConnectStep.ConfirmIdentity(server, fingerprint, changed, isSsh)) != "yes") {
                throw SyncException(refused, "$server was not trusted")
            }
        }

        // endregion

        // region WebDAV, Nextcloud and ownCloud

        private suspend fun webDav(form: ConnectForm, password: String?, pin: String?): Map<String, String> {
            val url = checkNotNull(form.url)
            val client = ServerClient(pin)
            if (spec.auth != AuthKind.NEXTCLOUD_LOGIN) {
                val vendor = client.vendor(url, form.user, password.orEmpty())
                // Large uploads need the address with the user's id in it.
                val short = url.pathSegments.indexOf("webdav").takeIf { it > 0 && url.pathSegments[it - 1] == "remote.php" }
                if (vendor != "nextcloud" || short == null) return mapOf("vendor" to vendor)
                val base = ServerUrl.cloudBase(url)
                val files = ServerUrl.davFiles(base, client.userId(base, form.user, password.orEmpty())).newBuilder()
                url.pathSegments.drop(short + 1).filter { it.isNotEmpty() }.forEach(files::addPathSegment)
                return mapOf("vendor" to vendor, "url" to files.build().toString())
            }
            var base = ServerUrl.cloudBase(url)
            var login = form.user
            var secret = password.orEmpty()
            val result = LinkedHashMap<String, String>()
            if ((values[UiKey.LOGIN] ?: spec.fields.first { it.key == UiKey.LOGIN }.default) == "browser") {
                val flow = client.startLogin(base) ?: throw SyncException(ErrorKind.UNKNOWN, context.getString(R.string.engine_no_browser_login))
                steps.send(ConnectStep.OpenBrowser(flow.page))
                val credentials = client.awaitLogin(base, flow)
                steps.send(ConnectStep.Working)
                if (credentials.server.hostAndPort() == base.hostAndPort()) base = ServerUrl.cloudBase(credentials.server)
                login = credentials.user
                secret = credentials.password
                result["pass"] = secret
                user = login
            }
            val vendor = client.vendor(base).takeIf { it != "other" } ?: spec.id
            result["user"] = login
            result["vendor"] = vendor
            result["url"] = ServerUrl.davFiles(base, client.userId(base, login, secret)).toString()
            return result
        }

        // endregion

        // region rclone's setup questions

        private suspend fun setUp() {
            val oauth = spec.auth == AuthKind.OAUTH
            if (oauth) stopOAuth()
            var parameters = if (oauth) objectOf("config_auth_no_browser" to "true", "config_template" to OAuthPage.template(context)) else objectOf()
            var state = ""
            var result = ""
            while (true) {
                val opt = objectOf("nonInteractive" to true, "noOutput" to true, "noObscure" to true, "continue" to state.isNotEmpty(), "state" to state, "result" to result)
                val input = objectOf("name" to section, "parameters" to parameters, "opt" to opt)
                val reply = if (oauth) signingIn { rc.run("config/update", input) } else retryingCode(input)
                val option = reply["Option"] as? JsonObject
                val problem = reply.text("Error").orEmpty()
                if (problem.isNotEmpty() && option == null) throw ErrorClassifier.exception(problem)
                state = reply.text("State").orEmpty()
                if (state.isEmpty()) return
                result = if (option == null) reply.text("Result").orEmpty() else answerTo(option)
                if (!oauth) parameters = objectOf()
            }
        }

        /** Shows the sign-in page while [step], which waits for the browser, is running. */
        private suspend fun signingIn(step: suspend () -> JsonObject): JsonObject = coroutineScope {
            val watcher = launch {
                var shown: String? = null
                while (true) {
                    val url = rc.call("config/oauthstatus").text("authUrl")
                    if (!url.isNullOrEmpty() && url != shown) steps.send(ConnectStep.OpenBrowser(url))
                    if (shown != null && url.isNullOrEmpty()) steps.send(ConnectStep.Working)
                    shown = url?.ifEmpty { null }
                    delay(200)
                }
            }
            try {
                step()
            } catch (e: CancellationException) {
                withContext(NonCancellable) { stopOAuth() }
                throw e
            } finally {
                watcher.cancel()
            }
        }

        /** A mistyped code is asked for again; starting over would send the user another one. */
        private suspend fun retryingCode(input: JsonObject): JsonObject {
            var attempt = input
            repeat(2) {
                try {
                    return rc.run("config/update", attempt)
                } catch (e: SyncException) {
                    val opt = input.getValue("opt").jsonObject
                    val step = opt.text("state").orEmpty()
                    if (!step.startsWith("2fa") || step == "2fa_sms_select" || e.error.kind.transient) throw e
                    val code = ask(ConnectStep.NeedsCode(codeMessage(step)))
                    attempt = JsonObject(input + ("opt" to JsonObject(opt + ("result" to JsonPrimitive(code)))))
                }
            }
            return rc.run("config/update", attempt)
        }

        private fun codeMessage(name: String) = context.getString(
            when {
                "sms" in name -> R.string.engine_code_sms
                spec.id == "icloud" -> R.string.engine_code_apple
                else -> R.string.engine_code_needed
            },
        )

        private suspend fun answerTo(option: JsonObject): String {
            val name = option.text("Name").orEmpty()
            val site = values[UiKey.SITE].orEmpty().trim()
            return when (name) {
                "config_is_local", "config_refresh_token", "config_shared_client_id", "config_drive_ok" -> "true"
                "config_change_team_drive" -> (values[UiKey.SHARED_DRIVE] == "true").toString()
                "config_change_root", "config_non_standard" -> "false"
                "config_login_token" -> values[UiKey.LOGIN_TOKEN].orEmpty().trim()
                "config_type" -> when {
                    spec.id == "jottacloud" -> "standard"
                    spec.id == "onedrive" -> "onedrive"
                    site.isEmpty() -> "sharepoint"
                    site.startsWith("https://") -> "url"
                    else -> "search"
                }
                "config_site_url", "config_search_term" -> site
                "config_2fa", "config_2fa_sms" -> ask(ConnectStep.NeedsCode(codeMessage(name)))
                else -> choose(name, option)
            }
        }

        private suspend fun choose(name: String, option: JsonObject): String {
            val choices = (option["Examples"] as? JsonArray).orEmpty().map { it.jsonObject }.map {
                val value = it.text("Value").orEmpty()
                value to it.text("Help").orEmpty().ifEmpty { value }
            }
            if (choices.isEmpty()) return option.text("Default").orEmpty()
            choices.singleOrNull()?.let { return it.first }
            if (name == "config_driveid") {
                val before = existing?.let { section(Remotes.account(it.id))["drive_id"] }
                choices.find { it.first == before }?.let { return it.first }
                // Microsoft also lists internal libraries of a personal account.
                if (spec.id == "onedrive") choices.singleOrNull { it.second.startsWith("OneDrive (") }?.let { return it.first }
            }
            val title = when (name) {
                "config_driveid" -> R.string.engine_choose_library
                "config_site" -> R.string.engine_choose_site
                "config_team_drive" -> R.string.engine_choose_shared_drive
                "config_team_drive_id" -> R.string.engine_choose_team
                "config_workspace" -> R.string.engine_choose_workspace
                "config_2fa_phone" -> R.string.engine_choose_phone
                else -> R.string.engine_choose_other
            }
            return ask(ConnectStep.Choose(context.getString(title), choices))
        }

        // endregion

        /** Reads the root folder. MEGA and Proton only say now that they want a code. */
        private suspend fun validate(fs: String) {
            repeat(3) {
                try {
                    storage.list(fs, "", recursive = false, withHashes = false)
                    // Used up now; the service keeps a session instead.
                    rc.call("syncpipit/config-put", objectOf("name" to section, "remove" to listOf("2fa")))
                    return
                } catch (e: SyncException) {
                    if (!CODE_WANTED.containsMatchIn(e.error.detail)) throw e
                    putSection(section, mapOf("2fa" to ask(ConnectStep.NeedsCode(codeMessage(""))).trim()))
                }
            }
            throw SyncException(ErrorKind.SIGN_IN_EXPIRED, "The two-factor code was not accepted")
        }

        private suspend fun signedInAs(): String =
            optional { rc.run("syncpipit/user", objectOf("fs" to Remotes.fs(section))).text("user") }.orEmpty()
    }

    /** For details that are nice to have: an account is usable without them. */
    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (_: SyncException) {
        null
    }

    private fun readKeyFile(address: String): String = try {
        val stream = if (address.startsWith("content://")) context.contentResolver.openInputStream(address.toUri()) else File(address).inputStream()
        val text = CharArray(MAX_KEY_FILE) // the user may have picked any file, so never read all of it
        var length = 0
        (stream ?: throw IOException("no data")).reader().use {
            while (length < text.size) length += it.read(text, length, text.size - length).takeIf { n -> n > 0 } ?: break
        }
        String(text, 0, length).also { if ("PRIVATE KEY" !in it) throw SyncException(ErrorKind.UNKNOWN, "This file is not a private key") }
    } catch (e: IOException) {
        throw SyncException(ErrorKind.UNKNOWN, "The key file can't be read: ${e.message}", e)
    } catch (e: SecurityException) {
        throw SyncException(ErrorKind.UNKNOWN, "The key file can't be read: ${e.message}", e)
    }

    private suspend fun stopOAuth() {
        optional { rc.call("config/oauthstop") } // fails when nothing is running
    }

    private suspend fun section(name: String): Map<String, String> =
        rc.call("config/get", objectOf("name" to name)).mapValues { it.value.jsonPrimitive.content }

    private suspend fun reveal(section: Map<String, String>?, key: String): String? =
        section?.get(key)?.let { rc.call("syncpipit/reveal", objectOf("value" to it)).text("value") }

    private suspend fun putSection(name: String, values: Map<String, String>, secrets: Set<String> = emptySet(), replace: Boolean = false) {
        if (values.isEmpty() && !replace) return
        rc.call("syncpipit/config-put", objectOf("name" to name, "values" to values, "secrets" to secrets, "replace" to replace))
    }

    private suspend fun sections(): Map<String, JsonObject> = rc.call("config/dump").mapValues { it.value.jsonObject }

    private suspend fun deleteSections(names: Collection<String>) {
        if (names.isNotEmpty()) rc.call("syncpipit/config-delete", objectOf("names" to names.toList()))
    }

    private suspend fun deleteUnfinished() = deleteSections(sections().keys.filter { it.startsWith(TEMPORARY) })

    override suspend fun formValues(account: Account): Map<String, String> =
        ConnectForm.describe(provider(account.providerId), section(Remotes.account(account.id)))

    override suspend fun disconnect(account: Account) {
        val name = Remotes.account(account.id)
        val pairs = sections().filter { (key, value) -> key.startsWith("pair_") && value.text("remote").orEmpty().startsWith("$name:") }.keys
        deleteSections(pairs + name)
        storage.forget(account.id)
    }

    override suspend fun setPairPassword(pairId: String, account: Account, remoteRoot: String, password: String?, encryptNames: Boolean) {
        val name = Remotes.pair(pairId)
        if (password == null) return deleteSections(listOf(name))
        val options = mapOf(
            "type" to "crypt",
            // Only a record of where the pair belongs: RcloneStorage passes the current folder with every call.
            "remote" to Remotes.fs(Remotes.account(account.id), Remotes.join(storage.settings(account.id).root, remoteRoot.trim('/'))),
            "password" to password,
            "filename_encryption" to if (encryptNames) "standard" else "off",
            "directory_name_encryption" to encryptNames.toString(),
        )
        putSection(name, options, setOf("password"), replace = true)
    }

    /**
     * All sign-ins as JSON. rclone's obscured passwords are no protection, so the caller must encrypt the result
     * (the backup does, with the user's password) and must never log it.
     */
    override suspend fun exportConfig(): String = JsonObject(sections().filterKeys(::isOurs)).toString()

    override suspend fun importConfig(json: String) {
        val sections = try {
            Json.parseToJsonElement(json).jsonObject.mapValues { (_, section) -> section.jsonObject.mapValues { it.value.jsonPrimitive.content } }
        } catch (e: IllegalArgumentException) {
            throw SyncException(ErrorKind.UNKNOWN, "The backup holds no readable sign-ins", e)
        }
        val backends = ProviderCatalog.all.map { it.backend }.toSet() + "crypt"
        for ((name, values) in sections) {
            // The file could come from anywhere, and some options of rclone start programs.
            if (!isOurs(name) || values["type"] !in backends || values.keys.any(::isUnsafe)) {
                throw SyncException(ErrorKind.UNKNOWN, "The backup holds settings this app never writes")
            }
        }
        for ((name, values) in sections) putSection(name, values, replace = true)
        sections.keys.filter { it.startsWith("acc_") }.forEach { storage.forget(it.removePrefix("acc_")) }
    }

    private fun isOurs(name: String) = SECTION_NAME.matches(name)

    /** Options that run a program or read a file on this device, or change more than their own account. */
    private fun isUnsafe(key: String) =
        key == "ssh" || key == "bearer_token_command" || key.endsWith("_file") || key.startsWith("global.") ||
            (key.startsWith("override.") && key != "override.use_server_modtime")

    private companion object {
        const val TEMPORARY = "tmp_"
        const val MAX_KEY_FILE = 64 * 1024
        val SECTION_NAME = Regex("(acc|pair)_[A-Za-z0-9_-]+")

        /** Not carried over when an account signs in again. */
        val RENEWED = setOf("token", "client_id", "client_secret")
        val CODE_WANTED = Regex("multi-factor authentication required|requires a 2fa code", RegexOption.IGNORE_CASE)
    }
}
