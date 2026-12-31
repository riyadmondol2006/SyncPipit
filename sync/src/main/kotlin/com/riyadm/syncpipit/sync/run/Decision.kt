package com.riyadm.syncpipit.sync.run

import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.contract.RemoteStorage
import com.riyadm.syncpipit.core.contract.RemoteTraits
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.plan.BaseEntry
import com.riyadm.syncpipit.core.plan.Entry
import com.riyadm.syncpipit.core.plan.NeedsCompare
import com.riyadm.syncpipit.core.plan.PlanRequest
import com.riyadm.syncpipit.core.plan.SyncPlan
import com.riyadm.syncpipit.core.plan.SyncPlanner
import com.riyadm.syncpipit.sync.fs.LocalFs
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** Runs the planner on one pair of listings and answers its questions about files that may be the same. */
internal class Decision(
    private val pair: FolderPair,
    private val settings: AppSettings,
    private val onMobile: Boolean,
    local: List<Entry>,
    private val remoteEntries: List<Entry>,
    private val base: Map<String, BaseEntry>,
    private val traits: RemoteTraits,
    private val fs: LocalFs,
    private val remote: RemoteStorage,
    private val root: RemoteRoot,
    private val now: Long,
    private val zone: ZoneId,
    private val deviceName: String,
    private val captureTimes: Map<String, Long>,
) {
    private var localEntries = local
    private val compared = ConcurrentHashMap<String, Boolean>()

    /** Plans without asking the service anything; the result may still have questions. */
    fun quick(attended: Boolean = false): SyncPlan = SyncPlanner.plan(
        PlanRequest(pair, localEntries, remoteEntries, base, traits, settings, onMobile, now, compared, attended, deviceName, captureTimes, zone),
    )

    suspend fun plan(attended: Boolean): SyncPlan {
        val first = quick(attended)
        if (first.compare.isEmpty()) return first
        val unreadable = ConcurrentHashMap.newKeySet<String>()
        inParallel(first.compare, COMPARE_WIDTH) { question ->
            try {
                compared[question.path] = same(question)
            } catch (e: SyncException) {
                val onlyThis = e.error.kind == ErrorKind.FILE_CHANGED
                if (e.error.kind.stopsRun || e.error.kind.transient && !onlyThis) throw e
                // Neither "same" nor "different" would be true, and "different" could create a second copy.
                unreadable += question.path
            }
        }
        if (unreadable.isNotEmpty()) {
            localEntries = localEntries.map { if (it.path in unreadable) it.copy(blocked = SkipReason.UNREADABLE) else it }
        }
        return quick(attended)
    }

    private suspend fun same(q: NeedsCompare): Boolean =
        fs.reading(q.local.path) { remote.sameContent(root, q.remote.path, it) } ?: run {
            val precision = traits.timePrecisionMs
            precision != null && q.local.size == q.remote.size && q.local.time > 0 && q.remote.time > 0 &&
                abs(q.local.time - q.remote.time) <= maxOf(precision, SyncPlanner.LOCAL_TIME_TOLERANCE_MS)
        }

    private companion object {
        const val COMPARE_WIDTH = 4
    }
}
