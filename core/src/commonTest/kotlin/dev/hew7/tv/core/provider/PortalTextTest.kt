package dev.hew7.tv.core.provider

import dev.hew7.tv.core.provider.stalker.StalkerClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Provider messages turned into plain lines, and category names tidied for the Adult section. */
class PortalTextTest {
    @Test
    fun messagesLoseTheirMarkupButKeepLines() {
        assertEquals("Dear customer,\nRenew by 5 Dec & save.", StalkerClient.messageText("<b>Dear customer,</b><br/>Renew by 5 Dec &amp; save."))
        assertEquals("Line one\nLine two", StalkerClient.messageText("<p>Line one</p><p>  Line   two </p>"))
        assertNull(StalkerClient.messageText("<br><br>"))
    }

    @Test
    fun episodesComeInWatchingOrder() {
        fun ep(n: Int?) = Episode("e$n", 1, n, "Episode $n", null, null, null, StreamLocator.Stalker(ContentKind.SERIES, "x"))
        val sent = SeriesDetails(Details(null, null, null, null, null, null, null, null, null),
            listOf(Season(2, "Season 2", listOf(ep(2), ep(1))), Season(1, "Season 1", listOf(ep(3), ep(null), ep(1), ep(2)))))
        val ordered = sent.inOrder()
        assertEquals(listOf(1, 2), ordered.seasons.map { it.number })
        assertEquals(listOf(1, 2, 3, null), ordered.seasons.first().episodes.map { it.number })
    }

    @Test
    fun adultWordsLeaveCategoryNames() {
        assertEquals("Asian", AdultCheck.withoutAdultWords("XXX | Asian"))
        assertEquals("Movies", AdultCheck.withoutAdultWords("Movies 18+"))
        assertEquals("EN | Amateur", AdultCheck.withoutAdultWords("Adult: EN | Amateur"))
        // Nothing left: the name stays as it was.
        assertEquals("XXX", AdultCheck.withoutAdultWords("XXX"))
    }
}
