package com.riyadm.syncpipit.sync.fs

import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.plan.Entry
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.core.util.ReservedNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** Direct file access: shared storage, SD cards and USB drives with all-files access. */
internal class PathFs(
    private val root: File,
    /** Throws when the app may not read [root] completely or its volume is not there. */
    private val checkAccess: (File) -> Unit = {},
    /** Folder for unfinished downloads. One per pair, because pairs may share [root] and run at the same time. */
    staging: String = "incoming",
    private val now: () -> Long = System::currentTimeMillis,
) : LocalFs {
    private val rootPath = root.toPath()
    private val stagingDir = File(root, "${ReservedNames.TRASH_DIR}/$staging")
    private val counter = AtomicInteger()

    @Volatile
    override var keepsTimes = true
        private set

    /** The last line of defence: names come from servers, and the planner should have refused these already. */
    private fun file(path: String): File {
        if (path.split('/').any { it == ".." }) throw SyncException(ErrorKind.INVALID_NAME, path)
        return File(root, path)
    }

    private fun requireRoot() {
        checkAccess(root)
        if (!root.isDirectory) throw SyncException(ErrorKind.LOCAL_FOLDER_MISSING, root.path)
    }

    override suspend fun scan(recursive: Boolean): List<Entry> = withContext(Dispatchers.IO) {
        requireRoot()
        val context = currentCoroutineContext()
        val entries = ArrayList<Entry>()
        val prefix = rootPath.toString().trimEnd('/').length + 1
        val started = now()

        fun add(path: Path, attrs: BasicFileAttributes, blocked: SkipReason? = null) {
            val time = attrs.lastModifiedTime().toMillis()
            val relative = path.toString().substring(prefix)
            val reason = blocked ?: when {
                attrs.isDirectory -> null
                attrs.isSymbolicLink -> SkipReason.SYMLINK
                !attrs.isRegularFile || !Files.isReadable(path) -> SkipReason.UNREADABLE
                LocalFs.isSettling(time, started) -> SkipReason.CHANGING
                else -> null
            }
            entries += Entry(relative, attrs.isDirectory, if (attrs.isDirectory) 0 else attrs.size(), time, blocked = reason)
        }

        val visitor = object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                context.ensureActive()
                if (dir == rootPath) return FileVisitResult.CONTINUE
                // At any depth: the folder of another pair may lie inside this one.
                if (dir.fileName.toString() == ReservedNames.TRASH_DIR) return FileVisitResult.SKIP_SUBTREE
                add(dir, attrs)
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val name = file.fileName.toString()
                if (name != ReservedNames.TRASH_DIR && !name.endsWith(ReservedNames.PART_SUFFIX)) add(file, attrs)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, e: IOException): FileVisitResult {
                if (file == rootPath) throw SyncException(ErrorKind.LOCAL_FOLDER_MISSING, root.path, e)
                // Deleted while we were looking. A volume that vanished is caught by the check after the walk.
                if (e is NoSuchFileException) return FileVisitResult.CONTINUE
                entries += Entry(file.toString().substring(prefix), Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS), blocked = SkipReason.UNREADABLE)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, e: IOException?): FileVisitResult {
                if (e != null) throw SyncException(ErrorKind.UNKNOWN, "Could not finish reading $dir: ${e.message}", e)
                return FileVisitResult.CONTINUE
            }
        }
        local(root.path, writing = false) { Files.walkFileTree(rootPath, emptySet(), if (recursive) Int.MAX_VALUE else 1, visitor) }
        requireRoot()
        entries
    }

    override fun stat(path: String): Entry? {
        val attrs = try {
            Files.readAttributes(file(path).toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return null
        } catch (e: IOException) {
            throw e.toSyncException(path, writing = false)
        }
        val blocked = if (attrs.isSymbolicLink) SkipReason.SYMLINK else null
        return Entry(path, attrs.isDirectory, if (attrs.isDirectory) 0 else attrs.size(), attrs.lastModifiedTime().toMillis(), blocked = blocked)
    }

    override suspend fun <T> reading(path: String, block: suspend (File) -> T): T = block(file(path))

    override fun stage(path: String): File = local(path, writing = true) {
        requireRoot()
        Files.createDirectories(stagingDir.toPath())
        File(stagingDir, "${counter.incrementAndGet()}${ReservedNames.PART_SUFFIX}").also { Files.deleteIfExists(it.toPath()) }
    }

    override fun discard(staged: File) {
        staged.delete()
    }

    override fun commit(staged: File, path: String, time: Long): Entry = local(path, writing = true) {
        // Creating the parent would bring back a folder that was renamed meanwhile, with nothing in it.
        requireRoot()
        val target = file(path)
        Files.createDirectories(target.toPath().parent)
        if (time > 0) setTime(staged.toPath(), time)
        // Same volume, so this is atomic: at any moment the target is either the old or the complete new file.
        Files.move(staged.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        var result = stat(path) ?: throw SyncException(ErrorKind.VERIFY_FAILED, "$path disappeared after it was written")
        if (time > 0 && abs(result.time - time) > TIME_STEP_MS) {
            setTime(target.toPath(), time)
            result = stat(path) ?: result
            if (abs(result.time - time) > TIME_STEP_MS) keepsTimes = false
        }
        result
    }

    /** Some SD card and USB drivers refuse this; the true time stays in the baseline then. */
    private fun setTime(path: Path, time: Long) {
        try {
            Files.setLastModifiedTime(path, FileTime.fromMillis(time))
        } catch (_: IOException) {
            keepsTimes = false
        }
    }

    override fun makeDir(path: String) = local(path, writing = true) {
        requireRoot()
        Files.createDirectories(file(path).toPath())
        Unit
    }

    override fun move(from: String, to: String) = local(from, writing = true) {
        val source = file(from).toPath()
        val target = file(to).toPath()
        requireRoot()
        Files.createDirectories(target.parent)
        val onlyCase = from != to && from.equals(to, ignoreCase = true)
        if (onlyCase && RelPath.name(from) != RelPath.name(to) && !isListed(target)) return@local changeCase(from, to)
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            // Shared storage ignores case: if only a folder is spelled differently, the file is there already.
            if (onlyCase && Files.isSameFile(source, target)) return@local
            throw SyncException(ErrorKind.FILE_CHANGED, "$to already exists")
        }
        Files.move(source, target)
        Unit
    }

    private fun isListed(path: Path) = path.fileName.toString() in path.parent.toFile().list().orEmpty()

    /**
     * Takes a step in between, because shared storage takes "a.jpg" and "A.jpg" for one file. It must not be asked for the new
     * name before that: Android remembers the answer for a while, and a rename to that name then does nothing, without an error.
     */
    private fun changeCase(from: String, to: String) {
        val source = file(from).toPath()
        val target = file(to).toPath()
        val between = File(root, RelPath.withSuffix(from, ReservedNames.PART_SUFFIX)).toPath()
        Files.move(source, between)
        repeat(CASE_TRIES) {
            Files.move(between, target)
            if (isListed(target)) return
            Thread.sleep(CASE_WAIT_MS)
        }
        Files.move(between, source)
        throw SyncException(ErrorKind.LOCAL_NOT_WRITABLE, "$from could not be renamed to $to")
    }

    override fun delete(path: String) = local(path, writing = true) {
        Files.deleteIfExists(file(path).toPath())
        Unit
    }

    override fun removeEmptyDir(path: String): Boolean {
        val dir = file(path)
        val children = dir.list() ?: return !dir.exists()
        return children.isEmpty() && dir.delete()
    }

    override fun cleanUp() {
        stagingDir.listFiles()?.forEach { it.delete() }
        stagingDir.delete()
        stagingDir.parentFile?.delete() // only succeeds when nothing is in the trash
    }

    override fun freeBytes(): Long? = root.usableSpace.takeIf { it > 0 }
    override fun open(path: String) = local(path, writing = false) { file(path).inputStream() }
    override fun fileFor(path: String) = file(path)

    private companion object {
        /** FAT stores times in steps of two seconds. */
        const val TIME_STEP_MS = 2_000L
        const val CASE_TRIES = 40
        const val CASE_WAIT_MS = 50L
    }
}
