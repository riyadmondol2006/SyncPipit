package com.riyadm.syncpipit.sync

import com.riyadm.syncpipit.core.contract.ActivityRepository
import com.riyadm.syncpipit.core.contract.DeviceConditions
import com.riyadm.syncpipit.core.contract.EventFilter
import com.riyadm.syncpipit.core.contract.RemoteStorage
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.AutomationSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant

/** Collects what is needed to understand a problem into one text file the user can read before sharing it. */
internal class LogExporter(private val storeDir: File, private val outDir: File, private val header: () -> String, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()
    private val current get() = File(storeDir, "engine.log")
    private val previous get() = File(storeDir, "engine.1.log")

    /** Saves the engine's own lines, which otherwise live only in memory. */
    suspend fun collect(remote: RemoteStorage) = withContext(Dispatchers.IO) {
        lock.withLock {
            val lines = try {
                remote.drainLog()
            } catch (_: SyncException) {
                return@withLock
            }
            if (lines.isEmpty()) return@withLock
            storeDir.mkdirs()
            if (current.length() > MAX_BYTES) {
                previous.delete()
                current.renameTo(previous)
            }
            // Secrets are removed before the lines reach the disk, not only on export.
            current.appendText(lines.joinToString("\n", postfix = "\n") { Redactor.secrets(it) })
        }
    }

    suspend fun export(
        redactPaths: Boolean, settings: AppSettings, pairs: List<FolderPair>, accounts: List<Account>, conditions: DeviceConditions, activity: ActivityRepository, remote: RemoteStorage,
    ): File = withContext(Dispatchers.IO) {
        collect(remote)
        val runs = activity.runs(null, 100).first()
        val events = activity.events(EventFilter(), 3_000).first()
        val redactor = Redactor(redactPaths, pairs, accounts)
        outDir.mkdirs()
        outDir.listFiles()?.forEach { it.delete() }
        val file = File(outDir, "syncpipit-log-${Instant.ofEpochMilli(now()).toString().take(19).replace(':', '-')}.txt")
        file.bufferedWriter().use { out ->
            fun line(text: String = "") { out.write(Redactor.secrets(text)); out.newLine() }
            line("SyncPipit log, ${Instant.ofEpochMilli(now())}")
            line(header())
            line("Conditions: ${conditions.copy(ssid = conditions.ssid?.let { "(known)" })}")
            val quiet = settings.syncOptions.copy(allowedSsids = emptyList(), blockedSsids = emptyList())
            val patterns = settings.excludePatterns.filter { !redactPaths || it in AppSettings.DEFAULT_EXCLUDES }
            line("Settings: ${settings.copy(excludePatterns = patterns, automation = AutomationSettings(settings.automation.enabled), oauthClientIds = settings.oauthClientIds.mapValues { "(set)" }, syncOptions = quiet)}")
            line()
            line("== Accounts")
            accounts.forEach { line("${redactor.account(it.id)}: ${it.providerId}, ${it.status}, smart=${it.smartChangeDetection}, wake=${it.wakeOnLan != null}") }
            line()
            line("== Folder pairs")
            pairs.forEach { p ->
                line(
                    "${redactor.pair(p.id)}: ${p.method} ${redactor.path(p.localRoot)} <-> ${redactor.account(p.accountId)}:${redactor.path(p.remoteRoot)} enabled=${p.enabled} instant=${p.instantUpload} " +
                        "encrypted=${p.encryption != null} reviewed=${p.reviewed} hold=${p.hold} schedule=${p.schedule} policy=${p.conflictPolicy}",
                )
            }
            line()
            line("== Runs, newest first")
            runs.forEach { r ->
                line(
                    "${Instant.ofEpochMilli(r.startedAt)} #${r.id} ${redactor.pair(r.pairId)} ${r.trigger} ${r.result} up=${r.uploaded} down=${r.downloaded} del=${r.deletedLocal}/${r.deletedRemote} " +
                        "failed=${r.failed} skipped=${r.skipped} conflicts=${r.conflicts} ${r.error?.let { "${it.kind} ${redactor.text(it.detail)}" }.orEmpty()}",
                )
            }
            line()
            line("== Events, newest first")
            events.forEach { e ->
                line("${Instant.ofEpochMilli(e.time)} #${e.runId} ${e.type} ${redactor.path(e.path)} ${e.size} ${e.skip ?: ""} ${e.error?.let { "${it.kind} ${redactor.text(it.detail, e.path)}" }.orEmpty()}")
            }
            line()
            line("== Engine")
            lock.withLock { listOf(previous, current).filter { it.exists() }.forEach { log -> log.forEachLine { line(redactor.text(it)) } } }
        }
        file
    }

    private companion object {
        const val MAX_BYTES = 2_000_000L
    }
}

/** Removes secrets always, and names of files, folders, accounts and servers on request. */
internal class Redactor(private val hidePaths: Boolean, pairs: List<FolderPair>, accounts: List<Account>) {
    private val pairNames = pairs.withIndex().associate { (i, p) -> p.id to if (hidePaths) "pair ${i + 1}" else p.name }
    private val accountNames = accounts.withIndex().associate { (i, a) -> a.id to if (hidePaths) "account ${i + 1}" else a.name }
    private val names = (accounts.flatMap { listOf(it.server, it.userLabel, it.name) } + pairs.flatMap { listOf(it.localRoot, it.remoteRoot, it.name) })
        .filter { it.length > 2 }.sortedByDescending { it.length }

    fun pair(id: String) = pairNames[id] ?: "deleted pair"
    fun account(id: String) = accountNames[id] ?: "deleted account"

    /** Every folder and file name becomes a short code. Equal names get equal codes, so the log can still be followed. */
    fun path(path: String): String {
        if (!hidePaths || path.isEmpty()) return path
        return path.split('/').joinToString("/") { name ->
            if (name.isEmpty()) return@joinToString ""
            val dot = name.lastIndexOf('.')
            val type = if (dot > 0 && name.length - dot <= 6) name.substring(dot) else ""
            "x" + (name.hashCode().toLong() and 0xffffffffL).toString(16) + type
        }
    }

    /** Free text: whatever could be a name is cut out, because it cannot be told apart reliably. [about] is the file it is about, if known. */
    fun text(text: String, about: String = ""): String {
        if (!hidePaths) return text
        var result = if (about.isEmpty()) text else text.replace(about, "[path]")
        names.forEach { result = result.replace(it, "[name]") }
        result = QUOTED.replace(result, "\"[name]\"")
        // The engine writes "level: file name: message", and file names may contain spaces.
        result = SUBJECT.replace(result) { "${it.groupValues[1]}[path]: " }
        result = ABSOLUTE.replace(result, "[path]")
        return ADDRESS.replace(WITH_SLASH.replace(result, "[path]"), "[address]")
    }

    companion object {
        private val QUOTED = Regex("\"[^\"]*\"")

        /** After the time that [RemoteStorage.drainLog] puts in front and the engine's own: "2026/12/31 10:00:00 ERROR : a b.txt: Failed to copy". */
        private val SUBJECT = Regex("^((?:\\S+ ){0,5}(?:DEBUG|INFO|NOTICE|WARNING|ERROR|CRITICAL|ALERT|EMERGENCY)\\s*: )(?:[^:]|:(?! ))*: ")

        /** Up to the message that follows, as in "open /storage/emulated/0/a b.txt: permission denied". */
        private val ABSOLUTE = Regex("(?<![^\\s'(])/.*?(?=: |$)")
        private val WITH_SLASH = Regex("\\S*/\\S*")
        private val ADDRESS = Regex("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+|\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b")

        private const val REMOVED = "[removed]"
        private val USER_INFO = Regex("(?<=://)[^/\\s@]+@")
        private val BEARER = Regex("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]{8,}")
        private val VALUE = Regex(
            "(?i)([\"']?[\\w.-]*(?:pass(?:word|wd)?|secret|token|authorization|api[_-]?key|access[_-]?key|private[_-]?key|credential|cookie|signature)[\\w.-]*[\"']?\\s*[:=]\\s*)" +
                "(\"(?:[^\"\\\\]|\\\\.)*\"|'[^']*'|[^\\s,;&}\\])]+)",
        )

        fun secrets(text: String): String {
            val plain = BEARER.replace(USER_INFO.replace(text, "$REMOVED@")) { "${it.groupValues[1]} $REMOVED" }
            return VALUE.replace(plain) { if (it.groupValues[2].lowercase() in listOf("true", "false", "null")) it.value else it.groupValues[1] + REMOVED }
        }
    }
}
