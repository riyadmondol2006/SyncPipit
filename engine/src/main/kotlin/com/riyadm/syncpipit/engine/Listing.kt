package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.plan.Entry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.BufferedReader

/** One line of the engine's listing file, see `entry` in list.go. */
@Serializable
private class ListingLine(
    val p: String,
    val s: Long = 0,
    val t: Long = 0,
    val d: Boolean = false,
    val h: Map<String, String> = emptyMap(),
) {
    fun toEntry(path: String = p) = if (d) Entry(path, true) else Entry(path, false, s, t, h)
}

internal object Listing {
    private val json = Json { ignoreUnknownKeys = true }

    /** Reads line by line, so memory use depends on the entries kept and not on the file. */
    fun parse(reader: BufferedReader, checkActive: () -> Unit = {}): List<Entry> {
        val entries = ArrayList<Entry>()
        reader.forEachLine { line ->
            if (entries.size % 1000 == 0) checkActive()
            entries.add(json.decodeFromString<ListingLine>(line).toEntry())
        }
        return entries
    }

    /** A single item from a reply, under the [path] it was asked for. */
    fun entry(item: JsonObject, path: String): Entry = json.decodeFromJsonElement(ListingLine.serializer(), item).toEntry(path)
}
