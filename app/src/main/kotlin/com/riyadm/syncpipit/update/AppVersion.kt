package com.riyadm.syncpipit.update

/** A release number such as "1.0.42", "v1.0.42" or "1.0.0-dev". A suffix sorts before the plain version. */
data class AppVersion(val parts: List<Int>, val suffix: String) : Comparable<AppVersion> {

    override fun compareTo(other: AppVersion): Int {
        for (i in 0 until maxOf(parts.size, other.parts.size)) {
            val order = parts.getOrElse(i) { 0 }.compareTo(other.parts.getOrElse(i) { 0 })
            if (order != 0) return order
        }
        return when {
            suffix == other.suffix -> 0
            suffix.isEmpty() -> 1
            other.suffix.isEmpty() -> -1
            else -> suffix.compareTo(other.suffix)
        }
    }

    override fun toString() = parts.joinToString(".") + if (suffix.isEmpty()) "" else "-$suffix"

    companion object {
        private val pattern = Regex("""[vV]?(\d{1,9}(?:\.\d{1,9}){0,3})(?:-([0-9A-Za-z.]+))?(?:\+.*)?""")

        fun parse(text: String): AppVersion? {
            val match = pattern.matchEntire(text.trim()) ?: return null
            return AppVersion(match.groupValues[1].split('.').map(String::toInt), match.groupValues[2])
        }
    }
}
