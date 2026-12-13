package dev.hew7.tv.core.net

/**
 * Decides whether one request (or one redirect hop) may go out. Every connection the app makes
 * passes through this, so the rules live in one place:
 *
 * - Plain `http` only to hosts the viewer explicitly agreed to use without encryption.
 * - A provider on the internet may not redirect the TV to an address on the home network or the
 *   TV itself (which could poke at a router or other devices). A provider the viewer set up on the
 *   home network, such as a home media server, may of course stay there.
 */
class RequestPolicy(
    private val cleartextAllowedHosts: Set<String>,
    /**
     * True once the viewer agreed to use their provider without encryption: its video and logos often
     * come from other servers, which then may use plain http too.
     */
    private val cleartextEverywhere: Boolean = false,
) {
    fun check(url: ProviderUrl, originHost: String?): Decision {
        if (!url.isSecure && !cleartextEverywhere && url.host !in cleartextAllowedHosts) {
            return Decision.Blocked(BlockReason.NOT_ENCRYPTED)
        }
        if (originHost != null && originHost != url.host && isLocalAddress(url.host) && !isLocalAddress(originHost)) {
            return Decision.Blocked(BlockReason.REDIRECT_TO_LOCAL_NETWORK)
        }
        return Decision.Allowed
    }

    sealed interface Decision {
        data object Allowed : Decision
        data class Blocked(val reason: BlockReason) : Decision
    }

    enum class BlockReason { NOT_ENCRYPTED, REDIRECT_TO_LOCAL_NETWORK }

    companion object {
        /** True for "localhost" and for loopback, private, link-local and unspecified IP literals. */
        fun isLocalAddress(host: String): Boolean {
            val h = host.lowercase()
            if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
            if (h.startsWith("[")) {
                val v6 = h.removePrefix("[").removeSuffix("]")
                if (v6 == "::" || v6 == "::1") return true
                if (v6.startsWith("fe8") || v6.startsWith("fe9") || v6.startsWith("fea") || v6.startsWith("feb")) return true // fe80::/10
                if (v6.startsWith("fc") || v6.startsWith("fd")) return true // fc00::/7
                if (v6.startsWith("::ffff:")) return isLocalAddress(v6.removePrefix("::ffff:"))
                return false
            }
            val parts = h.split('.')
            if (parts.size != 4) return false
            val o = parts.map { p -> p.toIntOrNull()?.takeIf { it in 0..255 && p.all(Char::isDigit) } ?: return false }
            return o[0] == 10 || o[0] == 127 || o[0] == 0 ||
                (o[0] == 172 && o[1] in 16..31) ||
                (o[0] == 192 && o[1] == 168) ||
                (o[0] == 169 && o[1] == 254) ||
                (o[0] == 100 && o[1] in 64..127) // carrier-grade NAT
        }
    }
}
