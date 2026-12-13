package dev.hew7.tv.core.net

import dev.hew7.tv.core.security.Limits

/**
 * A web address that passed Hew7 TV's strict checks: `http` or `https` only, a real host name or IP
 * address, no hidden login part (`user@host`), no fragment, plain ASCII, and a bounded length.
 * Anything else (file:, content:, javascript:, rtmp: …) is rejected before the app ever uses it.
 *
 * [toString] shows only the server, because provider addresses often carry the login in the query or path;
 * [full] is the deliberate way to get the whole address for an actual request.
 */
class ProviderUrl private constructor(
    val scheme: String,
    /** Lower-case host name or IP address; IPv6 addresses keep their brackets. */
    val host: String,
    val port: Int?,
    /** Empty, or starts with "/". */
    val path: String,
    private val query: String?,
) {
    val isSecure: Boolean get() = scheme == "https"

    val hasQuery: Boolean get() = query != null

    /** scheme://host[:port], the part that identifies the server. */
    val origin: String get() = "$scheme://$host" + (port?.let { ":$it" } ?: "")

    /** The complete address, query included. It may contain credentials: never log or display it. */
    fun full(): String = origin + path + (query?.let { "?$it" } ?: "")

    /**
     * An address under this one, e.g. an API call on an Xtream server: [subPath] is appended to this
     * path, and [params] become a freshly encoded query (this address's own query is dropped).
     */
    fun resolve(subPath: String, params: List<Pair<String, String>> = emptyList()): ProviderUrl {
        require(subPath.startsWith("/")) { "subPath must start with /" }
        val q = params.joinToString("&") { (k, v) -> encodeQuery(k) + "=" + encodeQuery(v) }.ifEmpty { null }
        return ProviderUrl(scheme, host, port, path.trimEnd('/') + subPath, q)
    }

    /**
     * The same server at [newPath] from its root (not under this path), with [params] as the query.
     * [newPath] must be a plain path (no query, fragment or spaces); portal API addresses use this.
     */
    fun at(newPath: String, params: List<Pair<String, String>> = emptyList()): ProviderUrl {
        require(newPath.startsWith("/") && newPath.all(::isPathChar) && !newPath.contains("..")) { "bad path" }
        val q = params.joinToString("&") { (k, v) -> encodeQuery(k) + "=" + encodeQuery(v) }.ifEmpty { null }
        return ProviderUrl(scheme, host, port, newPath, q)
    }

    /** The same address on [newPort] (the scheme's own port leaves it out). */
    fun withPort(newPort: Int): ProviderUrl {
        require(newPort in 1..65535) { "bad port" }
        val default = (scheme == "https" && newPort == 443) || (scheme == "http" && newPort == 80)
        return ProviderUrl(scheme, host, if (default) null else newPort, path, query)
    }

    /** The same address over http, for a provider the viewer explicitly agreed to use without encryption. */
    fun asInsecure(): ProviderUrl = ProviderUrl("http", host, if (port == 443) null else port, path, query)

    // Only the server: logins can sit in the query (M3U) or in the path (Xtream streams).
    override fun toString(): String = origin + (if (path.isNotEmpty() || query != null) "/…" else "")

    override fun equals(other: Any?): Boolean = other is ProviderUrl && other.full() == full()

    override fun hashCode(): Int = full().hashCode()

    companion object {
        /**
         * Checks [input]. When it has no scheme and [defaultScheme] is given, that scheme is assumed
         * (Hew7 TV assumes https, so typing just a host name is safe by default).
         */
        fun parse(input: String, defaultScheme: String? = null): UrlCheck {
            val text = input.trim()
            if (text.isEmpty()) return UrlCheck.Invalid(UrlProblem.EMPTY)
            if (text.length > Limits.MAX_URL_LENGTH) return UrlCheck.Invalid(UrlProblem.TOO_LONG)
            if (text.any { it.code <= 0x20 || it.code >= 0x7F }) return UrlCheck.Invalid(UrlProblem.BAD_CHARACTERS)

            val sep = text.indexOf("://")
            val scheme: String
            val rest: String
            if (sep < 0) {
                if (defaultScheme == null) return UrlCheck.Invalid(UrlProblem.UNSUPPORTED_SCHEME)
                if (text.contains(':') && !text.substringBefore('/').let(::looksLikeHostPort)) {
                    return UrlCheck.Invalid(UrlProblem.UNSUPPORTED_SCHEME)
                }
                scheme = defaultScheme
                rest = text
            } else {
                scheme = text.substring(0, sep).lowercase()
                rest = text.substring(sep + 3)
            }
            if (scheme != "http" && scheme != "https") return UrlCheck.Invalid(UrlProblem.UNSUPPORTED_SCHEME)
            if (rest.contains('#')) return UrlCheck.Invalid(UrlProblem.BAD_CHARACTERS)

            val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' }.let { if (it < 0) rest.length else it }
            val authority = rest.substring(0, authorityEnd)
            if (authority.contains('@')) return UrlCheck.Invalid(UrlProblem.EMBEDDED_LOGIN)

            val hostPart: String
            val portPart: String?
            if (authority.startsWith("[")) {
                val close = authority.indexOf(']')
                if (close < 0) return UrlCheck.Invalid(UrlProblem.BAD_HOST)
                hostPart = authority.substring(0, close + 1)
                val after = authority.substring(close + 1)
                portPart = when {
                    after.isEmpty() -> null
                    after.startsWith(":") -> after.substring(1)
                    else -> return UrlCheck.Invalid(UrlProblem.BAD_HOST)
                }
            } else {
                val colon = authority.lastIndexOf(':')
                hostPart = if (colon < 0) authority else authority.substring(0, colon)
                portPart = if (colon < 0) null else authority.substring(colon + 1)
            }

            val host = hostPart.lowercase()
            if (!isValidHost(host)) return UrlCheck.Invalid(UrlProblem.BAD_HOST)

            val port = when (portPart) {
                null -> null
                else -> portPart.toIntOrNull()?.takeIf { it in 1..65535 && portPart.all(Char::isDigit) }
                    ?: return UrlCheck.Invalid(UrlProblem.BAD_PORT)
            }

            val pathAndQuery = rest.substring(authorityEnd)
            val qMark = pathAndQuery.indexOf('?')
            val path = if (qMark < 0) pathAndQuery else pathAndQuery.substring(0, qMark)
            val query = if (qMark < 0) null else pathAndQuery.substring(qMark + 1).ifEmpty { null }
            if (!path.all(::isPathChar) || !validPercent(path)) return UrlCheck.Invalid(UrlProblem.BAD_CHARACTERS)
            if (query != null && (!query.all { isPathChar(it) || it == '?' } || !validPercent(query))) {
                return UrlCheck.Invalid(UrlProblem.BAD_CHARACTERS)
            }

            return UrlCheck.Valid(ProviderUrl(scheme, host, port, path, query))
        }

        private fun looksLikeHostPort(s: String): Boolean {
            val colon = s.lastIndexOf(':')
            return colon > 0 && s.substring(colon + 1).let { p -> p.isNotEmpty() && p.all(Char::isDigit) }
        }

        internal fun isValidHost(host: String): Boolean {
            if (host.isEmpty() || host.length > 253) return false
            if (host.startsWith("[")) {
                val inner = host.removePrefix("[").removeSuffix("]")
                return host.endsWith("]") && inner.length in 2..45 && inner.contains(':') &&
                    inner.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }
            }
            val labels = host.split('.')
            return labels.all { label ->
                label.length in 1..63 &&
                    label.first() != '-' && label.last() != '-' &&
                    label.all { it in 'a'..'z' || it.isDigit() || it == '-' }
            }
        }

        // RFC 3986 unreserved, sub-delims, ':', '@', '/', '%' (checked separately).
        private fun isPathChar(c: Char): Boolean =
            c in 'a'..'z' || c in 'A'..'Z' || c.isDigit() || c in "-._~!$&'()*+,;=:@/%"

        private fun validPercent(s: String): Boolean {
            var i = 0
            while (i < s.length) {
                if (s[i] == '%') {
                    if (i + 2 >= s.length || !isHex(s[i + 1]) || !isHex(s[i + 2])) return false
                    i += 3
                } else i++
            }
            return true
        }

        private fun isHex(c: Char) = c.isDigit() || c in 'a'..'f' || c in 'A'..'F'

        /** Percent-encodes everything except RFC 3986 unreserved characters, as UTF-8. */
        fun encodeQuery(value: String): String {
            val sb = StringBuilder()
            for (b in value.encodeToByteArray()) {
                val c = b.toInt() and 0xFF
                val ch = c.toChar()
                if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "-._~") sb.append(ch)
                else {
                    sb.append('%')
                    sb.append(HEX[c shr 4])
                    sb.append(HEX[c and 0xF])
                }
            }
            return sb.toString()
        }

        private const val HEX = "0123456789ABCDEF"
    }
}

sealed interface UrlCheck {
    data class Valid(val url: ProviderUrl) : UrlCheck
    data class Invalid(val problem: UrlProblem) : UrlCheck
}

enum class UrlProblem {
    EMPTY, TOO_LONG, BAD_CHARACTERS, UNSUPPORTED_SCHEME, EMBEDDED_LOGIN, BAD_HOST, BAD_PORT,
}
