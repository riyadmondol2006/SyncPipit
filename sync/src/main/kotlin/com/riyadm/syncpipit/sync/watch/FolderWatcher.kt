package com.riyadm.syncpipit.sync.watch

import android.os.Build
import android.os.FileObserver
import android.util.Log
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.plan.SyncFilter
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.core.util.ReservedNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Watches the folders of pairs with instant upload and reports files once they are completely written.
 *
 * Android watches single folders only, so every subfolder gets its own observer. Their number is limited per device; past
 * the limit, and whenever events may have been lost, [onLost] asks for a comparison instead.
 */
internal class FolderWatcher(
    private val scope: CoroutineScope,
    private val onFiles: (pairId: String, paths: Set<String>) -> Unit,
    private val onLost: () -> Unit,
    private val maxFolders: Int = systemLimit(),
) {
    private data class Target(val root: String, val rules: List<Any?>)
    private class Watched(val target: Target, val job: Job)

    private val watched = HashMap<String, Watched>()

    /** Folders observed by all pairs together. */
    private val count = AtomicInteger()
    val folders get() = count.get()

    /** Pairs in a folder from the system picker cannot be watched; they rely on the regular comparison. */
    @Synchronized
    fun watch(pairs: List<FolderPair>, settings: AppSettings) {
        val wanted = pairs.filter { it.localRoot.startsWith("/") }.associateBy { it.id }
        (watched.keys - wanted.keys).toList().forEach { watched.remove(it)?.job?.cancel() }
        for ((id, pair) in wanted) {
            val target = Target(pair.localRoot, listOf(pair.excludeHidden, pair.excludeSubfolders, pair.excludePatterns, pair.includePatterns, settings.excludePatterns))
            val old = watched[id]
            if (old?.target == target && old.job.isActive) continue
            old?.job?.cancel()
            watched[id] = Watched(target, scope.launch(Dispatchers.IO) { PairWatch(pair, SyncFilter(pair, settings)).run() })
        }
    }

    private inner class PairWatch(private val pair: FolderPair, private val filter: SyncFilter) {
        private val root = File(pair.localRoot)
        private val observers = HashMap<String, FileObserver>()
        private val events = Channel<Pair<Int, String>>(Channel.UNLIMITED)
        private val files = SettledFiles<String>(
            { path -> File(root, path).takeIf { it.isFile }?.let { SettledFiles.Look(it.length(), it.lastModified()) } }, System::currentTimeMillis,
        )

        suspend fun run() {
            try {
                observe("", report = false)
                while (true) {
                    val event = if (files.isEmpty) events.receive() else withTimeoutOrNull(LOOK_EVERY_MS) { events.receive() }
                    if (event != null) {
                        handle(event.first, event.second)
                        // A burst of events is worked off before looking at any file.
                        while (true) events.tryReceive().getOrNull()?.let { handle(it.first, it.second) } ?: break
                        if (files.isEmpty) continue
                        delay(LOOK_EVERY_MS)
                    }
                    val done = files.take()
                    if (done.isNotEmpty()) onFiles(pair.id, done.toSet())
                }
            } finally {
                observers.keys.toList().forEach(::forget)
            }
        }

        private fun handle(event: Int, path: String) {
            val isDir = event and IN_ISDIR != 0
            when {
                event and IN_Q_OVERFLOW != 0 -> onLost()
                event and (FileObserver.DELETE_SELF or FileObserver.MOVE_SELF) != 0 -> if (path.isEmpty()) onLost()
                isDir && event and (FileObserver.CREATE or FileObserver.MOVED_TO) != 0 -> observe(path, report = true)
                isDir && event and (FileObserver.DELETE or FileObserver.MOVED_FROM) != 0 -> observers.keys.filter { it == path || it.startsWith("$path/") }.forEach(::forget)
                !isDir && event and (FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO) != 0 -> touched(path)
            }
        }

        private fun touched(path: String) {
            if (!filter.isReserved(path) && filter.check(path, false) == null) files.touched(path)
        }

        /** With [report], files already in a new folder count as new: they may have arrived before its observer did. */
        private fun observe(start: String, report: Boolean) {
            val open = ArrayDeque(listOf(start))
            while (open.isNotEmpty()) {
                if (!scope.isActive) return
                val path = open.removeFirst()
                if (path.isNotEmpty() && (filter.isReserved(path) || filter.check(path, true) != null)) continue
                val dir = if (path.isEmpty()) root else File(root, path)
                if (path !in observers) {
                    if (count.incrementAndGet() > maxFolders) {
                        count.decrementAndGet()
                        Log.w(TAG, "More than $maxFolders folders; the rest is compared regularly instead")
                        return
                    }
                    observers[path] = observer(dir, path).also { it.startWatching() }
                }
                for (child in dir.listFiles().orEmpty()) {
                    val childPath = RelPath.join(path, child.name)
                    if (child.isDirectory) open += childPath else if (report) touched(childPath)
                }
            }
        }

        private fun forget(path: String) {
            observers.remove(path)?.let {
                it.stopWatching()
                count.decrementAndGet()
            }
        }

        private fun observer(dir: File, path: String): FileObserver {
            fun report(event: Int, name: String?) {
                if (name == ReservedNames.TRASH_DIR) return
                events.trySend(event to if (name == null) path else RelPath.join(path, name))
            }
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                object : FileObserver(dir, EVENTS) {
                    override fun onEvent(event: Int, path: String?) = report(event, path)
                }
            } else {
                @Suppress("DEPRECATION")
                object : FileObserver(dir.path, EVENTS) {
                    override fun onEvent(event: Int, path: String?) = report(event, path)
                }
            }
        }
    }

    private companion object {
        const val TAG = "FolderWatcher"
        const val LOOK_EVERY_MS = 1_500L
        const val IN_ISDIR = 0x40000000
        const val IN_Q_OVERFLOW = 0x4000
        const val EVENTS = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.CREATE or
            FileObserver.DELETE or FileObserver.DELETE_SELF or FileObserver.MOVE_SELF
        const val DEFAULT_LIMIT = 4_000

        /** Leaves half of the system's allowance to everybody else. It is often not readable. */
        fun systemLimit(): Int = runCatching { File("/proc/sys/fs/inotify/max_user_watches").readText().trim().toInt() / 2 }.getOrNull()?.coerceIn(100, 50_000) ?: DEFAULT_LIMIT
    }
}
