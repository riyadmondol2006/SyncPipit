package com.riyadm.syncpipit.shortcut

import android.content.Context
import com.riyadm.syncpipit.core.util.RelPath
import com.riyadm.syncpipit.core.util.ReservedNames
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Where shared files go: a folder pair, or a folder on an account when [pairId] is null. */
@Serializable
data class ShareDestination(val pairId: String? = null, val accountId: String? = null, val folder: String = "", val label: String)

/**
 * Files on their way to a destination, copied out of the sharing app because its permission ends with the screen. Each one is
 * deleted as soon as it has arrived, so a restarted job continues with what is left.
 */
class ShareJob private constructor(private val dir: File) {
    val id: String get() = dir.name
    val destination: ShareDestination get() = Json.decodeFromString(File(dir, INFO).readText())
    val files: List<File> get() = File(dir, FILES).listFiles().orEmpty().sortedBy { it.name }

    fun newFile(name: String): File {
        val folder = File(dir, FILES).apply { mkdirs() }
        return File(folder, uniqueName(safeFileName(name)) { File(folder, it).exists() })
    }

    fun setDestination(destination: ShareDestination) = File(dir, INFO).writeText(Json.encodeToString(ShareDestination.serializer(), destination))

    fun delete() {
        dir.deleteRecursively()
    }

    companion object {
        private const val INFO = "destination.json"
        private const val FILES = "files"

        private fun root(context: Context) = File(context.noBackupFilesDir, "share")

        fun create(context: Context) = ShareJob(File(root(context), UUID.randomUUID().toString()).apply { mkdirs() })

        fun find(context: Context, id: String): ShareJob? = ShareJob(File(root(context), id)).takeIf { File(it.dir, INFO).exists() }
    }
}

/** The name comes from another app: it must not leave the folder, and has to be valid on every storage. */
internal fun safeFileName(name: String): String {
    val plain = name.substringAfterLast('/').map { if (it.code < 32 || it.code == 127 || it in "\\:*?\"<>|") '_' else it }.joinToString("").trim().trimEnd('.')
    val dot = plain.lastIndexOf('.').takeIf { it > 0 && plain.length - it <= 12 } ?: plain.length
    var stem = plain.substring(0, dot)
    val extension = plain.substring(dot)
    // 255 bytes is the limit; the rest leaves room for " (12)" and the suffix of an unfinished file.
    while ((stem + extension).toByteArray().size > 220) stem = stem.dropLast(if (stem.last().isLowSurrogate()) 2 else 1)
    val result = stem + extension
    return if (result.isBlank() || ReservedNames.isReserved(result)) "file" else result
}

/** "photo.jpg", "photo (2).jpg", ... whichever is free. */
internal fun uniqueName(name: String, taken: (String) -> Boolean): String =
    if (!taken(name)) name else generateSequence(2) { it + 1 }.map { RelPath.withSuffix(name, " ($it)") }.first { !taken(it) }
