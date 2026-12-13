package dev.hew7.tv.core.provider.m3u

/**
 * Reads a list of playlists from a CSV file (as published on GitHub and elsewhere): one playlist per
 * row, its link in one column and, optionally, a name in another. Works with or without a header row
 * and with comma, semicolon or tab separators. Only the text is read here; the links are checked
 * like any typed playlist link before anything is fetched from them.
 */
object PlaylistCsv {
    /** A playlist found in the list: [link] as written (checked later), [name] if the list gives one. */
    data class Entry(val name: String?, val link: String)

    /** Longest list read; a larger file is cut off here. */
    const val MAX_CHARS = 256 * 1024
    /** Most rows looked at. */
    const val MAX_ROWS = 2000
    private const val MAX_NAME = 40
    private const val MAX_LINK = 2048

    private val NAME_HEADERS = listOf("name", "title", "playlist", "channel", "country", "language", "category", "group")
    private val LINK_HEADERS = listOf("url", "link", "m3u", "playlist url", "address", "source")

    fun parse(text: String): List<Entry> {
        val rows = rows(text.take(MAX_CHARS)).take(MAX_ROWS).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) return emptyList()
        // A first row with no link in it is a header naming the columns.
        val header = rows.first().takeIf { r -> r.none(::isLink) }?.map { it.trim().lowercase() }
        val body = if (header != null) rows.drop(1) else rows
        val linkCol = header?.indexOfFirst { h -> LINK_HEADERS.any { h == it || h.startsWith("$it ") || h.endsWith(" $it") } }?.takeIf { it >= 0 }
        val nameCol = header?.indexOfFirst { h -> NAME_HEADERS.any { h == it || h.startsWith(it) } }?.takeIf { it >= 0 && it != linkCol }
        val seen = HashSet<String>()
        return body.mapNotNull { r ->
            val link = (linkCol?.let { r.getOrNull(it) }?.takeIf(::isLink) ?: r.firstOrNull(::isLink))?.trim() ?: return@mapNotNull null
            if (link.length > MAX_LINK || !seen.add(link)) return@mapNotNull null
            val name = (nameCol?.let { r.getOrNull(it) } ?: r.firstOrNull { it.isNotBlank() && !isLink(it) })
                ?.let(::cleanName)?.takeIf { it.isNotEmpty() }
            Entry(name, link)
        }
    }

    private fun isLink(cell: String): Boolean {
        val t = cell.trim()
        return t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true)
    }

    private fun cleanName(text: String) = text.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)

    /** Splits [text] into rows of cells, honouring double quotes ("a, b" and "" inside quotes). */
    private fun rows(text: String): List<List<String>> {
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        val sep = listOf(',', ';', '\t').maxBy { c -> firstLine.count { it == c } }
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == sep -> { row += cell.toString(); cell.clear() }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && text.getOrNull(i + 1) == '\n') i++
                    row += cell.toString(); cell.clear()
                    out += row; row = ArrayList()
                    if (out.size >= MAX_ROWS) return out
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); out += row }
        return out
    }
}
