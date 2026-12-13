package dev.hew7.tv.desktop

import dev.hew7.tv.player.AvDelay
import kotlin.test.Test
import kotlin.test.assertEquals

class AvDelayTest {
    @Test
    fun soundLaterDrawsThePictureAhead() {
        assertEquals(500_000, AvDelay.L500.pictureLeadUs)
        assertEquals(-1_000_000, AvDelay.E1000.pictureLeadUs)
        assertEquals(0, AvDelay.NONE.pictureLeadUs)
    }

    @Test
    fun subtitlesLaterAreDrawnBehindTheSound() {
        assertEquals(-500_000, AvDelay.L500.subtitleLeadUs)
        assertEquals(2_000_000, AvDelay.E2000.subtitleLeadUs)
    }
}
