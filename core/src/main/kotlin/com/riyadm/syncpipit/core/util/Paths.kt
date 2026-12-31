package com.riyadm.syncpipit.core.util

/** Names the app reserves inside synced folders. Neither is ever synced. */
object ReservedNames {
    /** Holds files that sync deleted or replaced, one folder per run date. */
    const val TRASH_DIR = ".syncpipit-trash"

    /** Suffix of a download that is not finished yet. */
    const val PART_SUFFIX = ".syncpipit-part"
    private val enginePartial = Regex(".*\\.[0-9a-f]{8}\\.partial")

    fun isReserved(path: String): Boolean {
        val name = path.substringAfterLast('/')
        // At any depth: a pair's folder can lie inside another pair's folder, trash included.
        return name.endsWith(PART_SUFFIX) || enginePartial.matches(name) || path.split('/').any { it == TRASH_DIR }
    }
}

object RelPath {
    fun parent(path: String): String = path.substringBeforeLast('/', "")
    fun name(path: String): String = path.substringAfterLast('/')
    fun join(parent: String, name: String): String = if (parent.isEmpty()) name else "$parent/$name"

    /** "a/b/c" -> "a", "a/b". */
    fun ancestors(path: String): Sequence<String> = sequence {
        var i = path.indexOf('/')
        while (i >= 0) {
            yield(path.substring(0, i))
            i = path.indexOf('/', i + 1)
        }
    }

    /** Whether Android's shared storage accepts this file or folder name. */
    fun isValidOnDevice(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." && name.none { it in "\\:*?\"<>|" || it.code < 32 || it.code == 127 } &&
            name.toByteArray().size <= 255

    /** "photo.jpg" + " (2)" -> "photo (2).jpg". */
    fun withSuffix(path: String, suffix: String): String {
        val name = name(path)
        val dot = name.lastIndexOf('.')
        val renamed = if (dot > 0) name.substring(0, dot) + suffix + name.substring(dot) else name + suffix
        return join(parent(path), renamed)
    }
}
