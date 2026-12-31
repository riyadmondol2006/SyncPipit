package com.riyadm.syncpipit.core.plan

import com.riyadm.syncpipit.core.contract.RemoteTraits
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.ConflictPolicy
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncMethod
import com.riyadm.syncpipit.core.util.DateFolders
import com.riyadm.syncpipit.core.util.RelPath
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

class PlanRequest(
    val pair: FolderPair,
    /** Complete listings. A listing that failed must never get here. */
    val local: List<Entry>,
    val remote: List<Entry>,
    val base: Map<String, BaseEntry>,
    val traits: RemoteTraits,
    val settings: AppSettings,
    val onMobile: Boolean,
    val now: Long,
    /** Answers to an earlier plan's [SyncPlan.compare]: true = same content. */
    val compared: Map<String, Boolean> = emptyMap(),
    /** The user approved deletes for this run, so nothing is withheld. */
    val attended: Boolean = false,
    val deviceName: String = "device",
    /** When photos were taken, for date folders. */
    val captureTimes: Map<String, Long> = emptyMap(),
    val zone: ZoneId = ZoneId.systemDefault(),
)

/** Compares both sides with the last known state and decides every step of a run. Pure: no I/O, no clock. */
object SyncPlanner {
    /** FAT cards store times in 2-second steps. */
    const val LOCAL_TIME_TOLERANCE_MS = 2_000L

    /** How long a file must have been left alone before a "then delete" method removes it. */
    const val QUIET_BEFORE_DELETE_MS = 5 * 60_000L

    fun plan(request: PlanRequest): SyncPlan = Planner(request).plan()

    fun supportsDateFolders(method: SyncMethod) = method == SyncMethod.UPLOAD_ONLY || method == SyncMethod.UPLOAD_THEN_DELETE
}

private class Planner(private val r: PlanRequest) {
    private val pair = r.pair
    private val method = pair.method
    private val filter = SyncFilter(pair, r.settings)
    private val options = pair.options ?: r.settings.syncOptions
    private val hasTimes = r.traits.timePrecisionMs != null
    private val remoteTolerance = maxOf(SyncPlanner.LOCAL_TIME_TOLERANCE_MS, r.traits.timePrecisionMs ?: 0)
    private val dateTemplate = pair.dateFolderTemplate?.takeIf { SyncPlanner.supportsDateFolders(method) && DateFolders.isValid(it) }

    private val actions = mutableListOf<Action>()
    private val skipped = LinkedHashMap<String, Skipped>()
    private val compare = mutableListOf<NeedsCompare>()

    /** Paths that exist but must not be touched on either side. */
    private val frozen = HashSet<String>()

    private val local = HashMap<String, Entry>()
    private val remote = HashMap<String, Entry>()

    fun plan(): SyncPlan {
        r.local.forEach { if (admit(it)) local[it.path] = it }
        indexRemote()
        val base = r.base.filterValues { row ->
            val excluded = filter.isReserved(row.path) || filter.check(row.path, row.isDir) != null
            // Without the row the file counts as new if the exclusion is lifted, instead of as deleted.
            if (excluded) actions += Action.Forget(row.path)
            !excluded
        }.let { if (r.traits.caseInsensitive && dateTemplate == null) joinSpellings(it) else it }
        freezeTypeClashes()

        if (dateTemplate != null) planDated(base) else planFiles(base)
        if (r.compared.isEmpty() && compare.isNotEmpty()) {
            // The caller has to answer these before anything can be decided safely.
            return SyncPlan(emptyList(), skipped.values.toList(), compare)
        }
        if (dateTemplate == null) {
            detectMoves(base)
            stopCaseCollisions()
        }
        planFolders(base)
        return guard(base)
    }

    // --- Reading the listings -------------------------------------------------------------------------------------

    private fun admit(entry: Entry): Boolean {
        if (filter.isReserved(entry.path)) return false
        filter.check(entry.path, entry.isDir)?.let {
            skipOnce(entry, it)
            return false
        }
        if (entry.blocked != null) {
            skipped[entry.path] = Skipped(entry.path, entry.blocked, entry.size)
            frozen += entry.path
            return false
        }
        return true
    }

    /** Reports an excluded folder once instead of every file in it. */
    private fun skipOnce(entry: Entry, reason: SkipReason) {
        if (reason == SkipReason.EXCLUDED && pair.excludeSubfolders && '/' in entry.path) return
        if (RelPath.ancestors(entry.path).any { it in skipped }) return
        skipped[entry.path] = Skipped(entry.path, reason, entry.size)
    }

    private fun indexRemote() {
        val duplicates = HashSet<String>()
        for (entry in r.remote) {
            if (dateTemplate == null && !admit(entry)) continue
            if (dateTemplate != null && filter.isReserved(entry.path)) continue
            val previous = remote.put(entry.path, entry)
            if (previous != null && !(previous.isDir && entry.isDir)) duplicates += entry.path
        }
        for (path in duplicates) {
            remote.remove(path)
            local.remove(path)
            frozen += path
            skipped[path] = Skipped(path, SkipReason.DUPLICATE_ON_REMOTE)
        }
    }

    /**
     * To a service that ignores case, "a.jpg" and "A.jpg" are one file. Planned apart, one would be sent and the other deleted,
     * and neither would be left. Both go by the device's spelling here; an [Entry] keeps the service's own.
     */
    private fun joinSpellings(base: Map<String, BaseEntry>): Map<String, BaseEntry> {
        val names = HashMap<String, String>()
        for (path in local.keys + frozen + remote.keys) names.putIfAbsent(path.lowercase(Locale.ROOT), path)
        fun name(path: String) = if (path in local) path else names[path.lowercase(Locale.ROOT)] ?: path
        for (path in remote.keys.toList()) {
            val name = name(path)
            if (name != path && name !in remote) remote[name] = remote.remove(path)!!
        }
        return base.values.groupBy { name(it.path) }.mapValues { (name, rows) ->
            val latest = rows.maxBy { it.syncedAt }
            rows.forEach { if (it !== latest) actions += Action.Forget(it.path) }
            latest.copy(path = name)
        }
    }

    /** A file on one side and a folder of the same name on the other: nobody can say what was meant. */
    private fun freezeTypeClashes() {
        val clashes = local.values.filter { l -> remote[l.path]?.let { it.isDir != l.isDir } == true }.map { it.path }
        for (path in clashes) {
            frozen += path
            skipped[path] = Skipped(path, SkipReason.CONFLICT_PENDING)
        }
    }

    private fun isFrozen(path: String) =
        frozen.isNotEmpty() && (path in frozen || RelPath.ancestors(path).any { it in frozen })

    // --- Comparing ------------------------------------------------------------------------------------------------

    private fun near(a: Long, b: Long, tolerance: Long) = a == 0L || b == 0L || abs(a - b) <= tolerance

    private fun localChanged(l: Entry, b: BaseEntry) =
        l.size != b.localSize || !near(l.time, b.localTime, SyncPlanner.LOCAL_TIME_TOLERANCE_MS)

    private fun remoteChanged(e: Entry, b: BaseEntry): Boolean {
        val sizeDiffers = e.size >= 0 && b.remoteSize >= 0 && e.size != b.remoteSize
        return sizeDiffers || (b.remoteTime != null && !near(e.time, b.remoteTime, remoteTolerance))
    }

    private enum class Match { SAME, DIFFERENT, ASK }

    /**
     * [strict] demands proof by hash wherever the service offers one: the answer decides whether a file is deleted, or a file
     * is known to have been edited since the last sync, and an edit often keeps the size.
     */
    private fun match(path: String, l: Entry, e: Entry, strict: Boolean = false): Match {
        r.compared[path]?.let { return if (it) Match.SAME else Match.DIFFERENT }
        if (e.size >= 0 && l.size != e.size) return Match.DIFFERENT
        val timesAgree = hasTimes && l.time != 0L && e.time != 0L && abs(l.time - e.time) <= remoteTolerance
        val canHash = r.traits.hashes.isNotEmpty()
        return when {
            timesAgree && !(strict && canHash) -> Match.SAME
            canHash || hasTimes -> Match.ASK
            // No hashes and no times: size is all this service can offer. Enough for a first look only.
            else -> if (strict) Match.DIFFERENT else Match.SAME
        }.also { if (it == Match.ASK) compare += NeedsCompare(path, l, e) }
    }

    // --- Files ----------------------------------------------------------------------------------------------------

    private fun planFiles(base: Map<String, BaseEntry>) {
        val paths = sortedSetOf<String>()
        local.values.filterNot { it.isDir }.mapTo(paths) { it.path }
        remote.values.filterNot { it.isDir }.mapTo(paths) { it.path }
        base.values.filterNot { it.isDir }.mapTo(paths) { it.path }
        for (path in paths) {
            if (isFrozen(path)) continue
            val l = local[path]?.takeUnless { it.isDir }
            val e = remote[path]?.takeUnless { it.isDir }
            val b = base[path]?.takeUnless { it.isDir }
            if (l == null && e == null) {
                if (b != null) actions += Action.Forget(path)
                continue
            }
            if (l != null && e != null && b != null && e.path != path && respell(path, l, e, b)) continue
            when (method) {
                SyncMethod.TWO_WAY -> twoWay(path, l, e, b)
                SyncMethod.UPLOAD_ONLY, SyncMethod.UPLOAD_THEN_DELETE -> if (l != null) sendUp(path, path, l, e, b)
                SyncMethod.UPLOAD_MIRROR -> mirrorUp(path, l, e, b)
                SyncMethod.DOWNLOAD_ONLY, SyncMethod.DOWNLOAD_THEN_DELETE -> if (e != null) bringDown(path, l, e, b)
                SyncMethod.DOWNLOAD_MIRROR -> mirrorDown(path, l, e, b)
            }
        }
    }

    /** When nothing changed but the case of the name, the other side follows if it can. Folders keep their spelling, see [joinSpellings]. */
    private fun respell(path: String, l: Entry, e: Entry, b: BaseEntry): Boolean {
        if (b.moved || localChanged(l, b) || remoteChanged(e, b)) return false
        val sameFolder = RelPath.parent(path) == RelPath.parent(e.path)
        val follows = method == SyncMethod.TWO_WAY || method.isMirror
        when {
            path in r.base -> if (sameFolder && follows && method.downloads) actions += Action.MoveLocal(e.path, path, e) else return false
            sameFolder && follows && method.uploads && r.traits.canServerSideMove && e.path in r.base -> actions += Action.MoveRemote(path, e.path, l)
            else -> actions += Action.Adopt(path, l, e)
        }
        return true
    }

    private fun twoWay(path: String, l: Entry?, e: Entry?, b: BaseEntry?) {
        when {
            l != null && e != null -> {
                val deviceEdited = b == null || localChanged(l, b)
                val remoteEdited = b == null || remoteChanged(e, b)
                when {
                    deviceEdited && remoteEdited -> when (match(path, l, e, strict = b != null)) {
                        Match.SAME -> actions += Action.Adopt(path, l, e)
                        Match.DIFFERENT -> conflict(path, l, e)
                        Match.ASK -> Unit
                    }
                    deviceEdited -> upload(path, path, l, e)
                    remoteEdited -> download(path, e, l)
                    b?.remoteTime == null -> actions += Action.Adopt(path, l, e)
                }
            }
            // An edit always beats a delete on the other side.
            l != null -> if (b == null || localChanged(l, b)) upload(path, path, l, null) else actions += Action.DeleteLocal(path, l)
            e != null -> if (b == null || remoteChanged(e, b)) download(path, e, null) else actions += Action.DeleteRemote(path, e)
        }
    }

    private fun conflict(path: String, l: Entry, e: Entry) {
        val timesKnown = hasTimes && l.time != 0L && e.time != 0L && l.time != e.time
        when (pair.conflictPolicy) {
            ConflictPolicy.DEVICE_WINS -> upload(path, path, l, e)
            ConflictPolicy.REMOTE_WINS -> download(path, e, l)
            ConflictPolicy.ASK -> report(path, l, e)
            ConflictPolicy.NEWEST_WINS -> when {
                !timesKnown -> actions += Action.KeepBoth(path, conflictName(path), l, e)
                l.time > e.time -> upload(path, path, l, e)
                else -> download(path, e, l)
            }
            ConflictPolicy.KEEP_BOTH -> actions += Action.KeepBoth(path, conflictName(path), l, e)
        }
    }

    /** Leaves both files alone until the user decides. */
    private fun report(path: String, l: Entry, e: Entry) {
        actions += Action.ReportConflict(path, l, e)
        skipped[path] = Skipped(path, SkipReason.CONFLICT_PENDING, l.size)
    }

    private fun conflictName(path: String): String {
        val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.ROOT).format(Instant.ofEpochMilli(r.now).atZone(r.zone))
        val device = r.deviceName.filter { it.isLetterOrDigit() || it in " -_" }.trim().take(24).ifEmpty { "device" }
        return unique(RelPath.withSuffix(path, " (conflict, $device, $stamp)")) { it in local || it in remote }
    }

    private inline fun unique(path: String, taken: (String) -> Boolean): String {
        if (!taken(path)) return path
        var n = 2
        while (taken(RelPath.withSuffix(path, " ($n)"))) n++
        return RelPath.withSuffix(path, " ($n)")
    }

    /** Upload only and upload then delete. */
    private fun sendUp(path: String, remotePath: String, l: Entry, e: Entry?, b: BaseEntry?) {
        val moves = method == SyncMethod.UPLOAD_THEN_DELETE
        if (b?.moved == true && e != null) return reusedName(path, l, e, moves) { Action.DeleteLocal(path, l, afterMove = true) }
        val alreadySent = b != null && !b.moved && !localChanged(l, b)
        if (alreadySent) {
            if (!moves) return
            when {
                // The only proven copy is on this device: send it again before thinking of deleting it.
                e == null -> sendAndMaybeDelete(path, remotePath, l, null, moves)
                // Somebody edited the remote copy. Neither that edit nor this original may be destroyed.
                remoteChanged(e, b!!) -> when (match(path, l, e, strict = true)) {
                    Match.SAME -> actions += Action.Adopt(path, l, e)
                    Match.DIFFERENT -> report(path, l, e)
                    Match.ASK -> Unit
                }
                else -> deleteSourceWhenDue(path, b.syncedAt, l) { Action.DeleteLocal(path, l, afterMove = true) }
            }
            return
        }
        when (if (e == null) Match.DIFFERENT else match(path, l, e, strict = moves || b != null)) {
            Match.SAME -> {
                actions += Action.Adopt(path, l, e!!)
                if (moves) deleteSourceWhenDue(path, r.now, l) { Action.DeleteLocal(path, l, afterMove = true) }
            }
            Match.DIFFERENT -> sendAndMaybeDelete(path, remotePath, l, e, moves)
            Match.ASK -> Unit
        }
    }

    private fun sendAndMaybeDelete(path: String, remotePath: String, l: Entry, e: Entry?, moves: Boolean) {
        if (upload(path, remotePath, l, e) && moves) {
            deleteSourceWhenDue(path, r.now, l) { Action.DeleteLocal(path, l, afterMove = true) }
        }
    }

    /**
     * The file recorded under this name was moved, so its only copy is on the other side. What lies at the source now is another
     * file, or the same one brought back. Another one must neither replace that copy nor be deleted in its place.
     */
    private fun reusedName(path: String, l: Entry, e: Entry, moves: Boolean, delete: () -> Action) = when (match(path, l, e, strict = true)) {
        Match.SAME -> {
            actions += Action.Adopt(path, l, e)
            if (moves) deleteSourceWhenDue(path, r.now, if (method == SyncMethod.UPLOAD_THEN_DELETE) l else e, delete)
            Unit
        }
        Match.DIFFERENT -> actions += Action.KeepBoth(path, conflictName(path), l, e)
        Match.ASK -> Unit
    }

    private fun mirrorUp(path: String, l: Entry?, e: Entry?, b: BaseEntry?) {
        if (l == null) {
            actions += Action.DeleteRemote(path, e!!)
            return
        }
        when {
            e == null -> upload(path, path, l, null)
            b != null && !localChanged(l, b) && !remoteChanged(e, b) -> if (b.remoteTime == null) actions += Action.Adopt(path, l, e)
            else -> when (match(path, l, e, strict = b != null && localChanged(l, b))) {
                Match.SAME -> actions += Action.Adopt(path, l, e)
                Match.DIFFERENT -> upload(path, path, l, e)
                Match.ASK -> Unit
            }
        }
    }

    /** Download only and download then delete. */
    private fun bringDown(path: String, l: Entry?, e: Entry, b: BaseEntry?) {
        val moves = method == SyncMethod.DOWNLOAD_THEN_DELETE
        if (b?.moved == true && l != null) return reusedName(path, l, e, moves) { Action.DeleteRemote(path, e, afterMove = true) }
        val alreadyHere = b != null && !b.moved && !remoteChanged(e, b)
        if (alreadyHere) {
            if (!moves) {
                if (b!!.remoteTime == null && l != null) actions += Action.Adopt(path, l, e)
                return
            }
            when {
                l == null -> fetchAndMaybeDelete(path, e, null, moves)
                localChanged(l, b!!) -> when (match(path, l, e, strict = true)) {
                    Match.SAME -> actions += Action.Adopt(path, l, e)
                    Match.DIFFERENT -> report(path, l, e)
                    Match.ASK -> Unit
                }
                else -> deleteSourceWhenDue(path, b.syncedAt, e) { Action.DeleteRemote(path, e, afterMove = true) }
            }
            return
        }
        when (if (l == null) Match.DIFFERENT else match(path, l, e, strict = moves || b != null)) {
            Match.SAME -> {
                actions += Action.Adopt(path, l!!, e)
                if (moves) deleteSourceWhenDue(path, r.now, e) { Action.DeleteRemote(path, e, afterMove = true) }
            }
            Match.DIFFERENT -> fetchAndMaybeDelete(path, e, l, moves)
            Match.ASK -> Unit
        }
    }

    private fun fetchAndMaybeDelete(path: String, e: Entry, l: Entry?, moves: Boolean) {
        if (download(path, e, l) && moves) {
            deleteSourceWhenDue(path, r.now, e) { Action.DeleteRemote(path, e, afterMove = true) }
        }
    }

    private fun mirrorDown(path: String, l: Entry?, e: Entry?, b: BaseEntry?) {
        if (e == null) {
            actions += Action.DeleteLocal(path, l!!)
            return
        }
        when {
            l == null -> download(path, e, null)
            b != null && !localChanged(l, b) && !remoteChanged(e, b) -> if (b.remoteTime == null) actions += Action.Adopt(path, l, e)
            else -> when (match(path, l, e, strict = b != null && remoteChanged(e, b))) {
                Match.SAME -> actions += Action.Adopt(path, l, e)
                Match.DIFFERENT -> download(path, e, l)
                Match.ASK -> Unit
            }
        }
    }

    /** [source] is what gets deleted. A recording that is paused looks finished, so nothing goes that changed minutes ago. */
    private inline fun deleteSourceWhenDue(path: String, copiedAt: Long, source: Entry, delete: () -> Action) {
        val copied = copiedAt + pair.deleteDelayDays * 86_400_000L
        val quiet = if (source.time in (r.now - SyncPlanner.QUIET_BEFORE_DELETE_MS + 1)..r.now) source.time + SyncPlanner.QUIET_BEFORE_DELETE_MS else 0
        if (maxOf(copied, quiet) <= r.now) actions += delete() else skipped[path] = Skipped(path, SkipReason.WAITING_TO_DELETE)
    }

    private fun upload(path: String, remotePath: String, l: Entry, replaces: Entry?): Boolean {
        val limit = if (r.onMobile && !options.mobileLimitsSameAsWifi) options.maxUploadMobile else options.maxUploadWifi
        if (limit > 0 && l.size > limit) {
            skipped[path] = Skipped(path, SkipReason.TOO_LARGE, l.size)
            return false
        }
        actions += Action.Upload(path, remotePath, l, replaces)
        return true
    }

    private fun download(path: String, e: Entry, replaces: Entry?): Boolean {
        val limit = if (r.onMobile && !options.mobileLimitsSameAsWifi) options.maxDownloadMobile else options.maxDownloadWifi
        val reason = when {
            replaces == null && !path.split('/').all(RelPath::isValidOnDevice) -> SkipReason.INVALID_NAME
            limit > 0 && e.size > limit -> SkipReason.TOO_LARGE
            else -> null
        }
        if (reason != null) {
            skipped[path] = Skipped(path, reason, e.size)
            return false
        }
        actions += Action.Download(path, e, replaces)
        return true
    }

    // --- Date folders ---------------------------------------------------------------------------------------------

    private fun planDated(base: Map<String, BaseEntry>) {
        // Lower case, because several services treat "IMG.jpg" and "img.JPG" as one file.
        val taken = base.values.filterNot { it.moved }.mapTo(HashSet()) { (it.remotePath ?: it.path).lowercase(Locale.ROOT) }
        // Two files under one name on the service: an upload to it would replace either of them.
        frozen.mapTo(taken) { it.lowercase(Locale.ROOT) }
        val onRemote = remote.values.associateBy { it.path.lowercase(Locale.ROOT) }
        for (l in local.values.filterNot { it.isDir }.sortedBy { it.path }) {
            if (isFrozen(l.path)) continue
            // Once its file was moved away, a name on the device stands for a new file with a place of its own.
            val b = base[l.path]?.takeUnless { it.moved }
            val target = b?.let { it.remotePath ?: it.path } ?: run {
                val time = r.captureTimes[l.path] ?: l.time
                val wanted = RelPath.join(DateFolders.format(dateTemplate!!, time, r.zone), RelPath.name(l.path))
                // Another folder, or another phone, may have put a different photo with this name there already.
                unique(wanted) { name ->
                    val key = name.lowercase(Locale.ROOT)
                    key in taken || onRemote[key]?.let { it.isDir || match(l.path, l, it, strict = true) == Match.DIFFERENT } == true
                }
            }
            if (target in frozen) continue
            taken += target.lowercase(Locale.ROOT)
            sendUp(l.path, target, l, remote[target]?.takeUnless { it.isDir }, b)
        }
        for (row in base.values) {
            if (!row.isDir && row.path !in local && !isFrozen(row.path) && (row.remotePath ?: row.path) !in remote) actions += Action.Forget(row.path)
        }
    }

    // --- Renames --------------------------------------------------------------------------------------------------

    /** Turns "deleted here, new there" pairs into a server-side move instead of a second transfer. */
    private fun detectMoves(base: Map<String, BaseEntry>) {
        if (method == SyncMethod.TWO_WAY || method == SyncMethod.UPLOAD_MIRROR) {
            if (r.traits.canServerSideMove) {
                val gone = actions.filterIsInstance<Action.DeleteRemote>().filter { d -> base[d.path]?.let { !remoteChanged(d.entry, it) } == true }
                val new = actions.filterIsInstance<Action.Upload>().filter { it.replaces == null && it.path !in base }
                pairUp(gone, new, { base.getValue(it.path).let { b -> b.localSize to b.localTime } }, { it.source.size to it.source.time }) { d, u ->
                    Action.MoveRemote(u.path, d.path, u.source)
                }
            }
        }
        if (method == SyncMethod.TWO_WAY || method == SyncMethod.DOWNLOAD_MIRROR) {
            val gone = actions.filterIsInstance<Action.DeleteLocal>().filter { d -> base[d.path]?.let { !localChanged(d.entry, it) && it.remoteTime != null } == true }
            val new = actions.filterIsInstance<Action.Download>().filter { it.replaces == null && it.path !in base }
            pairUp(gone, new, { base.getValue(it.path).let { b -> b.remoteSize to b.remoteTime!! } }, { it.source.size to it.source.time }) { d, n ->
                Action.MoveLocal(n.path, d.path, n.source)
            }
        }
    }

    /** Only an unambiguous size + exact time match counts; empty files and untimed files never do. */
    private fun <D : Action, N : Action> pairUp(
        gone: List<D>, new: List<N>, oldKey: (D) -> Pair<Long, Long>, newKey: (N) -> Pair<Long, Long>, move: (D, N) -> Action,
    ) {
        if (gone.isEmpty() || new.isEmpty()) return
        val before = gone.groupBy(oldKey)
        val after = new.groupBy(newKey)
        val replaced = HashSet<Action>()
        val moves = mutableListOf<Action>()
        for ((key, olds) in before) {
            val news = after[key] ?: continue
            if (key.first <= 0 || key.second == 0L || olds.size != 1 || news.size != 1) continue
            replaced += olds[0]
            replaced += news[0]
            moves += move(olds[0], news[0])
        }
        if (replaced.isNotEmpty()) {
            actions.removeAll { it in replaced }
            actions += moves
        }
    }

    /** Shared storage ignores case, so "A.jpg" and "a.jpg" cannot both live on the device. */
    private fun stopCaseCollisions() {
        val onDevice = HashMap<String, String>()
        val leaving = actions.mapNotNullTo(HashSet()) { if (it is Action.MoveLocal) it.from else null }
        local.keys.forEach { if (it !in leaving) onDevice[it.lowercase(Locale.ROOT)] = it }
        val refused = actions.filter { action ->
            if (action !is Action.Download || action.replaces != null) return@filter false
            val key = action.path.lowercase(Locale.ROOT)
            val clash = onDevice.putIfAbsent(key, action.path)
            clash != null && clash != action.path
        }
        if (refused.isEmpty()) return
        val paths = refused.mapTo(HashSet()) { it.path }
        // The device twin must not be uploaded either: on a case-insensitive service it would replace the other file.
        val twins = paths.mapNotNull { onDevice[it.lowercase(Locale.ROOT)] }.toSet()
        actions.removeAll { it.path in paths || (it is Action.Upload && it.path in twins) }
        (paths + twins).forEach { skipped[it] = Skipped(it, SkipReason.CASE_COLLISION) }
    }

    // --- Folders --------------------------------------------------------------------------------------------------

    private fun planFolders(base: Map<String, BaseEntry>) {
        if (method.movesSource || dateTemplate != null) {
            if (pair.deleteEmptyFolders && method.movesSource) removeEmptied()
            return
        }
        val dirs = sortedSetOf<String>()
        local.values.filter { it.isDir }.mapTo(dirs) { it.path }
        remote.values.filter { it.isDir }.mapTo(dirs) { it.path }
        base.values.filter { it.isDir }.mapTo(dirs) { it.path }

        // A folder is still needed on a side when a file is about to arrive below it.
        val neededRemote = HashSet<String>()
        val neededLocal = HashSet<String>()
        for (action in actions) when (action) {
            is Action.Upload -> neededRemote += RelPath.ancestors(action.remotePath)
            is Action.MoveRemote -> neededRemote += RelPath.ancestors(action.path)
            is Action.Download -> neededLocal += RelPath.ancestors(action.path)
            is Action.MoveLocal -> neededLocal += RelPath.ancestors(action.path)
            else -> Unit
        }
        val emptyDirsMatter = r.traits.storesEmptyDirs
        for (path in dirs) {
            if (isFrozen(path)) continue
            val onDevice = local[path]?.isDir == true
            val onRemote = remote[path]?.isDir == true
            val known = base[path]?.isDir == true
            when {
                onDevice && onRemote -> if (!known) actions += Action.Adopt(path, local.getValue(path), remote.getValue(path))
                onDevice -> when (method) {
                    SyncMethod.TWO_WAY -> when {
                        !emptyDirsMatter -> Unit
                        !known || path in neededRemote -> actions += Action.MakeRemoteDir(path)
                        else -> actions += Action.RemoveLocalDir(path)
                    }
                    SyncMethod.UPLOAD_ONLY -> if (emptyDirsMatter && !known) actions += Action.MakeRemoteDir(path)
                    SyncMethod.UPLOAD_MIRROR -> if (emptyDirsMatter) actions += Action.MakeRemoteDir(path)
                    SyncMethod.DOWNLOAD_MIRROR -> if (emptyDirsMatter && path !in neededLocal) actions += Action.RemoveLocalDir(path)
                    else -> Unit
                }
                onRemote -> {
                    val valid = path.split('/').all(RelPath::isValidOnDevice)
                    when (method) {
                        SyncMethod.TWO_WAY ->
                            if (known && path !in neededLocal) actions += Action.RemoveRemoteDir(path)
                            else if (valid) actions += Action.MakeLocalDir(path) else skipped[path] = Skipped(path, SkipReason.INVALID_NAME)
                        SyncMethod.DOWNLOAD_ONLY -> if (!known && valid) actions += Action.MakeLocalDir(path)
                        SyncMethod.DOWNLOAD_MIRROR -> if (valid) actions += Action.MakeLocalDir(path)
                        SyncMethod.UPLOAD_MIRROR -> if (path !in neededRemote) actions += Action.RemoveRemoteDir(path)
                        else -> Unit
                    }
                }
                else -> actions += Action.Forget(path)
            }
        }
        // The next run then finds the folder gone on one side and removes it on the other. A mirror would recreate it.
        if (pair.deleteEmptyFolders && method == SyncMethod.TWO_WAY) removeEmptied()
    }

    /** Folders that lose their last file to this run's deletes. The executor still checks that they are empty. */
    private fun removeEmptied() {
        val arriving = HashSet<String>()
        actions.forEach {
            when (it) {
                is Action.Download, is Action.MoveLocal, is Action.KeepBoth -> arriving += RelPath.ancestors(it.path)
                is Action.Upload -> arriving += RelPath.ancestors(it.remotePath)
                is Action.MoveRemote -> arriving += RelPath.ancestors(it.path)
                else -> Unit
            }
        }
        val planned = actions.mapNotNullTo(HashSet()) { if (it is Action.RemoveLocalDir || it is Action.RemoveRemoteDir) it.path else null }
        fun clear(side: Map<String, Entry>, leaving: Set<String>, remove: (String) -> Action) {
            val occupied = HashSet<String>()
            if (!method.movesSource) occupied += arriving
            side.values.filter { !it.isDir && it.path !in leaving }.forEach { occupied += RelPath.ancestors(it.path) }
            (frozen + skipped.keys).forEach { occupied += RelPath.ancestors(it) }
            leaving.flatMapTo(sortedSetOf()) { RelPath.ancestors(it) }
                .filter { it !in occupied && it !in planned && side[it]?.isDir == true && !isFrozen(it) }
                .forEach { actions += remove(it) }
        }
        clear(local, actions.mapNotNullTo(HashSet()) { (it as? Action.DeleteLocal)?.path }, Action::RemoveLocalDir)
        clear(remote, actions.mapNotNullTo(HashSet()) { (it as? Action.DeleteRemote)?.path }, Action::RemoveRemoteDir)
    }

    // --- Safety and order -----------------------------------------------------------------------------------------

    private fun guard(base: Map<String, BaseEntry>): SyncPlan {
        val removals = actions.filter { it is Action.DeleteLocal || it is Action.DeleteRemote }
        val folderRemovals = actions.filter { it is Action.RemoveLocalDir || it is Action.RemoveRemoteDir }
        val propagated = removals.count { !(it is Action.DeleteLocal && it.afterMove || it is Action.DeleteRemote && it.afterMove) }

        var hold: HoldReason? = null
        var withheld: List<Action> = emptyList()
        if (!r.attended) {
            // Two-way pairs settle first-run differences through the conflict policy instead.
            val unreviewed = method != SyncMethod.TWO_WAY && !pair.reviewed
            val replacing = actions.filter {
                (it is Action.Upload && it.replaces != null || it is Action.Download && it.replaces != null) &&
                    (method.needsReview || it.path !in base)
            }
            when {
                unreviewed && (removals.isNotEmpty() || replacing.isNotEmpty() || folderRemovals.isNotEmpty()) -> {
                    hold = HoldReason.NOT_REVIEWED
                    withheld = removals + folderRemovals + replacing
                }
                propagated > 0 && sideLooksWiped(base) -> {
                    hold = HoldReason.SOURCE_EMPTY
                    withheld = removals + folderRemovals
                }
                looksLikeMassDelete(propagated, base) -> {
                    hold = HoldReason.MASS_DELETE
                    withheld = removals + folderRemovals
                }
                // The question is still open, also when fewer deletes are left than it took to ask.
                propagated > 0 && pair.hold != null && pair.hold.reason != HoldReason.NOT_REVIEWED -> {
                    hold = pair.hold.reason
                    withheld = removals + folderRemovals
                }
            }
        }
        val held = withheld.toHashSet()
        val order = actions.filterNot { it in held }.sortedWith(compareBy<Action> { rank(it) }.thenComparator { a, b ->
            // Parents before children when creating, children before parents when removing.
            if (rank(a) == LAST_RANK) b.path.compareTo(a.path) else a.path.compareTo(b.path)
        })
        return SyncPlan(order, skipped.values.toList(), emptyList(), hold, withheld)
    }

    private fun looksLikeMassDelete(deletes: Int, base: Map<String, BaseEntry>): Boolean {
        val safety = r.settings.safety
        if (!safety.massDeleteGuard || deletes < safety.minDeletes) return false
        val total = maxOf(base.values.count { !it.isDir }, local.values.count { !it.isDir }, remote.values.count { !it.isDir }, 1)
        return deletes * 100L >= safety.deletePercent.toLong() * total
    }

    /** One side has no files at all while the other does: a wiped card, a new phone, or the wrong direction. */
    private fun sideLooksWiped(base: Map<String, BaseEntry>): Boolean {
        if (!r.settings.safety.massDeleteGuard) return false
        val localEmpty = local.values.none { !it.isDir }
        val remoteEmpty = remote.values.none { !it.isDir }
        return when (method) {
            SyncMethod.UPLOAD_MIRROR -> localEmpty
            SyncMethod.DOWNLOAD_MIRROR -> remoteEmpty
            SyncMethod.TWO_WAY -> (localEmpty || remoteEmpty) && base.values.count { !it.isDir } >= WIPE_MIN_FILES
            else -> false
        }
    }

    private fun rank(action: Action): Int = when (action) {
        is Action.Forget, is Action.Adopt -> 0
        is Action.MakeLocalDir, is Action.MakeRemoteDir -> 1
        is Action.MoveLocal, is Action.MoveRemote -> 2
        is Action.KeepBoth, is Action.ReportConflict -> 3
        is Action.Upload, is Action.Download -> 4
        is Action.DeleteLocal, is Action.DeleteRemote -> 5
        is Action.RemoveLocalDir, is Action.RemoveRemoteDir -> LAST_RANK
    }

    private companion object {
        const val LAST_RANK = 6
        const val WIPE_MIN_FILES = 5
    }
}
