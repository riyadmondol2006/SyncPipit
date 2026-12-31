package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Turns the engine's error texts into kinds the app can act on. */
internal object ErrorClassifier {
    /** [input] is the failed request: its secrets are cut out of the text, should the engine have quoted them. */
    fun exception(text: String, input: JsonObject? = null): SyncException {
        val clean = Scrubber.scrub(text, input?.let(::secretsIn).orEmpty())
        return SyncException(classify(clean), clean.take(MAX_DETAIL))
    }

    fun classify(text: String): ErrorKind {
        // Quoted addresses and paths could contain anything, for example a file called "403 forbidden.txt".
        val message = QUOTED_PATH.replace(text, "").lowercase()
        return RULES.firstOrNull { (pattern, _) -> pattern.containsMatchIn(message) }?.second ?: ErrorKind.UNKNOWN
    }

    private const val MAX_DETAIL = 600
    private val QUOTED_PATH = Regex("\"[^\"{}]*/[^\"{}]*\"")

    private fun status(code: String) = """\b(http error|error|status|statuscode|status code|code)\b[:= ]*"?($code)\b|^($code)\b|: ($code) [a-z]"""

    /** The first match wins, so the specific texts come before the general ones. */
    private val RULES: List<Pair<Regex, ErrorKind>> = listOf(
        "context canceled|authentication was cancelled" to ErrorKind.CANCELLED,
        "remote server: access_denied|could be decrypted|config file \\(\"pair_" to ErrorKind.ACCESS_DENIED, // refused in the browser; wrong or no pair password
        "looking for beginning of value|unexpected end of json" to ErrorKind.SERVER_ERROR, // a web page instead of data
        "changed during the transfer|another file appeared|source file is being updated|removed while it was being listed|local file: object not found" to ErrorKind.FILE_CHANGED,
        "host key mismatch|no key is pinned|knownhosts:|common algorithm for host key" to ErrorKind.HOST_KEY,
        "failed to parse private key|decryption password incorrect" to ErrorKind.SIGN_IN_EXPIRED, // may mention x509 as well
        "x509|certpath|trust anchor|sslhandshake|sslpeerunverified|failed to verify certificate|does not offer tls|first record does not look like a tls|tls: (handshake|protocol|internal|unsupported|no )|server gave http response to https" to ErrorKind.CERTIFICATE,
        "does not encrypt" to ErrorKind.NOT_ENCRYPTED,
        "corrupted on transfer|verification failed|(hashes|sizes) differ|content_hash_mismatch|bad digest|baddigest" to ErrorKind.VERIFY_FAILED,

        // Google says "quota exceeded" both for a full drive and for too many requests.
        "ratelimitexceeded|rate.?limit|too.?many.?(requests|write|connections|concurrent)|quota metric|dailylimitexceeded|throttl|slow ?down|activitylimitreached|sharingratelimit|${status("429")}|\\b421\\b" to ErrorKind.RATE_LIMITED,
        "storage.?quota|over quota|not enough quota|quota (exceeded|limit)|quotalimitreached|insufficient.?(storage|space|disk)|insufficient_space|storage.?(limit|cap).?exceeded|cap_exceeded|not enough (space|storage)|disk was full|exceeded storage allocation|quotaexhausted|filelimitexceeded|${status("507")}" to ErrorKind.QUOTA_FULL,
        "no space left on device|enospc" to ErrorKind.DEVICE_FULL,

        "invalid_grant|couldn't fetch token|empty token|token (has |is )?expired|expired_?(access|auth)_?token|invalid_?(access|auth)_?token|invalid_client|unauthorized_client|invalidauthenticationtoken|refresh token|" +
            "unable to authenticate|logon is invalid|password has expired|automatically locked|login (incorrect|failed|authentication failed)|not logged in|\\b530\\b|" +
            "couldn't login|user session|multi-factor|2fa code|didn't find section in config file|invalidaccesskeyid|signaturedoesnotmatch|bad_auth_token|(incorrect|wrong|invalid) (username|user name|password|credentials|email)|" +
            "unauthorized|unauthenticated|${status("401")}" to ErrorKind.SIGN_IN_EXPIRED,

        "file.?(is )?too.?(large|big)|entity ?too ?large|maximum (allowed )?(file )?size|too_large|${status("413")}" to ErrorKind.FILE_TOO_LARGE,
        "name(s)? (is |are )?too long|keytoolong|object name is invalid|invalid.?(file)?.?name|name_?invalid|malformed_path|disallowed_name|illegal character" to ErrorKind.INVALID_NAME,
        "read-only file system|(open|mkdir|rename|remove|create|chtimes|write) /(storage|sdcard)/\\S.*(permission denied|operation not permitted|no such file)" to ErrorKind.LOCAL_NOT_WRITABLE,

        "(directory|object|bucket|drive|item|share|network name|path)( name)?.? ?(was |is )?(not found|doesn't exist|does not exist)|network name not found|share name cannot be found|nosuchbucket|nosuchkey|not_found|itemnotfound|no such file or directory|is a file not a directory|${status("404")}" to ErrorKind.REMOTE_FOLDER_MISSING,
        "bad password\\?|access.?denied|access violation|forbidden|permission.?denied|insufficient.*(permission|scope|privilege)|not authorized|user blocked|${status("403")}" to ErrorKind.ACCESS_DENIED,

        "no such host|unable to resolve host|unknownhost|no address associated|name or service not known|name resolution|server misbehaving|no route to host|host is unreachable|host is down" to ErrorKind.HOST_NOT_FOUND,
        "network is (unreachable|down)|connect: (operation not permitted|permission denied)|dial .*operation not permitted" to ErrorKind.NO_NETWORK,
        // Nobody listens there: switched off, or the wrong port.
        "timeout|timed out|deadline exceeded|not respond|connection refused|actively refused|failed to connect to" to ErrorKind.TIMEOUT,
        "connection (reset|error|closed|lost)|broken pipe|\\beof\\b|temporarily|try again|bad gateway|service unavailable|internal (server )?error|bad response|${status("5\\d\\d")}" to ErrorKind.SERVER_ERROR,
    ).map { (pattern, kind) -> Regex(pattern) to kind }

    private val PLAIN = setOf("true", "false")
    private val SECRET_KEY = Regex("pass|secret|token|key|mnemonic|2fa|cookie|result", RegexOption.IGNORE_CASE)

    private fun secretsIn(element: JsonElement, secret: Boolean = false): List<String> = when (element) {
        is JsonObject -> element.flatMap { (key, value) -> secretsIn(value, SECRET_KEY.containsMatchIn(key)) }
        is JsonArray -> element.flatMap { secretsIn(it, secret) }
        is JsonPrimitive -> if (secret && element.isString && element.content !in PLAIN) listOf(element.content) else emptyList()
    }
}

/** Removes sign-in data from texts that end up in logs or on screen. */
internal object Scrubber {
    private val PATTERNS = listOf(
        Regex("""(://[^/\s:@"]*):[^/\s@"]+@""") to "$1:***@",
        Regex("""(?i)("?[\w-]*(?:access_token|refresh_token|id_token|client_secret|password|passwd|secret|signature|sig)"?\s*[:=]\s*"?)[^\s"&,}]+""") to "$1***",
        Regex("""(?i)([?&](?:state|code|token|key)=)[^\s"&]+""") to "$1***",
        Regex("""(?i)\b(bearer|basic)\s+[\w.~+/=-]{8,}""") to "$1 ***",
    )

    fun scrub(text: String, secrets: List<String> = emptyList()): String {
        val known = secrets.filter { it.length >= 4 }.sortedByDescending { it.length }.fold(text) { result, secret -> result.replace(secret, "***") }
        return PATTERNS.fold(known) { result, (pattern, replacement) -> pattern.replace(result, replacement) }
    }
}
