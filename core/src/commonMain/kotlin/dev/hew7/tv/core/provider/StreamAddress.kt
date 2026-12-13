package dev.hew7.tv.core.provider

import dev.hew7.tv.core.net.ProviderUrl

/**
 * Builds the address to play an item from. Xtream addresses are put together only at play time,
 * from the encrypted login, so the database never holds a password. Every part is encoded, and the
 * ids and extensions were already restricted to plain characters when the catalog was read.
 */
object StreamAddress {

    fun of(config: ProviderConfig, locator: StreamLocator, liveExtension: String = "ts"): ProviderUrl = when (locator) {
        is StreamLocator.Direct -> locator.url
        // Made by the portal at play time (ProviderLoader.stalkerPlayAddress), never put together here.
        is StreamLocator.Stalker -> throw ProviderException(ProviderError.INVALID_ADDRESS)
        // A file on this device: the player opens it itself, never through the provider.
        is StreamLocator.Recorded -> throw ProviderException(ProviderError.INVALID_ADDRESS)
        is StreamLocator.CatchUp -> when (val live = locator.live) {
            is StreamLocator.Xtream -> CatchUp.xtream(
                config as? ProviderConfig.Xtream ?: throw ProviderException(ProviderError.INVALID_ADDRESS),
                live.streamId, locator.start, locator.stop, locator.zone,
            )
            is StreamLocator.Direct -> locator.rule?.let { CatchUp.playlist(live.url, it, locator.start, locator.stop, System.currentTimeMillis() / 1000) }
                ?: throw ProviderException(ProviderError.INVALID_ADDRESS)
            else -> throw ProviderException(ProviderError.INVALID_ADDRESS)
        }
        is StreamLocator.Xtream -> {
            val xtream = config as? ProviderConfig.Xtream
                ?: throw ProviderException(ProviderError.INVALID_ADDRESS)
            val folder = when (locator.kind) {
                ContentKind.LIVE -> "live"
                ContentKind.MOVIE -> "movie"
                ContentKind.SERIES -> "series"
            }
            val ext = if (locator.kind == ContentKind.LIVE) liveExtension else (locator.extension ?: "mp4")
            require(locator.streamId.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "bad id" }
            require(ext.all { it.isLetterOrDigit() } && ext.length <= 8) { "bad extension" }
            val user = ProviderUrl.encodeQuery(xtream.username.reveal())
            val pass = ProviderUrl.encodeQuery(xtream.password.reveal())
            xtream.server.resolve("/$folder/$user/$pass/${locator.streamId}.$ext")
        }
    }
}
