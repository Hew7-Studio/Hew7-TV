package dev.hew7.tv.desktop

import dev.hew7.tv.core.provider.CatalogItem
import dev.hew7.tv.core.provider.Category
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.LoadSummary
import dev.hew7.tv.core.provider.AdultCheck
import dev.hew7.tv.data.CatalogDb
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A portal's films kept a page at a time: counts, where paging got to, series under Series, adult locks. */
class PortalPagesTest {
    private fun film(id: String, kind: ContentKind = ContentKind.MOVIE) = CatalogItem(kind, id, "Title $id", null, null, "5", null, null, null, null)

    @Test
    fun portalGuideIsMatchedToItsChannelById() {
        val db = CatalogDb(DesktopSqlFiles(Files.createTempDirectory("hew7-portal-guide")))
        db.beginReplace().apply {
            category(Category(ContentKind.LIVE, "10", "News", 0))
            item(CatalogItem(ContentKind.LIVE, "101", "City News", null, null, "10", null, null, null, null))
            commit(LoadSummary(1, 0, 0, 1, 0, null), "test", insecure = false)
        }
        val now = System.currentTimeMillis() / 1000
        db.beginGuide().apply {
            channelName("portal:101", "portal:101")
            programme(dev.hew7.tv.core.guide.Programme("portal:101", now - 60, now + 3600, "Evening News", null))
            commit(dev.hew7.tv.core.guide.GuideSummary(0, 1, 0))
        }
        assertEquals("Evening News", db.nowAndNext("101", now).first().title)
    }

    @Test
    fun portalSectionCountsSayWhenMoreIsToCome() {
        val db = CatalogDb(DesktopSqlFiles(Files.createTempDirectory("hew7-counts")))
        db.beginReplace().apply {
            category(Category(ContentKind.LIVE, "10", "News", 0))
            category(Category(ContentKind.LIVE, "radio", "Radio", 1))
            item(CatalogItem(ContentKind.LIVE, "c1", "City News", null, null, "10", null, null, null, null))
            item(CatalogItem(ContentKind.LIVE, "r1", "Jazz FM", null, null, "radio", null, null, null, null))
            category(Category(ContentKind.MOVIE, "5", "Films", 2))
            commit(LoadSummary(2, 0, 0, 3, 0, null), "test", insecure = false)
        }
        db.markPortalCategories()
        db.addPage(ContentKind.MOVIE, "5", listOf(film("1")), total = 40, next = 2)
        val counts = db.portalCounts("radio")
        assertEquals(1, counts.tv)
        assertEquals(1, counts.radio)
        assertEquals(40, counts.videoClub)
        assertTrue(counts.videoClubMore, "pages still to come: shown with +")
        db.addPage(ContentKind.MOVIE, "5", emptyList(), total = 40, next = 0)
        assertTrue(!db.portalCounts("radio").videoClubMore)
    }

    @Test
    fun pagesAddUpAndRememberWhereTheyGot() {
        val db = CatalogDb(DesktopSqlFiles(Files.createTempDirectory("hew7-pages")))
        db.beginReplace().apply {
            category(Category(ContentKind.MOVIE, "5", "Films", 0))
            category(Category(ContentKind.MOVIE, "9", "Late", 1, adult = true))
            commit(LoadSummary(0, 0, 0, 2, 0, null), "test", insecure = false)
        }
        db.markPortalCategories()
        // Never asked for: page 1 next, count unknown, and the category is still listed.
        assertEquals(1, db.paging(ContentKind.MOVIE, "5")?.next)
        assertTrue(db.categoryRows(ContentKind.MOVIE).all { it.keep && it.count == 0 })

        db.addPage(ContentKind.MOVIE, "5", listOf(film("1"), film("2", ContentKind.SERIES)), total = 40, next = 2)
        // The portal's own count shows before every page is in.
        assertEquals(40, db.categoryRows(ContentKind.MOVIE).first { it.id == "5" }.count)
        assertTrue(!db.categoryRows(ContentKind.MOVIE).first { it.id == "5" }.keep)
        assertEquals(2, db.paging(ContentKind.MOVIE, "5")?.next)
        // A series met in a films category shows under Series too, with that category's name.
        assertEquals("Films", db.categoryRows(ContentKind.SERIES).first { it.id == "5" }.name)
        assertEquals(listOf("2"), db.vodItems(ContentKind.SERIES, "5").map { it.id })

        db.addPage(ContentKind.MOVIE, "5", listOf(film("3")), total = 40, next = 0)
        assertEquals(0, db.paging(ContentKind.MOVIE, "5")?.next, "no more pages")
        assertEquals(setOf("1", "3"), db.vodItems(ContentKind.MOVIE, "5").map { it.id }.toSet())

        // Marked for adults (or named so) and sorted after the rest.
        assertEquals(setOf("${ContentKind.MOVIE.ordinal}:9"), db.adultKeys())
        assertEquals("9", db.categoryRows(ContentKind.MOVIE).last().id)
    }

    @Test
    fun adultCategoriesAreSpottedByName() {
        for (name in listOf("XXX Movies", "Adult", "ADULTS | Live", "18+ Channels", "Movies +18", "Erotic", "For Adults Only")) assertTrue(AdultCheck.looksAdult(name), name)
        for (name in listOf("Middlesex News", "Essex", "Kids", "Adulting Comedy", "Top 18 Films", "Box Office 2018")) assertTrue(!AdultCheck.looksAdult(name), name)
        // A category named for adults is marked even when the provider didn't say so.
        val db = CatalogDb(DesktopSqlFiles(Files.createTempDirectory("hew7-adult-name")))
        db.beginReplace().apply {
            category(Category(ContentKind.LIVE, "1", "XXX Live", 0))
            category(Category(ContentKind.LIVE, "2", "News", 1))
            commit(LoadSummary(0, 0, 0, 2, 0, null), "test", insecure = false)
        }
        assertEquals(setOf("${ContentKind.LIVE.ordinal}:1"), db.adultKeys())
    }
}
