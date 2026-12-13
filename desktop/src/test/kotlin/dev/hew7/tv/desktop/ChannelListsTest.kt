package dev.hew7.tv.desktop

import dev.hew7.tv.data.AppSettings
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The viewer's own channel lists, favourites' order and channels hidden one by one, as stored. */
class ChannelListsTest {
    private fun settings() = AppSettings(DesktopPrefsFiles(Files.createTempDirectory("hew7-lists-test")))

    @Test
    fun listsAreMadeFilledMovedRenamedAndDeleted() {
        val s = settings()
        val sports = assertNotNull(s.createList("  Sports  ", "c1"))
        assertEquals("Sports", sports.name)
        s.setInList(sports.id, "c2", true)
        s.setInList(sports.id, "c3", true)
        s.setInList(sports.id, "c2", true) // twice: still once, now last
        assertEquals(listOf("c1", "c3", "c2"), s.channelLists().single().channels)
        assertTrue(s.moveInList(sports.id, "c2", -1))
        assertEquals(listOf("c1", "c2", "c3"), s.channelLists().single().channels)
        assertTrue(!s.moveInList(sports.id, "c1", -1)) // already first
        s.renameList(sports.id, "Football")
        assertEquals("Football", s.channelLists().single().name)
        s.setInList(sports.id, "c1", false)
        assertEquals(listOf("c2", "c3"), s.channelLists().single().channels)
        s.deleteList(sports.id)
        assertTrue(s.channelLists().isEmpty())
    }

    @Test
    fun namesAreCleanedAndCapped() {
        val s = settings()
        assertNull(s.createList("   "))
        assertNull(s.createList("\u0000\u0007"))
        val long = assertNotNull(s.createList("x".repeat(200)))
        assertTrue(long.name.length <= AppSettings.MAX_LIST_NAME)
        repeat(AppSettings.MAX_LISTS) { s.createList("List $it") }
        assertEquals(AppSettings.MAX_LISTS, s.channelLists().size)
        assertNull(s.createList("One too many"))
    }

    @Test
    fun oddChannelIdsAreRefused() {
        val s = settings()
        val l = assertNotNull(s.createList("Kids", "a\nb"))
        assertTrue(l.channels.isEmpty())
        s.setInList(l.id, "", true)
        s.setInList(l.id, "x".repeat(500), true)
        assertTrue(s.channelLists().single().channels.isEmpty())
    }

    @Test
    fun favouritesMoveAndChannelsHide() {
        val s = settings()
        listOf("a", "b", "c").forEach { s.setFavourite(it, true) }
        assertTrue(s.moveFavourite("c", -1))
        assertEquals(listOf("a", "c", "b"), s.favouriteChannels())
        s.setChannelHidden("b", true)
        assertEquals(setOf("b"), s.hiddenChannels())
        s.setChannelHidden("b", false)
        assertTrue(s.hiddenChannels().isEmpty())
    }

    @Test
    fun watchLaterKeepsTheNewestFirstAndRefusesBadKeys() {
        val s = settings()
        s.setWatchLater("m:1", true)
        s.setWatchLater("s:2", true)
        s.setWatchLater("m:1", true) // again: moves to the front, still once
        assertEquals(listOf("m:1", "s:2"), s.watchLater())
        s.setWatchLater("x:3", true) // not a film or series
        s.setWatchLater("m:a\nb", true) // a line break would split the stored list
        assertEquals(listOf("m:1", "s:2"), s.watchLater())
        s.setWatchLater("m:1", false)
        assertEquals(listOf("s:2"), s.watchLater())
    }

    @Test
    fun watchedEpisodesAreKeptAndUnmarked() {
        val s = settings()
        s.setWatched(listOf("e:7:1", "e:7:2", "m:9", "s:3", "e:7:\u0000"), true) // episodes and films only, no control characters
        assertEquals(setOf("e:7:1", "e:7:2", "m:9"), s.watched())
        s.setWatched(listOf("e:7:1"), false)
        assertEquals(setOf("e:7:2", "m:9"), s.watched())
    }
}
