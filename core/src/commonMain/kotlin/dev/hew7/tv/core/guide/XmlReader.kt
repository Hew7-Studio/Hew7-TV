package dev.hew7.tv.core.guide

import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.security.Limits
import okio.Buffer
import okio.BufferedSource
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

/**
 * A deliberately small XML reader for TV guides. It understands elements, attributes, text and
 * CDATA, and nothing else:
 *
 * - DOCTYPE declarations (and any entity definitions inside them) are skipped unread, so a guide
 *   can never make the TV fetch another file (XXE) or expand entities into gigabytes.
 * - Only the five built-in entities and numeric character references are decoded; anything else
 *   is left as literal text.
 * - Tags are capped at [Limits.MAX_TAG_BYTES] and text is only kept when asked for, up to a limit,
 *   so memory use stays small no matter how large or strange the file is.
 */
internal class XmlReader(private val source: BufferedSource) {

    enum class Event { START, END, TEXT, EOF }

    /** Element name for START and END. */
    var name: String = ""
        private set

    /** Attributes of the last START, with entities decoded. */
    val attributes = HashMap<String, String>()

    /** Text for TEXT; only filled when [next] was asked to keep text. */
    var text: String = ""
        private set

    private var pendingEnd: String? = null

    /** Reads the next event. Text is skipped unless [keepText] is more than 0 (bytes to keep). */
    fun next(keepText: Int = 0): Event {
        pendingEnd?.let { pendingEnd = null; name = it; return Event.END }
        while (true) {
            if (source.exhausted()) return Event.EOF
            if (source.buffer.size > 0 && source.buffer[0] != LT) {
                val kept = if (keepText > 0) Buffer() else null
                val found = seek(LT_BYTES, kept, keepText.toLong(), consume = false)
                if (kept != null && kept.size > 0) {
                    text = decodeEntities(kept.readUtf8())
                    return Event.TEXT
                }
                if (!found) return Event.EOF
                continue
            }
            source.skip(1) // '<'
            if (!source.request(1)) return Event.EOF
            when (source.buffer[0]) {
                QUESTION -> seek(PI_END, null, 0) // <?xml ... ?>
                BANG -> {
                    when {
                        startsWith(COMMENT_START) -> { source.skip(COMMENT_START.size.toLong()); seek(COMMENT_END, null, 0) }
                        startsWith(CDATA_START) -> {
                            source.skip(CDATA_START.size.toLong())
                            val kept = if (keepText > 0) Buffer() else null
                            seek(CDATA_END, kept, keepText.toLong())
                            if (kept != null && kept.size > 0) {
                                text = kept.readUtf8() // CDATA is literal: no entity decoding
                                return Event.TEXT
                            }
                        }
                        else -> skipDeclaration() // <!DOCTYPE ...>, never interpreted
                    }
                }
                SLASH -> {
                    source.skip(1)
                    name = readTag().trim()
                    return Event.END
                }
                else -> {
                    var tag = readTag()
                    val selfClosing = tag.endsWith("/")
                    if (selfClosing) tag = tag.dropLast(1)
                    parseTag(tag)
                    if (selfClosing) pendingEnd = name
                    return Event.START
                }
            }
        }
    }

    private fun startsWith(bytes: ByteString): Boolean = source.request(bytes.size.toLong()) && source.rangeEquals(0, bytes)

    /** Reads `name attr="value" ...` up to the closing '>', which may not be inside quotes. */
    private fun readTag(): String {
        var from = 0L
        while (true) {
            val end = source.indexOf(GT, from, Limits.MAX_TAG_BYTES.toLong())
            if (end < 0) throw ProviderException(ProviderError.BAD_RESPONSE)
            val candidate = source.buffer.snapshot(end.toInt()).utf8()
            if (!insideQuotes(candidate)) {
                source.skip(end + 1)
                return candidate
            }
            from = end + 1
        }
    }

    private fun parseTag(tag: String) {
        attributes.clear()
        var i = 0
        while (i < tag.length && !tag[i].isWhitespace()) i++
        name = tag.substring(0, i)
        while (i < tag.length && attributes.size < MAX_ATTRIBUTES) {
            while (i < tag.length && tag[i].isWhitespace()) i++
            val eq = tag.indexOf('=', i)
            if (eq < 0) return
            val key = tag.substring(i, eq).trim()
            var j = eq + 1
            while (j < tag.length && tag[j].isWhitespace()) j++
            if (j >= tag.length) return
            val quote = tag[j]
            if (quote != '"' && quote != '\'') return
            val close = tag.indexOf(quote, j + 1)
            if (close < 0) return
            if (key.isNotEmpty() && key.length <= MAX_ATTRIBUTE_NAME) attributes[key] = decodeEntities(tag.substring(j + 1, close))
            i = close + 1
        }
    }

    /** Skips `<!DOCTYPE ...>` including an internal `[ ... ]` subset, without reading what's in it. */
    private fun skipDeclaration() {
        val gt = source.indexOf(GT, 0, Limits.MAX_TAG_BYTES.toLong())
        val bracket = source.indexOf(OPEN_BRACKET, 0, Limits.MAX_TAG_BYTES.toLong())
        if (bracket >= 0 && (gt < 0 || bracket < gt)) {
            seek(CLOSE_BRACKET_BYTES, null, 0)
        }
        seek(GT_BYTES, null, 0)
    }

    /**
     * Moves past the next [marker] (or up to it, when [consume] is false), copying at most [limit]
     * bytes of what came before into [kept]. Searches in bounded chunks, so a file without the
     * marker can't make it buffer more than [CHUNK] bytes. Returns false if the file ended first.
     */
    private fun seek(marker: ByteString, kept: Buffer?, limit: Long, consume: Boolean = true): Boolean {
        val first = marker[0]
        while (true) {
            val i = source.indexOf(first, 0, CHUNK)
            if (i < 0) {
                if (!source.request(1)) return false
                take(minOf(source.buffer.size, CHUNK), kept, limit)
                continue
            }
            if (!source.request(i + marker.size)) {
                take(source.buffer.size, kept, limit)
                return false
            }
            if (source.rangeEquals(i, marker)) {
                take(i, kept, limit)
                if (consume) source.skip(marker.size.toLong())
                return true
            }
            take(i + 1, kept, limit)
        }
    }

    private fun take(n: Long, kept: Buffer?, limit: Long) {
        if (kept != null && kept.size < limit) {
            val k = minOf(n, limit - kept.size)
            kept.write(source, k)
            source.skip(n - k)
        } else {
            source.skip(n)
        }
    }

    companion object {
        private const val LT = '<'.code.toByte()
        private const val GT = '>'.code.toByte()
        private const val SLASH = '/'.code.toByte()
        private const val BANG = '!'.code.toByte()
        private const val QUESTION = '?'.code.toByte()
        private const val OPEN_BRACKET = '['.code.toByte()
        private val LT_BYTES = "<".encodeUtf8()
        private val GT_BYTES = ">".encodeUtf8()
        private val CLOSE_BRACKET_BYTES = "]".encodeUtf8()
        private val PI_END = "?>".encodeUtf8()
        private val COMMENT_START = "!--".encodeUtf8()
        private val COMMENT_END = "-->".encodeUtf8()
        private val CDATA_START = "![CDATA[".encodeUtf8()
        private val CDATA_END = "]]>".encodeUtf8()
        private const val CHUNK = 64L * 1024
        private const val MAX_ATTRIBUTES = 32
        private const val MAX_ATTRIBUTE_NAME = 64

        private fun insideQuotes(tag: String): Boolean {
            var quote = 0.toChar()
            for (c in tag) {
                if (quote == 0.toChar()) {
                    if (c == '"' || c == '\'') quote = c
                } else if (c == quote) quote = 0.toChar()
            }
            return quote != 0.toChar()
        }

        /** Decodes `&amp; &lt; &gt; &quot; &apos;` and `&#N;` / `&#xN;`. Never recursive. */
        internal fun decodeEntities(s: String): String {
            if ('&' !in s) return s
            val out = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '&') {
                    val semi = s.indexOf(';', i + 1)
                    if (semi in (i + 2)..(i + 10)) {
                        val decoded = entity(s.substring(i + 1, semi))
                        if (decoded != null) {
                            out.append(decoded)
                            i = semi + 1
                            continue
                        }
                    }
                }
                out.append(c)
                i++
            }
            return out.toString()
        }

        private fun entity(body: String): String? = when (body) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            else -> {
                val code = when {
                    body.startsWith("#x") || body.startsWith("#X") -> body.substring(2).toIntOrNull(16)
                    body.startsWith("#") -> body.substring(1).toIntOrNull()
                    else -> null
                }
                if (code == null || code !in 1..0x10FFFF || code in 0xD800..0xDFFF) null
                else if (code < 0x10000) code.toChar().toString()
                else {
                    val v = code - 0x10000
                    charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
                }
            }
        }
    }
}
