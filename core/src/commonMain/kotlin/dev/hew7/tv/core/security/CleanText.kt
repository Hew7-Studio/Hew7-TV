package dev.hew7.tv.core.security

/**
 * Makes provider text safe to show and store: drops control characters and the invisible
 * direction overrides that can disguise text, collapses whitespace, and caps the length.
 * Returns null when nothing readable is left.
 */
fun cleanText(raw: String?, maxLength: Int = Limits.MAX_NAME_LENGTH): String? {
    if (raw == null) return null
    val out = StringBuilder(minOf(raw.length, maxLength))
    var lastWasSpace = true
    for (ch in raw) {
        if (out.length >= maxLength) break
        when {
            ch.isWhitespace() -> {
                if (!lastWasSpace) { out.append(' '); lastWasSpace = true }
            }
            isHidden(ch) -> Unit
            else -> { out.append(ch); lastWasSpace = false }
        }
    }
    val result = out.toString().trim()
    return result.ifEmpty { null }
}

private fun isHidden(ch: Char): Boolean {
    val c = ch.code
    return c < 0x20 || c in 0x7F..0x9F ||
        c in 0x200B..0x200F || // zero-width characters and direction marks
        c in 0x202A..0x202E || // direction embeddings and overrides
        c in 0x2066..0x2069 || // direction isolates
        c == 0xFEFF || // byte order mark
        c == 0xFFFD
}
