package dev.hew7.tv.core.provider

import dev.hew7.tv.core.net.Fetcher
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.m3u.M3uParser
import dev.hew7.tv.core.provider.stalker.StalkerClient
import dev.hew7.tv.core.provider.xtream.XtreamParser
import dev.hew7.tv.core.security.Limits
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.buffer

/** Checks a provider and streams its whole catalog into a [CatalogSink]. */
/** [timeZone] (an id like "Europe/London") is what a Stalker portal is told the TV uses. */
/** [readLocal] opens a picked playlist's copy in the app's own storage, by its id (null when it's gone). */
class ProviderLoader(
    private val fetcher: Fetcher,
    private val timeZone: String = "UTC",
    private val readLocal: (String) -> okio.Source? = { null },
) {

    /** Reads the whole catalogue into [sink]; a portal's films and series only as categories (their titles come on demand). */
    suspend fun load(config: ProviderConfig, sink: CatalogSink, progress: (LoadProgress) -> Unit): LoadSummary =
        when (config) {
            is ProviderConfig.Xtream -> loadXtream(config, sink, progress)
            is ProviderConfig.M3u -> loadM3u(config, sink, progress)
            is ProviderConfig.Stalker -> loadStalker(config, sink, progress)
            is ProviderConfig.LocalPlaylist -> loadLocal(config, sink, progress)
        }

    /** A picked playlist: read from the app's own copy, with the same parser and limits as a link. */
    private fun loadLocal(config: ProviderConfig.LocalPlaylist, sink: CatalogSink, progress: (LoadProgress) -> Unit): LoadSummary {
        progress(LoadProgress(LoadStep.PLAYLIST, 0))
        val parser = M3uParser(sink) { n -> progress(LoadProgress(LoadStep.PLAYLIST, n)) }
        val source = readLocal(config.fileId) ?: throw ProviderException(ProviderError.NOT_A_PLAYLIST)
        // Streamed, never all in memory (budget TVs), and never more than a link may hold, even if the
        // copy were changed behind the app's back.
        val capped = object : okio.ForwardingSource(source) {
            private var total = 0L
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                val n = super.read(sink, byteCount)
                if (n > 0) {
                    total += n
                    if (total > Limits.MAX_PLAYLIST_BYTES) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
                }
                return n
            }
        }
        capped.buffer().use(parser::parse)
        return LoadSummary(
            live = parser.count(ContentKind.LIVE),
            movies = parser.count(ContentKind.MOVIE),
            series = parser.count(ContentKind.SERIES),
            categories = parser.categoryCount,
            skipped = parser.skipped,
            account = null,
            guideSources = parser.guideUrls,
        )
    }

    private suspend fun loadStalker(config: ProviderConfig.Stalker, sink: CatalogSink, progress: (LoadProgress) -> Unit): LoadSummary =
        loadStalker(StalkerClient(fetcher, config, timeZone), sink, progress)

    /**
     * A portal's channels and its film and series categories through [client], which the caller
     * keeps afterwards as the portal session (so browsing and playing don't sign in again).
     */
    suspend fun loadStalker(client: StalkerClient, sink: CatalogSink, progress: (LoadProgress) -> Unit): LoadSummary {
        progress(LoadProgress(LoadStep.CHECKING_ACCOUNT, 0))
        val account = client.signIn()
        val (liveCategories, live, liveSkipped) = client.loadLive(sink, progress)
        // Films and series: only their categories; titles come a page at a time as categories open.
        progress(LoadProgress(LoadStep.MOVIES, 0))
        val vodCategories = client.loadVodCategories(sink)
        // Portals have no XMLTV guide of their own; channels may still match a guide added later.
        return LoadSummary(live, 0, 0, liveCategories + vodCategories, liveSkipped, account)
    }

    suspend fun stalkerSeries(config: ProviderConfig.Stalker, seriesId: String): SeriesDetails {
        val client = StalkerClient(fetcher, config, timeZone)
        client.signIn()
        return client.seriesDetails(seriesId)
    }

    /** Signs in and asks the portal for a play address for [locator] (it is valid for this session only). */
    suspend fun stalkerPlayAddress(config: ProviderConfig.Stalker, locator: StreamLocator.Stalker): ProviderUrl {
        val client = StalkerClient(fetcher, config, timeZone)
        client.signIn()
        return client.playAddress(locator)
    }

    suspend fun checkXtream(config: ProviderConfig.Xtream): AccountInfo =
        fetcher.fetch(api(config, null), Limits.MAX_ACCOUNT_BYTES) { XtreamParser.account(it) }

    private suspend fun loadXtream(config: ProviderConfig.Xtream, sink: CatalogSink, progress: (LoadProgress) -> Unit): LoadSummary {
        progress(LoadProgress(LoadStep.CHECKING_ACCOUNT, 0))
        val account = checkXtream(config)
        var categories = 0
        var skipped = 0
        val totals = IntArray(ContentKind.entries.size)
        for ((kind, step, catAction, listAction) in XTREAM_LISTS) {
            currentCoroutineContext().ensureActive()
            progress(LoadProgress(step, 0))
            categories += fetcher.fetch(api(config, catAction), Limits.MAX_LIST_BYTES) {
                XtreamParser.categories(kind, it, sink)
            }
            val (ok, bad) = fetcher.fetch(api(config, listAction), Limits.MAX_LIST_BYTES) {
                XtreamParser.items(kind, it, sink) { n -> progress(LoadProgress(step, n)) }
            }
            totals[kind.ordinal] = ok
            skipped += bad
        }
        return LoadSummary(totals[0], totals[1], totals[2], categories, skipped, account, listOf(xtreamGuide(config)))
    }

    private suspend fun loadM3u(config: ProviderConfig.M3u, sink: CatalogSink, progress: (LoadProgress) -> Unit): LoadSummary {
        val url = parsePlaylistUrl(config.playlist.reveal())
        progress(LoadProgress(LoadStep.PLAYLIST, 0))
        val parser = M3uParser(sink) { n -> progress(LoadProgress(LoadStep.PLAYLIST, n)) }
        fetcher.fetch(url, Limits.MAX_PLAYLIST_BYTES) { parser.parse(it) }
        return LoadSummary(
            live = parser.count(ContentKind.LIVE),
            movies = parser.count(ContentKind.MOVIE),
            series = parser.count(ContentKind.SERIES),
            categories = parser.categoryCount,
            skipped = parser.skipped,
            account = null,
            guideSources = parser.guideUrls,
        )
    }

    // The standard Xtream guide address; the login goes in the query, as the API requires.
    private fun xtreamGuide(config: ProviderConfig.Xtream): ProviderUrl = config.server.resolve(
        "/xmltv.php",
        listOf("username" to config.username.reveal(), "password" to config.password.reveal()),
    )

    suspend fun movieDetails(config: ProviderConfig.Xtream, movieId: String): Details =
        fetcher.fetch(api(config, "get_vod_info", "vod_id" to checkedId(movieId)), Limits.MAX_DETAILS_BYTES) { XtreamParser.movieDetails(it) }

    suspend fun seriesDetails(config: ProviderConfig.Xtream, seriesId: String): SeriesDetails =
        fetcher.fetch(api(config, "get_series_info", "series_id" to checkedId(seriesId)), Limits.MAX_DETAILS_BYTES) { XtreamParser.seriesDetails(it) }

    private fun checkedId(id: String): String {
        if (id.isEmpty() || id.length > Limits.MAX_ID_LENGTH || !id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
            throw ProviderException(ProviderError.INVALID_ADDRESS)
        }
        return id
    }

    private fun api(config: ProviderConfig.Xtream, action: String?, extra: Pair<String, String>? = null): ProviderUrl {
        val params = buildList {
            add("username" to config.username.reveal())
            add("password" to config.password.reveal())
            if (action != null) add("action" to action)
            if (extra != null) add(extra)
        }
        return config.server.resolve("/player_api.php", params)
    }

    private data class XtreamList(val kind: ContentKind, val step: LoadStep, val categories: String, val list: String)

    companion object {
        private val XTREAM_LISTS = listOf(
            XtreamList(ContentKind.LIVE, LoadStep.LIVE, "get_live_categories", "get_live_streams"),
            XtreamList(ContentKind.MOVIE, LoadStep.MOVIES, "get_vod_categories", "get_vod_streams"),
            XtreamList(ContentKind.SERIES, LoadStep.SERIES, "get_series_categories", "get_series"),
        )

        fun parsePlaylistUrl(text: String): ProviderUrl =
            (ProviderUrl.parse(text, defaultScheme = "https") as? UrlCheck.Valid)?.url
                ?: throw ProviderException(ProviderError.INVALID_ADDRESS)
    }
}
