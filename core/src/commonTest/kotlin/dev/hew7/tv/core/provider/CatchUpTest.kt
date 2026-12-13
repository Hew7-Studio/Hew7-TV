package dev.hew7.tv.core.provider

import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.security.Secret
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatchUpTest {
    private fun url(text: String) = (ProviderUrl.parse(text) as UrlCheck.Valid).url

    // 2026-01-10 20:00:00 UTC to 21:00:00
    private val start = 1_768_075_200L
    private val stop = start + 3600

    @Test
    fun xtreamTimeshiftInTheServersZone() {
        val config = ProviderConfig.Xtream(url("https://tv.example.com:8080"), Secret("user"), Secret("p@ss"), allowInsecure = false)
        val utc = StreamAddress.of(config, StreamLocator.CatchUp(StreamLocator.Xtream(ContentKind.LIVE, "123", null), start, stop, null, null))
        assertEquals("https://tv.example.com:8080/timeshift/user/p%40ss/60/2026-01-10:20-00/123.ts", utc.full())
        val tokyo = StreamAddress.of(config, StreamLocator.CatchUp(StreamLocator.Xtream(ContentKind.LIVE, "123", null), start, stop, "Asia/Tokyo", null))
        assertTrue(tokyo.full().contains("/2026-01-11:05-00/"))
        // A zone that isn't one falls back to UTC.
        val bad = StreamAddress.of(config, StreamLocator.CatchUp(StreamLocator.Xtream(ContentKind.LIVE, "123", null), start, stop, "Not/AZone", null))
        assertTrue(bad.full().contains("/2026-01-10:20-00/"))
    }

    @Test
    fun playlistRules() {
        val live = url("https://cdn.example.com/live/news.m3u8")
        val now = stop + 600
        assertEquals("https://cdn.example.com/live/news.m3u8?utc=$start&lutc=$now",
            CatchUp.playlist(live, CatchUp.rule("shift", null)!!, start, stop, now)!!.full())
        assertEquals("https://cdn.example.com/archive/news-$start-3600.m3u8",
            CatchUp.playlist(live, CatchUp.rule("default", "https://cdn.example.com/archive/news-{utc}-{duration}.m3u8")!!, start, stop, now)!!.full())
        assertEquals("https://cdn.example.com/a/2026/01/10/20.m3u8",
            CatchUp.playlist(live, CatchUp.rule("default", "https://cdn.example.com/a/{Y}/{m}/{d}/{H}.m3u8")!!, start, stop, now)!!.full())
        val xc = url("http://tv.example.com/live/u/p/77.ts")
        assertEquals("http://tv.example.com/timeshift/u/p/60/2026-01-10:20-00/77.ts", CatchUp.playlist(xc, CatchUp.rule("xc", null)!!, start, stop, now)!!.full())
    }

    @Test
    fun onlyPlainWebAddressesComeOut() {
        val live = url("https://cdn.example.com/live/news.m3u8")
        // A pattern that isn't an http(s) address is refused, whatever it says.
        assertNull(CatchUp.playlist(live, CatchUp.rule("default", "file:///etc/passwd?{utc}")!!, start, stop, stop))
        assertNull(CatchUp.playlist(live, CatchUp.rule("default", "javascript:alert({utc})")!!, start, stop, stop))
        assertNull(CatchUp.rule("flussonic-hack", "x"))
        assertNull(CatchUp.rule("default", ""))
        assertNull(CatchUp.rule("default", "https://a/\u0000{utc}"))
    }

    @Test
    fun theArchiveWindow() {
        val now = stop + 60
        assertTrue(CatchUp.available(3, start, stop, now))
        assertFalse(CatchUp.available(0, start, stop, now))
        assertFalse(CatchUp.available(3, start, stop, stop - 60)) // not over yet
        assertFalse(CatchUp.available(1, start, stop, start + 2 * 86_400)) // older than the archive
        assertEquals(0, CatchUp.days("999"))
        assertEquals(7, CatchUp.days(" 7 "))
        assertEquals(0, CatchUp.days("x"))
    }
}
