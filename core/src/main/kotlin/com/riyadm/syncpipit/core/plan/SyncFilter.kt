package com.riyadm.syncpipit.core.plan

import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.util.NamePattern
import com.riyadm.syncpipit.core.util.ReservedNames

/** Decides which paths a pair ignores on both sides. */
class SyncFilter(private val pair: FolderPair, settings: AppSettings) {
    private val exclude = NamePattern.parseAll(settings.excludePatterns + pair.excludePatterns)
    private val include = NamePattern.parseAll(pair.includePatterns)

    /** True for names the user never needs to hear about. */
    fun isReserved(path: String) = ReservedNames.isReserved(path)

    fun check(path: String, isDir: Boolean): SkipReason? = when {
        pair.excludeSubfolders && (isDir || '/' in path) -> SkipReason.EXCLUDED
        exclude.any { it.matches(path) } -> SkipReason.EXCLUDED
        pair.excludeHidden && (path.startsWith(".") || "/." in path) -> SkipReason.HIDDEN
        // Folders stay: a file inside may be included even though the folder name is not.
        !isDir && include.isNotEmpty() && include.none { it.matches(path) } -> SkipReason.NOT_INCLUDED
        else -> null
    }
}
