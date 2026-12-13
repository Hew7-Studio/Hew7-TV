package dev.hew7.tv.core.net

import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Source
import okio.buffer

/**
 * Downloads a provider address and hands the body to [read] as a stream, so even a huge playlist
 * is never held in memory whole. Each platform supplies its own (Android uses OkHttp), and must:
 * apply [RequestPolicy] to every request and redirect, and wrap the body in [limit].
 */
interface Fetcher {
    /**
     * When [unpackedMaxBytes] is set, a body that is a gzip file (as TV guides often are) is
     * unpacked before [read] sees it, and the unpacked data is capped at that size as well.
     * [headers] are sent as given (a portal's device identity and session); they may carry secrets,
     * so implementations must never log them.
     */
    suspend fun <T> fetch(
        url: ProviderUrl,
        maxBytes: Long,
        unpackedMaxBytes: Long? = null,
        headers: Map<String, String> = emptyMap(),
        read: (BufferedSource) -> T,
    ): T

    /**
     * Where [url] ends up after its redirects (each hop checked by the policy, as for [fetch]),
     * whatever that page answers; [url] itself when it doesn't redirect. Used to follow a portal
     * address that forwards elsewhere, as a MAG box does.
     */
    suspend fun landing(url: ProviderUrl, headers: Map<String, String> = emptyMap()): ProviderUrl = url
}

/** Ends the download with [ProviderError.TOO_LARGE] once more than [maxBytes] have been read. */
fun limit(source: Source, maxBytes: Long): BufferedSource = LimitedSource(source, maxBytes).buffer()

private class LimitedSource(delegate: Source, private val maxBytes: Long) : ForwardingSource(delegate) {
    private var total = 0L

    override fun read(sink: Buffer, byteCount: Long): Long {
        val n = super.read(sink, byteCount)
        if (n > 0) {
            total += n
            if (total > maxBytes) throw ProviderException(ProviderError.TOO_LARGE)
        }
        return n
    }
}
