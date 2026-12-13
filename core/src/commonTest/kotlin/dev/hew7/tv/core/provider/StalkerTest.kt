package dev.hew7.tv.core.provider

import dev.hew7.tv.core.net.Fetcher
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.stalker.StalkerClient
import dev.hew7.tv.core.provider.stalker.StalkerIdentity
import dev.hew7.tv.core.provider.stalker.StalkerMac
import dev.hew7.tv.core.security.Secret
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.BufferedSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MAC = "00:1A:79:12:34:56"

/** A pretend portal at /stalker_portal/server/load.php; /portal.php answers 404 like many real ones. */
/** [seriesTitles]: null for no Series module; else whether its one category holds titles. */
private class FakePortal(private val knownMac: Boolean = true, private val seriesTitles: Boolean? = null, private val radio: Boolean = false) : Fetcher {
    val requests = mutableListOf<Pair<String, Map<String, String>>>()

    override suspend fun <T> fetch(url: ProviderUrl, maxBytes: Long, unpackedMaxBytes: Long?, headers: Map<String, String>, read: (BufferedSource) -> T): T {
        val full = url.full()
        requests += full to headers
        if (!full.contains("/stalker_portal/server/load.php")) throw ProviderException(ProviderError.SERVER_ERROR)
        val q = full.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val body = when (q["type"] to q["action"]) {
            "stb" to "handshake" -> """{"js":{"token":"ABC123"}}"""
            "stb" to "get_profile" -> if (knownMac) """{"js":{"id":"7","status":0}}""" else """{"js":{"id":null,"status":2}}"""
            "account_info" to "get_main_info" -> """{"js":{"mac":"$MAC","phone":"Expire: 2027-01-31"}}"""
            "itv" to "get_genres" -> """{"js":[{"id":"*","title":"All"},{"id":"10","title":"News"},{"id":"18","title":"Late Night","censored":"1"}]}"""
            "itv" to "get_all_channels" -> """{"js":{"data":[
                {"id":"101","name":"City News","number":"1","cmd":"ffrt http://localhost/ch/101_","logo":"/stalker_portal/misc/logos/320/101.png","tv_genre_id":"10","xmltv_id":"news.uk","archive":"1","tv_archive_duration":"72"},
                {"id":"102","name":"","cmd":"x"}]}}"""
            "vod" to "get_categories" -> """{"js":[{"id":"*","title":"All"},{"id":"5","title":"Films"}]}"""
            "vod" to "get_ordered_list" -> if (q["search"] != null) {
                """{"js":{"total_items":2,"max_page_items":14,"data":[
                    {"id":"61","name":"Harbor Lights","cmd":"ffmpeg http://s.example.com/vod/61.mp4","category_id":"5"},
                    {"id":"62","name":"Harbor Nights","cmd":"ffmpeg http://s.example.com/vod/62.mp4","censored":"1"}]}}"""
            } else if (q["movie_id"] != null) {
                """{"js":{"total_items":1,"max_page_items":14,"data":[{"id":"900","name":"Season 1","cmd":"eyJ0eXBlIjoic2VyaWVzIn0=","series":[1,2,3]}]}}"""
            } else if (q["p"] == "1") {
                """{"js":{"total_items":3,"max_page_items":2,"data":[
                    {"id":"1","name":"Paper Planes","cmd":"ffmpeg http://s.example.com/vod/1.mkv?mac=00%3A1A%3A79%3A12%3A34%3A56","year":"2024","added":"2026-10-01 12:00:00"},
                    {"id":"2","name":"Harbor Police","is_series":"1"}]}}"""
            } else {
                """{"js":{"total_items":3,"max_page_items":2,"data":[{"id":"3","name":"Old Film","cmd":"ffmpeg http://s.example.com/vod/3.mp4"}]}}"""
            }
            "series" to "get_categories" -> if (seriesTitles == null) """{"js":[]}""" else """{"js":[{"id":"*","title":"All"},{"id":"40","title":"Drama Series"}]}"""
            "series" to "get_ordered_list" -> if (seriesTitles == true) """{"js":{"total_items":1,"max_page_items":14,"data":[{"id":"77","name":"Long Story"}]}}"""
                else """{"js":{"total_items":0,"max_page_items":14,"data":[]}}"""
            "itv" to "get_epg_info" -> """{"js":{"data":{"101":[
                {"id":"7001","name":"Evening News","descr":"Today's stories","start_timestamp":"1790866800","stop_timestamp":"1790870400"},
                {"id":"7002","name":"","start_timestamp":"1790870400","stop_timestamp":"1790874000"}],
                "bad id!":[{"name":"Nope","start_timestamp":"1","stop_timestamp":"2"}]}}}"""
            "epg" to "get_simple_data_table" -> """{"js":{"total_items":2,"max_page_items":10,"data":[
                {"id":"5001","name":"Morning News","descr":"Headlines","start_timestamp":"1790845200","stop_timestamp":"1790848800","mark_archive":"1"},
                {"id":"5002","name":"Late Show","start_timestamp":"1790848800","stop_timestamp":"1790852400","mark_archive":0}]}}"""
            "radio" to "get_ordered_list" -> if (!radio) """{"js":null}""" else """{"js":{"total_items":3,"max_page_items":14,"data":[
                {"id":"1","name":"Own Radio","cmd":"ffmpeg http://portal.example.com/radio/1?mac=$MAC"},
                {"id":"2","name":"Other Radio","cmd":"ffmpeg http://elsewhere.example.net/radio/2?mac=$MAC"},
                {"id":"3","name":"Plain Radio","cmd":"http://stream.example.org/live.mp3"}]}}"""
            "itv" to "create_link", "vod" to "create_link", "tv_archive" to "create_link" -> """{"js":{"cmd":"ffmpeg https://cdn.example.com/play/${q["series"].orEmpty()}token"}}"""
            else -> """{"js":null}"""
        }
        return read(Buffer().writeUtf8(body))
    }
}

/** [portal], except the first request for a second page of films fails as if the network dropped. */
private class Hiccup(private val portal: FakePortal) : Fetcher {
    var failed = false
    override suspend fun <T> fetch(url: ProviderUrl, maxBytes: Long, unpackedMaxBytes: Long?, headers: Map<String, String>, read: (BufferedSource) -> T): T {
        if (!failed && url.full().contains("get_ordered_list") && url.full().contains("p=2")) { failed = true; throw ProviderException(ProviderError.CANNOT_CONNECT) }
        return portal.fetch(url, maxBytes, unpackedMaxBytes, headers, read)
    }
}

/**
 * The newest portal layout: create_link answers "nothing_to_play", a film's and an episode's
 * playable command is in their files (a direct address), and episodes are listed without one.
 */
private class FilesPortal(private val portal: FakePortal = FakePortal()) : Fetcher {
    override suspend fun <T> fetch(url: ProviderUrl, maxBytes: Long, unpackedMaxBytes: Long?, headers: Map<String, String>, read: (BufferedSource) -> T): T {
        val full = url.full()
        val q = full.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val body = when {
            // As Ministra: only "/media/file_<id>.mpg" is linkable, and the link gets the storage's temporary token.
            q["action"] == "create_link" && q["type"] == "vod" && q["cmd"].orEmpty().contains("file_") ->
                """{"js":{"id":"1","cmd":"ffmpeg http://files.example.com/linked-${q["cmd"]!!.substringAfter("file_").substringBefore(".")}?token=abc"}}"""
            q["action"] == "create_link" && q["type"] == "vod" -> """{"js":{"id":"1","cmd":"","error":"nothing_to_play"}}"""
            q["action"] == "get_ordered_list" && q["category"] != null && q["movie_id"] == null ->
                """{"js":{"total_items":1,"max_page_items":14,"data":[{"id":"1","name":"Paper Planes","cmd":"/media/1.mpg"}]}}"""
            q["action"] == "get_ordered_list" && q["movie_id"] == "1" -> """{"js":{"total_items":1,"max_page_items":14,"data":[{"id":"77","is_file":"1","cmd":"http://files.example.com/film-token"}]}}"""
            q["action"] == "get_ordered_list" && q["movie_id"] == "2" && q["season_id"] == "0" ->
                """{"js":{"total_items":1,"max_page_items":14,"data":[{"id":"30","season_number":"1","season_name":"Season 1","is_season":"1"}]}}"""
            q["action"] == "get_ordered_list" && q["movie_id"] == "2" && q["episode_id"] == "0" ->
                """{"js":{"total_items":2,"max_page_items":14,"data":[{"id":"301","series_number":"1","name":"Pilot","is_episode":"1"},{"id":"302","series_number":"2","name":"Second","is_episode":"1"}]}}"""
            q["action"] == "get_ordered_list" && q["movie_id"] == "2" -> """{"js":{"total_items":1,"max_page_items":14,"data":[{"id":"88","is_file":"1","cmd":"http://files.example.com/ep-${q["episode_id"]}"}]}}"""
            else -> return portal.fetch(url, maxBytes, unpackedMaxBytes, headers, read)
        }
        return read(Buffer().writeUtf8(body))
    }
}

/** A short address that only forwards (like a domain-forwarding service) to [portal]'s real address. */
private class Forwarder(private val portal: FakePortal, private val forwards: Boolean = true) : Fetcher {
    override suspend fun <T> fetch(url: ProviderUrl, maxBytes: Long, unpackedMaxBytes: Long?, headers: Map<String, String>, read: (BufferedSource) -> T): T {
        if (url.host != "real.example.com") throw ProviderException(ProviderError.SERVER_ERROR)
        return portal.fetch(url, maxBytes, unpackedMaxBytes, headers, read)
    }

    var landingHeaders: Map<String, String>? = null
    override suspend fun landing(url: ProviderUrl, headers: Map<String, String>): ProviderUrl {
        landingHeaders = headers
        return if (forwards) (ProviderUrl.parse("https://real.example.com/") as UrlCheck.Valid).url else url
    }
}

private class StalkerSink : CatalogSink {
    val categories = mutableListOf<Category>()
    val items = mutableListOf<CatalogItem>()
    override fun category(category: Category) { categories += category }
    override fun item(item: CatalogItem) { items += item }
}

private fun portal(url: String) = (ProviderUrl.parse(url) as UrlCheck.Valid).url
private fun config(mac: String = MAC) = ProviderConfig.Stalker(portal("http://portal.example.com/stalker_portal/c/"), Secret(mac), allowInsecure = true)

class StalkerTest {

    @Test
    fun portalGuideGivesEachChannelsProgrammes() = runTest {
        val client = StalkerClient(FakePortal(), config(), "Europe/London").also { it.signIn() }
        val got = ArrayList<dev.hew7.tv.core.guide.Programme>()
        // A programme with no name, and a channel id that isn't one, are left out.
        assertEquals(1, client.guide(6) { got += it })
        assertEquals("portal:101", got.single().channel)
        assertEquals("Evening News", got.single().title)
    }

    @Test
    fun tvArchiveListsADayAndPlaysWhatItHolds() = runTest {
        val sink = StalkerSink()
        ProviderLoader(FakePortal(), "Europe/London").load(config(), sink) {}
        // 72 hours of archive: three days.
        assertEquals(3, sink.items.first { it.id == "101" }.archiveDays)
        val client = StalkerClient(FakePortal(), config(), "Europe/London").also { it.signIn() }
        val day = client.archiveDay("101", "2026-10-01")
        assertEquals(listOf("Morning News", "Late Show"), day.map { it.title })
        assertEquals(listOf(true, false), day.map { it.playable })
        val url = client.playAddress(client.archiveLocator(day.first()))
        assertEquals("https", url.scheme)
        // A day that isn't a date is never sent.
        assertTrue(client.archiveDay("101", "2026-10-01&x=1").isEmpty())
    }

    @Test
    fun searchLeavesOutTitlesMarkedForAdults() = runTest {
        val client = StalkerClient(FakePortal(), config(), "Europe/London").also { it.signIn() }
        assertEquals(listOf("61"), client.vodSearch("Harbor").map { it.id })
    }

    @Test
    fun accountDetailsFindTheEndDateWhereverThePortalPutsIt() = runTest {
        val client = StalkerClient(FakePortal(), config(), "Europe/London").also { it.signIn() }
        // The fake portal, like some real ones, gives it as "phone": "Expire: 2027-01-31".
        assertNotNull(client.accountDetails()?.expiresAt)
    }

    @Test
    fun seriesSectionOnlyWhenThePortalsSeriesHoldTitles() = runTest {
        // Everything in Video Club, an empty Series module: no Series categories (and so no Series pill).
        val empty = StalkerSink().also { ProviderLoader(FakePortal(seriesTitles = false), "Europe/London").load(config(), it) {} }
        assertTrue(empty.categories.none { it.kind == ContentKind.SERIES })
        val full = StalkerSink().also { ProviderLoader(FakePortal(seriesTitles = true), "Europe/London").load(config(), it) {} }
        assertTrue(full.categories.any { it.kind == ContentKind.SERIES && it.name == "Drama Series" })
    }

    @Test
    fun loadsChannelsAndFilmCategoriesThenPagesOnDemand() = runTest {
        val fake = FakePortal()
        val sink = StalkerSink()
        val summary = ProviderLoader(fake, "Europe/London").load(config(), sink) {}
        assertEquals(1, summary.live)
        // As a MAG box: the films' categories only; their titles come when a category opens.
        assertEquals(0, summary.movies)
        assertTrue(sink.categories.any { it.kind == ContentKind.MOVIE && it.id == "5" && it.name == "Films" })
        assertTrue(sink.items.none { it.kind != ContentKind.LIVE })
        assertEquals(1, summary.skipped)
        val news = sink.items.first { it.kind == ContentKind.LIVE }
        assertEquals("http://portal.example.com/stalker_portal/misc/logos/320/101.png", news.image)
        assertEquals("10", news.categoryId)
        // A group the portal marks "censored" is marked for adults (locked behind the parental PIN).
        assertTrue(sink.categories.first { it.id == "18" }.adult)
        assertTrue(!sink.categories.first { it.id == "10" }.adult)
        assertEquals(2027, summary.account?.expiresAt?.let { 1970 + it / 31_556_952 }?.toInt())

        val client = StalkerClient(fake, config(), "Europe/London").also { it.signIn() }
        val first = assertNotNull(client.vodPage("5", 1))
        assertTrue(first.hasMore)
        assertEquals(3, first.total)
        // The MAC never goes into the catalog: it is put back only when playing.
        val film = first.items.first { it.id == "1" }
        val cmd = (film.stream as StreamLocator.Stalker).cmd
        assertTrue(StalkerMac.PLACEHOLDER in cmd && "12%3A34" !in cmd && "12:34" !in cmd)
        assertEquals(1_790_856_000L, film.added) // 2026-10-01 12:00 UTC
        val series = first.items.first { it.id == "2" }
        // As on a MAG box, a series in Video Club stays among the films; with no address of its own it opens on its seasons.
        assertEquals(ContentKind.MOVIE, series.kind)
        assertEquals("5", series.categoryId)
        assertNull(series.stream)
        val second = assertNotNull(client.vodPage("5", 2))
        assertEquals(listOf("Old Film"), second.items.map { it.name })
        assertTrue(!second.hasMore)
    }

    @Test
    fun aChosenBoxModelGoesFirstAndStreamsUseIt() = runTest {
        val config = ProviderConfig.Stalker(portal("http://portal.example.com/stalker_portal/c/"), Secret(MAC), allowInsecure = true, model = "MAG250")
        val client = StalkerClient(FakePortal(), config, "Europe/London").also { it.signIn() }
        assertEquals("MAG250", client.modelName)
        assertEquals("Model: MAG250; Link: WiFi", StalkerClient.streamXUserAgent)
    }

    @Test
    fun sendsTheBoxIdentityAndSession() = runTest {
        val fake = FakePortal()
        ProviderLoader(fake).load(config("00-1a-79-12-34-56"), StalkerSink()) {}
        val (_, headers) = fake.requests.first { it.first.contains("get_all_channels") }
        assertEquals("Bearer ABC123", headers["Authorization"])
        assertTrue(headers.getValue("Cookie").startsWith("mac=00%3A1A%3A79%3A12%3A34%3A56;"))
        // The newest box first; its browser string and X-User-Agent name the same model.
        assertTrue("MAG540 stbapp" in headers.getValue("User-Agent"))
        assertEquals("Model: MAG540; Link: WiFi", headers["X-User-Agent"])
        // /portal.php was tried first and failed; the portal's own address followed.
        assertTrue(fake.requests.first().first.contains("/stalker_portal/server/load.php"))
    }

    @Test
    fun unknownMacIsAWrongLogin() = runTest {
        val e = assertFailsWith<ProviderException> { ProviderLoader(FakePortal(knownMac = false)).load(config(), StalkerSink()) {} }
        assertEquals(ProviderError.WRONG_LOGIN, e.error)
    }

    @Test
    fun playsThroughACreatedLink() = runTest {
        val loader = ProviderLoader(FakePortal())
        val url = loader.stalkerPlayAddress(config(), StreamLocator.Stalker(ContentKind.SERIES, "abc", episode = 2))
        assertEquals("https://cdn.example.com/play/2token", url.full())
        val series = loader.stalkerSeries(config(), "2")
        assertEquals(listOf(1, 2, 3), series.seasons.single().episodes.map { it.number })
        assertEquals(2, (series.seasons.single().episodes[1].stream as StreamLocator.Stalker).episode)
    }

    @Test
    fun macsAreNormalisedAndMade() {
        assertEquals(MAC, StalkerMac.normalize(" 00:1a:79:12:34:56 "))
        assertEquals(MAC, StalkerMac.normalize("001A79123456"))
        assertNull(StalkerMac.normalize("00:1A:79:12:34"))
        assertNull(StalkerMac.normalize("00:1A:79:12:34:5G"))
        assertEquals("00:1A:79:0A:FF:01", StalkerMac.generate(byteArrayOf(0x0A, -1, 1)))
    }

    @Test
    fun givenDeviceDetailsWinOthersComeFromTheMac() {
        val made = StalkerIdentity(MAC)
        assertEquals(made.deviceId, made.deviceId2, "device id 2 follows device id")
        val given = StalkerIdentity(MAC, serial = " ab12 ", deviceId = "DEAD01", deviceId2 = null, signature = "bad;value")
        assertEquals("ab12", given.serial)
        assertEquals("DEAD01", given.deviceId)
        assertEquals("DEAD01", given.deviceId2)
        // Anything but letters and digits is refused (it goes into a request), so the made one is used.
        assertNull(StalkerIdentity.clean("bad;value"))
        assertNull(StalkerIdentity.clean("a".repeat(StalkerIdentity.MAX + 1)))
        assertTrue(given.signature.isNotEmpty() && given.signature != "bad;value")
    }

    @Test
    fun portsChangeOnlyThePort() {
        val url = (ProviderUrl.parse("https://tv.example.com/c/") as UrlCheck.Valid).url
        assertEquals("https://tv.example.com:8080", url.withPort(8080).origin)
        assertEquals("https://tv.example.com", url.withPort(443).origin)
        assertFailsWith<IllegalArgumentException> { url.withPort(0) }
    }

    @Test
    fun aForwardingAddressIsFollowedLikeAMagBox() = runTest {
        val forwarder = Forwarder(FakePortal())
        val short = ProviderConfig.Stalker(portal("http://short.example.com:8081"), Secret(MAC), allowInsecure = true)
        val sink = StalkerSink()
        ProviderLoader(forwarder).load(short, sink) {}
        assertTrue(sink.items.isNotEmpty(), "the lists came from where the address forwards")
        assertEquals(emptyMap(), forwarder.landingHeaders, "the MAC isn't sent while following the forward")
    }

    @Test
    fun anAddressWithNoPortalSaysSo() = runTest {
        val short = ProviderConfig.Stalker(portal("http://short.example.com:8081"), Secret(MAC), allowInsecure = true)
        val e = assertFailsWith<ProviderException> { ProviderLoader(Forwarder(FakePortal(), forwards = false)).load(short, StalkerSink()) {} }
        assertEquals(ProviderError.NOT_A_PORTAL, e.error)
    }

    @Test
    fun aPageThatFailsOnceIsTriedAgain() = runTest {
        val hiccup = Hiccup(FakePortal())
        val client = StalkerClient(hiccup, config(), "Europe/London").also { it.signIn() }
        val page = assertNotNull(client.vodPage("5", 2))
        assertTrue(hiccup.failed, "the page did fail once")
        assertEquals(listOf("Old Film"), page.items.map { it.name })
    }

    @Test
    fun aFilmsVersionsAreListedAndEachLinks() = runTest {
        val client = StalkerClient(FilesPortal(), config(), "Europe/London").also { it.signIn() }
        val film = assertNotNull(client.vodPage("5", 1)).items.first { it.id == "1" }
        val versions = client.versions(film.stream as StreamLocator.Stalker)
        assertEquals(listOf("77"), versions.map { it.id })
        assertEquals("http://files.example.com/linked-77?token=abc", client.versionAddress(versions.single())?.full())
        // A live channel has no versions.
        assertTrue(client.versions(StreamLocator.Stalker(ContentKind.LIVE, "x")).isEmpty())
    }

    @Test
    fun filmsAndEpisodesPlayFromTheirFilesWhenTheresNoLink() = runTest {
        val client = StalkerClient(FilesPortal(), config(), "Europe/London").also { it.signIn() }
        val film = assertNotNull(client.vodPage("5", 1)).items.first { it.id == "1" }
        // Linked through the file's id, with the portal's token, not the storage address as it is.
        assertEquals("http://files.example.com/linked-77?token=abc", client.playAddress(film.stream as StreamLocator.Stalker).full())
        val series = client.seriesDetails("2")
        assertEquals(listOf("Pilot", "Second"), series.seasons.single().episodes.map { it.title })
        val second = series.seasons.single().episodes[1].stream as StreamLocator.Stalker
        assertEquals("http://files.example.com/linked-88?token=abc", client.playAddress(second).full())
    }

    @Test
    fun radioPlaysItsOwnAddressAndTheMacGoesOnlyToThePortal() = runTest {
        val sink = StalkerSink()
        ProviderLoader(FakePortal(radio = true), "Europe/London").load(config(), sink) {}
        val client = StalkerClient(FakePortal(radio = true), config(), "Europe/London").also { it.signIn() }
        fun station(name: String) = sink.items.first { it.name == name }.stream
        // On the portal's own server: played as it is, like a MAG box.
        assertEquals("http://portal.example.com/radio/1?mac=$MAC", client.playAddress(station("Own Radio") as StreamLocator.Stalker).full())
        // Elsewhere with the MAC in it: never sent there; the portal makes the link instead.
        assertTrue(client.playAddress(station("Other Radio") as StreamLocator.Stalker).full().startsWith("https://cdn.example.com/play/"))
        assertTrue(station("Plain Radio") is StreamLocator.Direct)
    }
}
