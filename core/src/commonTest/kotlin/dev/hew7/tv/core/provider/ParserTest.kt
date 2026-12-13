package dev.hew7.tv.core.provider

import dev.hew7.tv.core.provider.m3u.M3uParser
import dev.hew7.tv.core.provider.xtream.XtreamParser
import dev.hew7.tv.core.security.Limits
import dev.hew7.tv.core.security.cleanText
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class Collect : CatalogSink {
    val categories = mutableListOf<Category>()
    val items = mutableListOf<CatalogItem>()
    override fun category(category: Category) { categories += category }
    override fun item(item: CatalogItem) { items += item }
}

private fun src(text: String) = Buffer().writeUtf8(text)

class M3uParserTest {

    @Test
    fun readsEntriesGroupsAndKinds() {
        val sink = Collect()
        val p = M3uParser(sink)
        p.parse(src(
            "﻿#EXTM3U x-tvg-url=\"https://epg\"\r\n" +
                "#EXTINF:-1 tvg-id=\"news.uk\" tvg-chno=\"101\" tvg-logo=\"https://img/cn.png\" group-title=\"News, UK\",City News\r\n" +
                "#EXTVLCOPT:http-user-agent=Evil\n" +
                "https://s.example.com/live/u/p/1.ts\n" +
                "#EXTINF:-1 group-title=\"Films\",Paper Planes\n" +
                "https://s.example.com/movie/u/p/7.mkv\n" +
                "#EXTINF:-1,Episode 1\n#EXTGRP:Harbor Police\n" +
                "https://s.example.com/series/u/p/9.mp4\n",
        ))
        assertEquals(3, sink.items.size)
        val news = sink.items[0]
        assertEquals("City News", news.name)
        assertEquals(101, news.number)
        assertEquals("news.uk", news.epgId)
        assertEquals("https://img/cn.png", news.image)
        assertEquals("News, UK", news.categoryId)
        assertEquals(ContentKind.LIVE, news.kind)
        assertEquals(ContentKind.MOVIE, sink.items[1].kind)
        assertEquals(ContentKind.SERIES, sink.items[2].kind)
        assertEquals("Harbor Police", sink.items[2].categoryId)
        assertEquals(0, p.skipped)
        assertEquals(3, sink.categories.size)
    }

    @Test
    fun skipsUnsafeOrBrokenEntries() {
        val sink = Collect()
        val p = M3uParser(sink)
        p.parse(src(
            "#EXTM3U\n" +
                "#EXTINF:-1 tvg-logo=\"javascript:alert(1)\",Bad logo\nhttps://ok.example.com/a.ts\n" +
                "#EXTINF:-1,Local file\nfile:///sdcard/x.ts\n" +
                "#EXTINF:-1,Rtmp\nrtmp://x/live\n" +
                "#EXTINF:-1,Login in address\nhttps://u:p@evil.com/a.ts\n" +
                "#EXTINF:-1,No address\n" +
                "#EXTINF:-1,‮evil‬ Name\nhttps://ok.example.com/b.ts\n",
        ))
        assertEquals(2, sink.items.size)
        assertNull(sink.items[0].image)
        assertEquals("evil Name", sink.items[1].name)
        assertEquals(4, p.skipped)
    }

    @Test
    fun rejectsSomethingThatIsNotAPlaylist() {
        val e = assertFailsWith<ProviderException> { M3uParser(Collect()).parse(src("<html>Login page</html>")) }
        assertEquals(ProviderError.NOT_A_PLAYLIST, e.error)
    }

    @Test
    fun stopsOnAnAbsurdlyLongLine() {
        val e = assertFailsWith<ProviderException> {
            M3uParser(Collect()).parse(src("#EXTM3U\n" + "a".repeat(Limits.MAX_LINE_BYTES + 10) + "\n"))
        }
        assertEquals(ProviderError.BAD_RESPONSE, e.error)
    }

    @Test
    fun idsAreStableAndDontExposeTheAddress() {
        val a = Collect().also { M3uParser(it).parse(src("#EXTM3U\n#EXTINF:-1,A\nhttps://x.com/live/user/pass/1.ts\n")) }
        val b = Collect().also { M3uParser(it).parse(src("#EXTM3U\n#EXTINF:-1,A\nhttps://x.com/live/user/pass/1.ts\n")) }
        assertEquals(a.items[0].id, b.items[0].id)
        assertTrue(!a.items[0].id.contains("pass"))
    }

    @Test
    fun extinfQuotedCommasStayInAttributes() {
        val (attrs, title) = M3uParser.parseExtinfParts("#EXTINF:-1 group-title=\"A, B\" tvg-name=\"X\",The Title, with comma")
        assertEquals("A, B", attrs["group-title"])
        assertEquals("The Title, with comma", title)
    }
}

class XtreamParserTest {

    @Test
    fun readsAddedDates() {
        val sink = Collect()
        XtreamParser.items(
            ContentKind.MOVIE,
            src("""[{"name":"New","stream_id":1,"added":"1761600000"},{"name":"Bad","stream_id":2,"added":"99"},{"name":"None","stream_id":3}]"""),
            sink,
        ) {}
        XtreamParser.items(ContentKind.SERIES, src("""[{"name":"S","series_id":4,"last_modified":1761000000}]"""), sink) {}
        assertEquals(listOf(1_761_600_000L, null, null, 1_761_000_000L), sink.items.map { it.added })
    }

    @Test
    fun readsCategoryParents() {
        val sink = Collect()
        XtreamParser.categories(
            ContentKind.LIVE,
            src("""[{"category_id":"1","category_name":"Sports","parent_id":0},
                   {"category_id":"2","category_name":"Football","parent_id":"1"},
                   {"category_id":"3","category_name":"Self","parent_id":"3"},
                   {"category_id":"4","category_name":"None"}]"""),
            sink,
        )
        assertEquals(listOf(null, "1", null, null), sink.categories.map { it.parentId })
    }

    @Test
    fun readsLenientLists() {
        val sink = Collect()
        val (ok, bad) = XtreamParser.items(
            ContentKind.LIVE,
            src("""[{"num":"1","name":"City News","stream_id":101,"stream_icon":"https://i/x.png","epg_channel_id":"news","category_id":"5"},
                   {"num":2,"name":null,"stream_id":"102"},
                   {"name":"No id"},
                   {"name":"Bad id","stream_id":"1/../../x"},
                   {"name":"Sports","stream_id":"103","stream_icon":"http://u:p@evil/x.png"}, 5, "x"]"""),
            sink,
        ) {}
        assertEquals(2, ok)
        assertEquals(3, bad)
        val first = sink.items[0]
        assertEquals("101", first.id)
        assertEquals(1, first.number)
        assertEquals(StreamLocator.Xtream(ContentKind.LIVE, "101", null), first.stream)
        assertNull(sink.items[1].image)
    }

    @Test
    fun seriesHaveNoStreamYet() {
        val sink = Collect()
        XtreamParser.items(ContentKind.SERIES, src("""[{"series_id":"9","name":"Harbor Police","cover":"https://c/p.jpg","year":"2021"}]"""), sink) {}
        assertNull(sink.items[0].stream)
        assertEquals("2021", sink.items[0].year)
    }

    @Test
    fun accountChecks() {
        val info = XtreamParser.account(src("""{"user_info":{"auth":1,"status":"Active","exp_date":"1767225600","max_connections":"2"}}"""))
        assertEquals(1767225600L, info.expiresAt)
        assertEquals(2, info.maxConnections)
        assertEquals(ProviderError.WRONG_LOGIN, assertFailsWith<ProviderException> { XtreamParser.account(src("""{"user_info":{"auth":0}}""")) }.error)
        assertEquals(ProviderError.ACCOUNT_EXPIRED, assertFailsWith<ProviderException> { XtreamParser.account(src("""{"user_info":{"auth":1,"status":"Expired"}}""")) }.error)
        assertEquals(ProviderError.BAD_RESPONSE, assertFailsWith<ProviderException> { XtreamParser.account(src("<html>")) }.error)
    }

    @Test
    fun anErrorObjectInsteadOfAListIsABadResponse() {
        val e = assertFailsWith<ProviderException> { XtreamParser.items(ContentKind.MOVIE, src("""{"error":"x"}"""), Collect()) {} }
        assertEquals(ProviderError.BAD_RESPONSE, e.error)
    }
}

class CleanTextTest {
    @Test
    fun removesHiddenCharactersAndCapsLength() {
        assertEquals("a b", cleanText("  a\u0000\n\t b​ "))
        assertNull(cleanText("‮\u0001"))
        assertEquals(5, cleanText("abcdefgh", 5)!!.length)
        assertIs<String>(cleanText("Café 🎬"))
    }
}
