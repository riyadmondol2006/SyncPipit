package com.riyadm.syncpipit.ui.settings

enum class NoteKind { HEADING, BULLET, TEXT }

data class NoteLine(val kind: NoteKind, val text: String)

private val link = Regex("""!?\[([^\]]*)]\([^)]*\)""")
private val emphasis = Regex("""(\*\*|__|`)(.+?)\1""")
private val comment = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)

/** Markdown without the marks. Links become their text: the full page is one tap away. */
fun plainNotes(markdown: String, maxLines: Int = 60): List<NoteLine> =
    comment.replace(markdown, "").lineSequence().map(String::trim).filter { it.isNotEmpty() && it.any { c -> c !in "-*_= " } }.map { line ->
        val text = emphasis.replace(link.replace(line, "$1"), "$2")
        when {
            text.startsWith("#") -> NoteLine(NoteKind.HEADING, text.trimStart('#').trim())
            text.length > 2 && text[0] in "-*+" && text[1] == ' ' -> NoteLine(NoteKind.BULLET, text.drop(2).trim())
            else -> NoteLine(NoteKind.TEXT, text)
        }
    }.filter { it.text.isNotEmpty() }.take(maxLines).toList()
