package dev.hew7.tv.desktop

import dev.hew7.tv.player.Reconnects
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReconnectsTest {
    @Test
    fun aChannelThatNeverPlayedIsNotReopened() {
        assertFalse(Reconnects().allow())
    }

    @Test
    fun reopensThreeTimesInARowThenGivesUp() {
        val r = Reconnects()
        r.playing()
        repeat(3) { assertTrue(r.allow()) }
        assertFalse(r.allow())
    }

    @Test
    fun playingAgainStartsTheCountAfresh() {
        val r = Reconnects()
        r.playing()
        repeat(3) { r.allow() }
        r.playing()
        assertTrue(r.allow())
    }

    @Test
    fun anotherChannelStartsUnplayed() {
        val r = Reconnects()
        r.playing()
        r.newChannel()
        assertFalse(r.played)
        assertFalse(r.allow())
    }
}
