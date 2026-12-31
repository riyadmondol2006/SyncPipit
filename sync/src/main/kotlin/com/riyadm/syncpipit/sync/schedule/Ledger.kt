package com.riyadm.syncpipit.sync.schedule

import android.content.SharedPreferences
import com.riyadm.syncpipit.core.model.Schedule
import com.riyadm.syncpipit.core.model.Trigger
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A run that should happen as soon as [notBefore] has passed and nothing blocks it. */
@Serializable
internal data class Waiting(
    val trigger: Trigger,
    val notBefore: Long,
    /** How many times this has been tried already. */
    val attempt: Int = 0,
    /** The user asked for it, so conditions for automatic sync do not apply. */
    val requested: Boolean = false,
)

@Serializable
internal data class PairLedger(
    /** End of the last full run, whatever its result. */
    val lastRun: Long? = null,
    val schedule: Schedule? = null,
    /** When [schedule] was first seen; earlier times of day do not count as missed. */
    val scheduleSince: Long = 0,
    val waiting: Waiting? = null,
    /** The user has been told that it is overdue and cannot run. */
    val missNoted: Boolean = false,
    val staleNotified: Long = 0,
)

@Serializable
internal data class LedgerState(
    val pairs: Map<String, PairLedger> = emptyMap(),
    /** The run in progress. Still set after a restart if the process was killed. */
    val active: String? = null,
    val activeRun: Waiting? = null,
    val lastUpkeep: Long = 0,
)

/** The scheduler's memory. It survives the process, so a killed app neither forgets a retry nor repeats a finished run. */
internal class Ledger(private val load: () -> String?, private val save: (String) -> Unit) {
    constructor(prefs: SharedPreferences) : this({ prefs.getString(KEY, null) }, { prefs.edit().putString(KEY, it).apply() })

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    var state: LedgerState = try {
        load()?.let { json.decodeFromString<LedgerState>(it) } ?: LedgerState()
    } catch (_: SerializationException) {
        LedgerState() // at worst a sync runs earlier than planned
    } catch (_: IllegalArgumentException) {
        LedgerState()
    }
        private set

    fun pair(id: String) = state.pairs[id] ?: PairLedger()

    @Synchronized
    fun change(edit: (LedgerState) -> LedgerState) {
        val next = edit(state)
        if (next == state) return
        state = next
        save(json.encodeToString(next))
    }

    fun changePair(id: String, edit: (PairLedger) -> PairLedger) = change { it.copy(pairs = it.pairs + (id to edit(it.pairs[id] ?: PairLedger()))) }

    private companion object {
        const val KEY = "ledger"
    }
}
