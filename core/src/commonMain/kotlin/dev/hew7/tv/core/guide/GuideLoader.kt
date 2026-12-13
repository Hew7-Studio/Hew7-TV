package dev.hew7.tv.core.guide

import dev.hew7.tv.core.net.Fetcher
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.security.Limits
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Downloads a provider's TV guide (one or more XMLTV files) into a [GuideSink]. */
class GuideLoader(private val fetcher: Fetcher) {

    /**
     * Reads each source in turn. A source that fails is skipped; if every source fails, the first
     * error is thrown. Programmes are kept only between [keepFrom] and [keepUntil] (Unix seconds).
     */
    suspend fun load(
        sources: List<ProviderUrl>,
        sink: GuideSink,
        keepFrom: Long,
        keepUntil: Long,
        progress: (Int) -> Unit = {},
    ): GuideSummary {
        var channels = 0
        var programmes = 0
        var skipped = 0
        var firstError: ProviderException? = null
        var succeeded = 0
        for (url in sources.take(Limits.MAX_GUIDE_SOURCES)) {
            currentCoroutineContext().ensureActive()
            val parser = XmltvParser(sink, keepFrom, keepUntil) { n -> progress(programmes + n) }
            try {
                fetcher.fetch(url, Limits.MAX_GUIDE_DOWNLOAD_BYTES, unpackedMaxBytes = Limits.MAX_GUIDE_BYTES) { parser.parse(it) }
                succeeded++
            } catch (e: ProviderException) {
                if (firstError == null) firstError = e
            }
            // Whatever a failed source managed to send before failing is still usable.
            channels += parser.channelCount
            programmes += parser.programmes
            skipped += parser.skipped
        }
        if (succeeded == 0 && programmes == 0) firstError?.let { throw it }
        return GuideSummary(channels, programmes, skipped)
    }
}
