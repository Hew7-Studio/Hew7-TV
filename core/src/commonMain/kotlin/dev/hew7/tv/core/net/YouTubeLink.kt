package dev.hew7.tv.core.net

/** What a YouTube link plays, for YouTube's own embedded player. */
sealed interface YouTubeTarget {
    /** One video or live broadcast. */
    data class Video(val id: String) : YouTubeTarget

    /** Whatever a channel is broadcasting live now. */
    data class ChannelLive(val channelId: String) : YouTubeTarget
}

/**
 * Reads YouTube links, as some playlists carry them in place of a stream. Only the ids are taken
 * from a link, each checked against YouTube's id format, so nothing else from it ever reaches the
 * embedded player's page.
 */
object YouTubeLink {
    /** Where the embedded player says it's shown (the app's own id, as YouTube asks of apps). */
    const val ORIGIN = "https://dev.hew7.tv"

    private val HOSTS = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com",
        "youtu.be", "youtube-nocookie.com", "www.youtube-nocookie.com",
    )
    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
    private val CHANNEL_ID = Regex("UC[A-Za-z0-9_-]{22}")
    private val CANONICAL = Regex("""<link\s+rel="canonical"\s+href="(https://www\.youtube\.com/[^"<>\s]{1,200})"""")

    fun isYouTube(host: String): Boolean = host.lowercase() in HOSTS

    /**
     * The video or channel straight from the address; null when it isn't YouTube, or when only its
     * page says (a youtube.com/@name/live link: see [canonical]).
     */
    fun parse(url: ProviderUrl): YouTubeTarget? {
        if (!isYouTube(url.host)) return null
        val parts = url.path.split('/').filter { it.isNotEmpty() }
        val first = parts.firstOrNull()
        val query = url.full().substringAfter('?', "").ifEmpty { null }
        return when {
            url.host == "youtu.be" -> first?.let(::video)
            first == "watch" -> param(query, "v")?.let(::video)
            first == "embed" && parts.getOrNull(1) == "live_stream" -> param(query, "channel")?.let(::channel)
            first in setOf("live", "embed", "shorts", "v") -> parts.getOrNull(1)?.let(::video)
            first == "channel" -> parts.getOrNull(1)?.let(::channel)
            else -> null
        }
    }

    /** The canonical address in a YouTube page, which names its video or channel. */
    fun canonical(html: String): String? = CANONICAL.find(html)?.groupValues?.get(1)

    /** YouTube's embedded player for [target]. */
    fun embedUrl(target: YouTubeTarget): String {
        // YouTube's own options: no control bar or keyboard (Hew7 TV's controls are used, beside the
        // picture), no annotations.
        val options = "autoplay=1&playsinline=1&controls=0&disablekb=1&fs=0&iv_load_policy=3&rel=0&enablejsapi=1&origin=$ORIGIN"
        return when (target) {
            is YouTubeTarget.Video -> "https://www.youtube-nocookie.com/embed/${target.id}?$options"
            is YouTubeTarget.ChannelLive -> "https://www.youtube.com/embed/live_stream?channel=${target.channelId}&$options"
        }
    }

    /** The same on YouTube itself, for its app or a browser. */
    fun watchUrl(target: YouTubeTarget): String = when (target) {
        is YouTubeTarget.Video -> "https://www.youtube.com/watch?v=${target.id}"
        is YouTubeTarget.ChannelLive -> "https://www.youtube.com/channel/${target.channelId}/live"
    }

    private fun video(id: String) = id.takeIf { VIDEO_ID.matches(it) }?.let { YouTubeTarget.Video(it) }

    private fun channel(id: String) = id.takeIf { CHANNEL_ID.matches(it) }?.let { YouTubeTarget.ChannelLive(it) }

    private fun param(query: String?, name: String): String? =
        query?.split('&')?.firstOrNull { it.substringBefore('=') == name }?.substringAfter('=', "")?.takeIf { it.isNotEmpty() }
}
