package com.riyadm.syncpipit.sync.fs

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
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
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * A folder the user picked in the system file picker (content:// tree). The engine needs real files, so every transfer
 * goes through [cacheDir]. Modification times can be read but not set.
 */
internal class TreeFs(
    private val context: Context,
    private val tree: Uri,
    private val cacheDir: File,
    private val now: () -> Long = System::currentTimeMillis,
) : LocalFs {
    private val resolver = context.contentResolver
    private val rootId: String = DocumentsContract.getTreeDocumentId(tree)
    private val pathLikeIds = tree.authority == EXTERNAL_STORAGE
    private val ids = ConcurrentHashMap<String, String>().apply { put("", rootId) }
    private val counter = AtomicInteger()

    override val keepsTimes get() = false

    private class Doc(val id: String, val name: String, val isDir: Boolean, val size: Long?, val time: Long, val flags: Int)

    private fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    // --- Reading --------------------------------------------------------------------------------------------------

    private fun requireAccess() {
        val mode = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (context.checkUriPermission(tree, Process.myPid(), Process.myUid(), mode) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            throw SyncException(ErrorKind.STORAGE_PERMISSION, "Access to the chosen folder was withdrawn")
        }
        if (document(rootId)?.isDir != true) throw SyncException(ErrorKind.LOCAL_FOLDER_MISSING, tree.toString())
    }

    override suspend fun scan(recursive: Boolean): List<Entry> = withContext(Dispatchers.IO) {
        provider("") {
            requireAccess()
            ids.clear()
            ids[""] = rootId
            val entries = LinkedHashMap<String, Entry>()
            val folders = ArrayDeque(listOf("" to rootId))
            val started = now()
            while (folders.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val (parent, id) = folders.removeFirst()
                for (doc in children(id)) {
                    if (doc.name == ReservedNames.TRASH_DIR || doc.name.endsWith(ReservedNames.PART_SUFFIX)) continue
                    val path = RelPath.join(parent, doc.name)
                    val reason = when {
                        // Some providers allow the same name twice; nobody can tell which one is meant.
                        path in entries || '/' in doc.name -> SkipReason.UNREADABLE
                        doc.isDir -> null
                        doc.size == null || doc.flags and Document.FLAG_VIRTUAL_DOCUMENT != 0 -> SkipReason.UNREADABLE
                        LocalFs.isSettling(doc.time, started) -> SkipReason.CHANGING
                        else -> null
                    }
                    entries[path] = Entry(path, doc.isDir, doc.size ?: 0, doc.time, blocked = reason)
                    ids[path] = doc.id
                    if (doc.isDir && recursive && reason == null) folders += path to doc.id
                }
            }
            requireAccess()
            entries.values.toList()
        }
    }

    /** All children, or an exception: a provider that is still loading or failed must not look like an empty folder. */
    private fun children(id: String): List<Doc> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        repeat(LOADING_TRIES) {
            val cursor = resolver.query(uri, COLUMNS, null, null, null) ?: throw IOException("The storage did not answer")
            cursor.use { c ->
                c.extras?.getString(DocumentsContract.EXTRA_ERROR)?.let { throw IOException(it) }
                if (c.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) != true) {
                    return buildList(c.count) { while (c.moveToNext()) add(read(c)) }
                }
            }
            Thread.sleep(LOADING_WAIT_MS)
        }
        throw IOException("The storage took too long to list a folder")
    }

    private fun document(id: String): Doc? = try {
        resolver.query(uri(id), COLUMNS, null, null, null)?.use { if (it.moveToFirst()) read(it) else null }
    } catch (_: FileNotFoundException) {
        null
    } catch (_: IllegalArgumentException) {
        null // how the external storage provider reports a missing document
    }

    private fun read(c: android.database.Cursor) = Doc(
        c.getString(0), c.getString(1).orEmpty(), c.getString(2) == Document.MIME_TYPE_DIR,
        if (c.isNull(3)) null else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4), c.getInt(5),
    )

    private fun find(path: String): Doc? {
        val known = ids[path] ?: if (pathLikeIds) childId(rootId, path) else null
        if (known != null) {
            document(known)?.takeIf { path.isEmpty() || it.name == RelPath.name(path) }?.let {
                ids[path] = it.id
                return it
            }
            ids.remove(path)
            if (pathLikeIds) return null
        }
        if (path.isEmpty()) return null
        val parent = find(RelPath.parent(path))?.takeIf { it.isDir } ?: return null
        return children(parent.id).firstOrNull { it.name == RelPath.name(path) }?.also { ids[path] = it.id }
    }

    private fun childId(parent: String, path: String) = if (parent.endsWith(":")) parent + path else "$parent/$path"

    override fun stat(path: String): Entry? = provider(path) {
        find(path)?.let { Entry(path, it.isDir, it.size ?: 0, it.time) }
    }

    override suspend fun <T> reading(path: String, block: suspend (File) -> T): T {
        val copy = stage(path)
        try {
            withContext(Dispatchers.IO) {
                provider(path) {
                    val before = find(path) ?: throw FileNotFoundException(path)
                    requireSpace(before.size ?: 0)
                    resolver.openInputStream(uri(before.id)).use { input ->
                        (input ?: throw IOException("Could not open $path")).let { copy.outputStream().use { out -> it.copyTo(out, BUFFER) } }
                    }
                    val after = find(path)
                    if (after == null || after.time != before.time || copy.length() != after.size) {
                        throw SyncException(ErrorKind.FILE_CHANGED, "$path changed while it was read")
                    }
                    if (before.time > 0) copy.setLastModified(before.time)
                }
            }
            return block(copy)
        } finally {
            discard(copy)
        }
    }

    override fun open(path: String) = provider(path) {
        resolver.openInputStream(uri((find(path) ?: throw FileNotFoundException(path)).id)) ?: throw IOException("Could not open $path")
    }

    // --- Writing --------------------------------------------------------------------------------------------------

    /** Keeps the real name at the end: the engine derives the content type from it. */
    override fun stage(path: String): File = local(path, writing = true) {
        val dir = File(cacheDir, counter.incrementAndGet().toString())
        dir.deleteRecursively()
        if (!dir.mkdirs()) throw IOException("Could not create $dir")
        File(dir, RelPath.name(path))
    }

    override fun discard(staged: File) {
        staged.parentFile?.takeIf { it.parentFile == cacheDir }?.deleteRecursively()
    }

    override fun commit(staged: File, path: String, time: Long): Entry = provider(path, writing = true) {
        val parent = folder(RelPath.parent(path))
        val name = RelPath.name(path)
        val part = create(parent, "application/octet-stream", name + ReservedNames.PART_SUFFIX)
        try {
            resolver.openFileDescriptor(part, "wt").use { fd ->
                val out = java.io.FileOutputStream((fd ?: throw IOException("Could not write $path")).fileDescriptor)
                staged.inputStream().use { it.copyTo(out, BUFFER) }
                out.fd.sync()
            }
            val written = document(DocumentsContract.getDocumentId(part))?.size
            if (written != null && written != staged.length()) throw SyncException(ErrorKind.VERIFY_FAILED, "$path was not written completely")
            // The complete new copy exists, so the old one may go now.
            find(path)?.let { DocumentsContract.deleteDocument(resolver, uri(it.id)) }
            ids.remove(path)
            rename(part, path)
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, part) }
            throw e
        }
        discard(staged)
        stat(path) ?: throw SyncException(ErrorKind.VERIFY_FAILED, "$path disappeared after it was written")
    }

    private fun rename(document: Uri, path: String) {
        val name = RelPath.name(path)
        // A null result means the document keeps its id.
        val renamed = DocumentsContract.renameDocument(resolver, document, name) ?: document
        val id = DocumentsContract.getDocumentId(renamed)
        val actual = document(id)?.name
        if (actual != name) throw SyncException(ErrorKind.INVALID_NAME, "$path: the storage changed the name to $actual")
        ids[path] = id
    }

    private fun create(parentId: String, type: String, name: String): Uri {
        val created = DocumentsContract.createDocument(resolver, uri(parentId), type, name) ?: throw IOException("Could not create $name")
        val actual = document(DocumentsContract.getDocumentId(created))?.name
        if (actual != name) {
            DocumentsContract.deleteDocument(resolver, created)
            throw SyncException(ErrorKind.INVALID_NAME, "$name: the storage changed the name to $actual")
        }
        return created
    }

    /** Id of the folder [path], created if needed. */
    private fun folder(path: String): String {
        find(path)?.let { return if (it.isDir) it.id else throw SyncException(ErrorKind.LOCAL_NOT_WRITABLE, "$path is a file") }
        if (path.isEmpty()) throw SyncException(ErrorKind.LOCAL_FOLDER_MISSING, tree.toString())
        val created = create(folder(RelPath.parent(path)), Document.MIME_TYPE_DIR, RelPath.name(path))
        return DocumentsContract.getDocumentId(created).also { ids[path] = it }
    }

    override fun makeDir(path: String) = provider(path, writing = true) {
        folder(path)
        Unit
    }

    override fun move(from: String, to: String) = provider(from, writing = true) {
        val source = find(from) ?: throw FileNotFoundException(from)
        if (!from.equals(to, ignoreCase = true) && find(to) != null) throw SyncException(ErrorKind.FILE_CHANGED, "$to already exists")
        val sameFolder = RelPath.parent(from) == RelPath.parent(to)
        when {
            sameFolder -> rename(uri(source.id), to)
            source.flags and Document.FLAG_SUPPORTS_MOVE != 0 -> {
                val target = folder(RelPath.parent(to))
                val moved = DocumentsContract.moveDocument(resolver, uri(source.id), uri(folder(RelPath.parent(from))), uri(target))
                    ?: throw IOException("Could not move $from")
                if (RelPath.name(from) != RelPath.name(to)) rename(moved, to) else ids[to] = DocumentsContract.getDocumentId(moved)
            }
            else -> copyAndDelete(source, to)
        }
        ids.remove(from)
        Unit
    }

    private fun copyAndDelete(source: Doc, to: String) {
        val copy = stage(to)
        try {
            requireSpace(source.size ?: 0)
            (resolver.openInputStream(uri(source.id)) ?: throw IOException("Could not open ${source.name}")).use { input ->
                copy.outputStream().use { input.copyTo(it, BUFFER) }
            }
            if (source.size != null && copy.length() != source.size) throw SyncException(ErrorKind.FILE_CHANGED, "${source.name} changed while it was copied")
            commit(copy, to, source.time)
            DocumentsContract.deleteDocument(resolver, uri(source.id))
        } finally {
            discard(copy)
        }
    }

    override fun delete(path: String) = provider(path, writing = true) {
        find(path)?.let {
            // Deleting a folder document removes everything in it, which is never what a file delete meant.
            if (it.isDir) throw SyncException(ErrorKind.FILE_CHANGED, "$path is a folder now")
            DocumentsContract.deleteDocument(resolver, uri(it.id))
        }
        ids.remove(path)
        Unit
    }

    override fun removeEmptyDir(path: String): Boolean = provider(path, writing = true) {
        val doc = find(path) ?: return@provider true
        if (!doc.isDir || children(doc.id).isNotEmpty()) return@provider false
        ids.remove(path)
        DocumentsContract.deleteDocument(resolver, uri(doc.id))
    }

    override fun cleanUp() {
        cacheDir.deleteRecursively()
    }

    /** What matters is the cache: transfers pass through it, and the picked storage does not report its free space. */
    override fun freeBytes(): Long? = (cacheDir.takeIf { it.exists() } ?: cacheDir.parentFile)?.usableSpace?.takeIf { it > 0 }
    override fun fileFor(path: String): File? = null

    private fun requireSpace(size: Long) {
        val free = freeBytes() ?: return
        if (free < size) throw SyncException(ErrorKind.DEVICE_FULL, "Not enough space to prepare the file")
    }

    /** Providers run in other apps and report trouble with whatever exception they like. */
    private inline fun <T> provider(path: String, writing: Boolean = false, block: () -> T): T = try {
        local(path, writing, block)
    } catch (e: IllegalStateException) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        throw SyncException(if (writing) ErrorKind.LOCAL_NOT_WRITABLE else ErrorKind.UNKNOWN, "$path: ${e.message}", e)
    } catch (e: IllegalArgumentException) {
        throw SyncException(ErrorKind.UNKNOWN, "$path: ${e.message}", e)
    } catch (e: UnsupportedOperationException) {
        throw SyncException(ErrorKind.LOCAL_NOT_WRITABLE, "$path: this storage does not support the operation", e)
    }

    private companion object {
        const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"
        const val BUFFER = 256 * 1024
        const val LOADING_TRIES = 20
        const val LOADING_WAIT_MS = 500L
        val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
        )
    }
}
