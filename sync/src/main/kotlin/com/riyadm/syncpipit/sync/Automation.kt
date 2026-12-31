package com.riyadm.syncpipit.sync

import com.riyadm.syncpipit.core.contract.PairRepository
import com.riyadm.syncpipit.core.contract.SettingsRepository
import com.riyadm.syncpipit.core.contract.SyncController
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.Trigger
import java.security.MessageDigest

internal data class AutomationCommand(val action: String, val secret: String, val folderPairs: String)

/** Commands other apps send through [AutomationReceiver]. Nothing happens unless the user turned this on and set a secret. */
internal class Automation(private val settings: SettingsRepository, private val pairs: PairRepository, private val sync: SyncController) {

    /** Returns a line for the sender's log. It does not say why a command was refused, so a secret cannot be probed for. */
    suspend fun handle(command: AutomationCommand): String {
        val current = settings.current()
        val automation = current.automation
        if (!automation.enabled || automation.secret.isEmpty() || !sameSecret(automation.secret, command.secret)) return "refused"
        val patterns = command.folderPairs.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val named = if (patterns.isEmpty()) emptyList() else {
            val globs = patterns.map(::glob)
            pairs.all().filter { pair -> globs.any { it.matches(pair.name) } }
        }
        if (patterns.isNotEmpty() && named.isEmpty()) return "no folder pair with this name"
        when (command.action) {
            SYNC_NOW -> sync.syncNow(named.map { it.id }, Trigger.AUTOMATION)
            CANCEL_SYNC -> sync.cancel()
            ENABLE_AUTOSYNC, DISABLE_AUTOSYNC -> {
                val on = command.action == ENABLE_AUTOSYNC
                if (patterns.isEmpty()) settings.update { it.copy(autosync = on) }
                else change(named) { it.copy(options = (it.options ?: current.syncOptions).copy(autosync = on)) }
                sync.reschedule()
            }
            ENABLE_PAIR, DISABLE_PAIR -> {
                if (patterns.isEmpty()) return "folderPairs is required"
                change(named) { it.copy(enabled = command.action == ENABLE_PAIR) }
                sync.reschedule()
            }
            else -> return "unknown action"
        }
        return "ok"
    }

    private suspend fun change(named: List<FolderPair>, edit: (FolderPair) -> FolderPair) = named.forEach { pairs.update(it.id, edit) }

    private fun sameSecret(expected: String, given: String) = MessageDigest.isEqual(digest(expected), digest(given))

    /** Hashing first gives both sides the same length, so the comparison time says nothing about the secret. */
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())

    companion object {
        const val SYNC_NOW = "syncNow"
        const val CANCEL_SYNC = "cancelSync"
        const val ENABLE_AUTOSYNC = "enableAutosync"
        const val DISABLE_AUTOSYNC = "disableAutosync"
        const val ENABLE_PAIR = "enableFolderPair"
        const val DISABLE_PAIR = "disableFolderPair"

        /** `*` any run of characters, `?` exactly one; upper and lower case are the same. */
        fun glob(pattern: String) = Regex(
            pattern.map { if (it == '*') ".*" else if (it == '?') "." else Regex.escape(it.toString()) }.joinToString(""),
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
    }
}
