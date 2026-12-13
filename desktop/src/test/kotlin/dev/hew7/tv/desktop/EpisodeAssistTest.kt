package dev.hew7.tv.desktop

import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.data.AppSettings
import dev.hew7.tv.player.EpisodeAssist
import dev.hew7.tv.player.PlayItem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Skip Intro is learnt from the viewer's own skips; Next Episode shows at the end. */
class EpisodeAssistTest {
    private val settings = AppSettings(DesktopPrefsFiles(Files.createTempDirectory("hew7-intro-test")))
    private fun episode(id: String) = PlayItem("e:s1:$id", ContentKind.SERIES, "s1", id, "Show", "S1 · E1 · Pilot", null, StreamLocator.Direct((ProviderUrl.parse("https://example.com/$id.mp4") as UrlCheck.Valid).url))
    private val hour = 45 * 60_000L

    @Test
    fun aSkipTheViewerStaysWithIsRememberedForTheSeries() {
        val first = EpisodeAssist(settings, episode("1"), hasNext = true)
        assertNull(first.offer(10_000, hour))
        first.jumped(from = 5_000, to = 95_000, now = 0)
        first.tick(position = 100_000, now = 7_000) // played on from there
        val second = EpisodeAssist(settings, episode("2"), hasNext = true)
        assertEquals(EpisodeAssist.Offer.SKIP_INTRO, second.offer(10_000, hour))
        assertNull(second.offer(93_000, hour)) // nearly there: no button
    }

    @Test
    fun aJumpTheViewerCameBackFromIsNotAnIntro() {
        val a = EpisodeAssist(settings, episode("1"), hasNext = true)
        a.jumped(from = 5_000, to = 95_000, now = 0)
        a.tick(position = 20_000, now = 7_000) // went back
        assertNull(EpisodeAssist(settings, episode("2"), hasNext = true).introEndMs)
    }

    @Test
    fun nextEpisodeShowsInTheLastHalfMinuteOnly() {
        val a = EpisodeAssist(settings, episode("1"), hasNext = true)
        assertEquals(EpisodeAssist.Offer.NEXT, a.offer(hour - 20_000, hour))
        assertNull(a.offer(hour - 60_000, hour))
        assertNull(EpisodeAssist(settings, episode("9"), hasNext = false).offer(hour - 20_000, hour))
    }
}
