package com.riyadm.syncpipit.ui.accounts

import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.FieldKind
import com.riyadm.syncpipit.core.model.ProviderField
import com.riyadm.syncpipit.core.model.ProviderSpec

enum class FieldProblem { REQUIRED, BAD_PORT, BAD_HOST, BAD_URL, UNENCRYPTED }

/** Rules of a connection form, free of UI so that they can be tested. */
object ProviderForm {
    /** The switch that allows plain http. */
    const val INSECURE = "ui.insecure"
    private val signInKeys = setOf(INSECURE, "ui.login", "ui.auth", "ui.encrypt", "ui.ftp_tls", "2fa")
    private val userKeys = setOf("user", "username", "email", "apple_id")

    fun defaults(spec: ProviderSpec): Map<String, String> = spec.fields.associate { it.key to it.default }

    /** Fills in what is known about an account that is being reconnected. */
    fun prefill(spec: ProviderSpec, account: Account): Map<String, String> = buildMap {
        for (field in spec.fields) {
            val known = when {
                field.kind == FieldKind.HOST || field.kind == FieldKind.URL -> account.server
                field.key in userKeys -> account.userLabel
                else -> ""
            }
            if (known.isNotEmpty() && problem(field, known) == null) put(field.key, known)
        }
    }

    /**
     * Whether a reconnected account may now show other files than before. In doubt the answer is yes: that only costs a new
     * comparison, while an old one applied to another place could delete files.
     */
    fun leadsElsewhere(spec: ProviderSpec, before: Account, after: Account, stored: Map<String, String>, values: Map<String, String>): Boolean {
        if (!before.server.equals(after.server, ignoreCase = true) || before.userLabel != after.userLabel) return true
        // Everything but how to sign in and the port can decide which files are there.
        val fields = visible(spec, values).filter { !it.kind.isSecret && it.kind != FieldKind.PORT && it.key !in signInKeys }
        return fields.any { field -> values[field.key].orEmpty().trim() != (stored[field.key] ?: if (stored.isEmpty()) return true else field.default) }
    }

    /** A field whose condition refers to a hidden field is hidden too. */
    fun visible(spec: ProviderSpec, values: Map<String, String>): List<ProviderField> {
        val shown = mutableListOf<ProviderField>()
        for (field in spec.fields) {
            val condition = field.visibleWhen
            if (condition == null) {
                shown += field
                continue
            }
            val (key, accepted) = condition
            val known = spec.fields.any { it.key == key }
            if ((!known || shown.any { it.key == key }) && values[key].orEmpty() in accepted) shown += field
        }
        return shown
    }

    /** When [reconnecting], the engine keeps the stored password if none is entered. */
    fun problems(spec: ProviderSpec, values: Map<String, String>, reconnecting: Boolean = false): Map<String, FieldProblem> {
        val fields = visible(spec, values)
        val httpBlocked = fields.any { it.key == INSECURE } && values[INSECURE] != "true"
        return fields.mapNotNull { field ->
            val value = values[field.key].orEmpty()
            val problem = when {
                reconnecting && field.kind.isSecret && value.isEmpty() -> null
                field.kind == FieldKind.URL && httpBlocked && isUnencrypted(value) -> FieldProblem.UNENCRYPTED
                else -> problem(field, value)
            }
            problem?.let { field.key to it }
        }.toMap()
    }

    fun problem(field: ProviderField, value: String): FieldProblem? {
        val text = if (field.kind.isSecret) value else value.trim()
        if (text.isEmpty()) return FieldProblem.REQUIRED.takeIf { field.required }
        return when (field.kind) {
            FieldKind.PORT -> FieldProblem.BAD_PORT.takeUnless { text.toIntOrNull() in 1..65535 }
            FieldKind.HOST -> FieldProblem.BAD_HOST.takeIf { text.any(Char::isWhitespace) || "://" in text || '/' in text || '\\' in text }
            FieldKind.URL -> FieldProblem.BAD_URL.takeIf { hostOf(withScheme(text)) == null }
            else -> null
        }
    }

    /** What the engine gets: visible fields only, trimmed, addresses with a scheme, blanks left out. */
    fun result(spec: ProviderSpec, values: Map<String, String>): Map<String, String> =
        visible(spec, values).mapNotNull { field ->
            val raw = values[field.key].orEmpty()
            val value = when {
                field.kind.isSecret -> raw
                field.kind == FieldKind.URL -> raw.trim().let { if (it.isEmpty()) it else withScheme(it) }
                else -> raw.trim()
            }
            if (value.isEmpty()) null else field.key to value
        }.toMap()

    /** People type "cloud.example.org"; encrypted is the safe guess. */
    fun withScheme(address: String): String = if ("://" in address) address else "https://$address"

    fun isUnencrypted(address: String): Boolean = address.trim().startsWith("http://", ignoreCase = true)

    /** Whether the server the user typed is on the local network, which Android 17 guards with a permission. */
    fun isLocal(spec: ProviderSpec, values: Map<String, String>): Boolean {
        val typed = visible(spec, values).filter { it.kind == FieldKind.HOST || it.kind == FieldKind.URL }.map { values[it.key].orEmpty().trim() }
        val hosts = typed.map { if ("://" in it) hostOf(it) ?: it else it.substringBefore('/').let { h -> if (h.count { c -> c == ':' } == 1) h.substringBefore(':') else h } }
        return hosts.any(::isLocalHost) || spec.isLan && hosts.none { '.' in it }
    }

    fun isLocalHost(host: String): Boolean {
        val name = host.trim('[', ']').lowercase()
        if (name.isEmpty()) return false
        if (name.endsWith(".local") || name.endsWith(".lan") || name.endsWith(".home.arpa") || name.endsWith(".internal")) return true
        if (':' in name) return name.startsWith("fe80") || name.startsWith("fc") || name.startsWith("fd")
        val parts = name.split('.').map { it.toIntOrNull() }
        if (parts.size == 4 && parts.all { it in 0..255 }) {
            val (a, b) = parts
            return a == 10 || a == 172 && b in 16..31 || a == 192 && b == 168 || a == 169 && b == 254 || a == 100 && b in 64..127
        }
        return '.' !in name && name != "localhost"
    }

    private fun hostOf(url: String): String? = try {
        val uri = java.net.URI(url)
        uri.host?.takeIf { it.isNotEmpty() && uri.scheme.lowercase() in setOf("http", "https") }
    } catch (_: java.net.URISyntaxException) {
        null
    }
}

/** "Google Drive", then with the login, then with a number: two accounts of the same service must be told apart. */
fun accountName(account: Account, taken: List<String>): String {
    if (account.name !in taken) return account.name
    val base = if (account.userLabel.isBlank()) account.name else "${account.name} (${account.userLabel})"
    if (base !in taken) return base
    return generateSequence(2) { it + 1 }.map { "$base $it" }.first { it !in taken }
}

/** Never trimmed, never kept in the saved screen state. */
val FieldKind.isSecret: Boolean get() = this == FieldKind.PASSWORD || this == FieldKind.MULTILINE_SECRET || this == FieldKind.FILE

/** "00-1a-2B-3c-4d-5e", "001A2B3C4D5E" -> "00:1A:2B:3C:4D:5E", or null. */
fun normalizeMac(text: String): String? {
    val trimmed = text.trim()
    val digits = trimmed.filter { it !in ":-. " }
    if (digits.length != 12 || digits.any { it !in '0'..'9' && it.lowercaseChar() !in 'a'..'f' }) return null
    return digits.uppercase().chunked(2).joinToString(":")
}

fun isIpv4(text: String): Boolean {
    val parts = text.trim().split('.')
    return parts.size == 4 && parts.all { part -> part.length in 1..3 && part.all(Char::isDigit) && part.toInt() <= 255 }
}
