package dev.hew7.tv.core.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class YouTubeLinkTest {
    private fun url(s: String) = assertIs<UrlCheck.Valid>(ProviderUrl.parse(s)).url
    private val video = YouTubeTarget.Video("dQw4w9WgXcQ")
    private val channel = YouTubeTarget.ChannelLive("UCabcdefghijklmnopqrstuv")

    @Test
    fun videoLinksInEveryShape() {
        for (s in listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ&t=10",
            "https://youtu.be/dQw4w9WgXcQ?si=abc",
            "https://www.youtube.com/live/dQw4w9WgXcQ",
            "https://www.youtube.com/embed/dQw4w9WgXcQ",
            "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ",
        )) assertEquals(video, YouTubeLink.parse(url(s)), s)
    }

    @Test
    fun channelLiveLinks() {
        assertEquals(channel, YouTubeLink.parse(url("https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv/live")))
        assertEquals(channel, YouTubeLink.parse(url("https://www.youtube.com/embed/live_stream?channel=UCabcdefghijklmnopqrstuv")))
    }

    @Test
    fun namedChannelsNeedTheirPage() {
        assertNull(YouTubeLink.parse(url("https://www.youtube.com/@AsianetNews/live")))
        val page = """<html><head><link rel="canonical" href="https://www.youtube.com/watch?v=dQw4w9WgXcQ"></head></html>"""
        val canonical = YouTubeLink.canonical(page)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", canonical)
        assertEquals(video, YouTubeLink.parse(url(canonical!!)))
    }

    @Test
    fun nothingButCheckedIdsGetThrough() {
        // Not YouTube, or ids that don't fit YouTube's format (which could carry markup into the page).
        assertNull(YouTubeLink.parse(url("https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ")))
        assertNull(YouTubeLink.parse(url("https://www.youtube.com/watch?v=dQw4w9WgXcQ%22%3E%3Cscript")))
        assertNull(YouTubeLink.parse(url("https://www.youtube.com/watch?v=short")))
        assertNull(YouTubeLink.parse(url("https://www.youtube.com/channel/notachannel")))
        assertNull(YouTubeLink.canonical("""<link rel="canonical" href="https://evil.example/x">"""))
    }

    @Test
    fun embedAndWatchAddresses() {
        assertEquals(
            "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ?autoplay=1&playsinline=1&controls=0&disablekb=1&fs=0&iv_load_policy=3&rel=0&enablejsapi=1&origin=https://dev.hew7.tv",
            YouTubeLink.embedUrl(video),
        )
        assertEquals("https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv/live", YouTubeLink.watchUrl(channel))
    }
}
