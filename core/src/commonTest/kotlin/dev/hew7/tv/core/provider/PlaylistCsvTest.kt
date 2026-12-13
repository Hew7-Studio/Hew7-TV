package dev.hew7.tv.core.provider

import dev.hew7.tv.core.provider.m3u.PlaylistCsv
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaylistCsvTest {
    @Test
    fun headerWithNameAndLink() {
        val csv = "Country,Channels,Playlist\nUnited Kingdom,295,https://example.org/uk.m3u\nIndia,1200,https://example.org/in.m3u\n"
        assertEquals(
            listOf(PlaylistCsv.Entry("United Kingdom", "https://example.org/uk.m3u"), PlaylistCsv.Entry("India", "https://example.org/in.m3u")),
            PlaylistCsv.parse(csv),
        )
    }

    @Test
    fun noHeaderAndQuotedNames() {
        val csv = "\"News, World\",https://a.example/news.m3u\r\nSports,https://a.example/sports.m3u"
        assertEquals(listOf("News, World", "Sports"), PlaylistCsv.parse(csv).map { it.name })
    }

    @Test
    fun linksOnlySemicolonsAndDuplicates() {
        val csv = "url\nhttps://a.example/1.m3u\nhttps://a.example/1.m3u\nhttps://a.example/2.m3u"
        val got = PlaylistCsv.parse(csv)
        assertEquals(2, got.size)
        assertTrue(got.all { it.name == null })
        assertEquals(1, PlaylistCsv.parse("name;link\nOne;https://b.example/x.m3u").size)
    }

    @Test
    fun ignoresRowsWithoutAWebLink() {
        val csv = "name,link\nLocal,file:///etc/passwd\nJs,javascript:alert(1)\nOk,https://c.example/ok.m3u\n,\n"
        assertEquals(listOf("https://c.example/ok.m3u"), PlaylistCsv.parse(csv).map { it.link })
    }

    @Test
    fun namesAreCleanedAndShortened() {
        val long = "A".repeat(80)
        val got = PlaylistCsv.parse("name,url\n\"  Two   spaces\u0007 \",https://d.example/a.m3u\n$long,https://d.example/b.m3u")
        assertEquals("Two spaces", got[0].name)
        assertEquals(40, got[1].name!!.length)
    }

    @Test
    fun emptyOrHeaderOnly() {
        assertEquals(emptyList(), PlaylistCsv.parse(""))
        assertEquals(emptyList(), PlaylistCsv.parse("name,url\n"))
    }
}
