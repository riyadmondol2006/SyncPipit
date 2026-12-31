package com.riyadm.syncpipit.core.util

import java.time.Instant
import java.time.ZoneId

/** Turns "{yyyy}/{MM}" into "2026/12". */
object DateFolders {
    val TOKENS = listOf("yyyy", "yy", "MM", "dd", "HH")
    private val token = Regex("\\{([A-Za-z]+)\\}")

    fun isValid(template: String): Boolean {
        val names = token.findAll(template).map { it.groupValues[1] }.toList()
        val rest = token.replace(template, "x")
        return names.isNotEmpty() && names.all { it in TOKENS } && rest.none { it in "{}\\:*?\"<>|" } &&
            rest.trim('/').split('/').none { it.isBlank() || it == "." || it == ".." }
    }

    fun format(template: String, time: Long, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(time).atZone(zone)
        return token.replace(template.trim('/')) {
            when (it.groupValues[1]) {
                "yyyy" -> "%04d".format(java.util.Locale.ROOT, t.year)
                "yy" -> "%02d".format(java.util.Locale.ROOT, t.year % 100)
                "MM" -> "%02d".format(java.util.Locale.ROOT, t.monthValue)
                "dd" -> "%02d".format(java.util.Locale.ROOT, t.dayOfMonth)
                "HH" -> "%02d".format(java.util.Locale.ROOT, t.hour)
                else -> it.value
            }
        }
    }
}
