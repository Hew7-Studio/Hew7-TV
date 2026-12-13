package dev.hew7.tv.core.provider.stalker

import dev.hew7.tv.core.net.Fetcher
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.AccountInfo
import dev.hew7.tv.core.provider.CatalogItem
import dev.hew7.tv.core.provider.CatalogSink
import dev.hew7.tv.core.provider.Category
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.Details
import dev.hew7.tv.core.provider.Episode
import dev.hew7.tv.core.provider.LoadProgress
import dev.hew7.tv.core.provider.LoadStep
import dev.hew7.tv.core.provider.ProviderConfig
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.provider.Season
import dev.hew7.tv.core.provider.SeriesDetails
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.core.provider.m3u.M3uParser
import dev.hew7.tv.core.security.Limits
import dev.hew7.tv.core.security.cleanText
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.ExperimentalSerializationApi
import okio.ByteString.Companion.encodeUtf8

/**
 * Talks to a Stalker (Ministra) portal the way a MAG set-top box does: a handshake gives a session
 * token, the profile call signs the MAC in, and then lists and play links are asked for. Every
 * answer is read leniently (portals differ a lot) and every field is checked, as for Xtream.
 *
 * The MAC and the session token travel only in request headers to the portal itself, through the
 * same guarded network as everything else; neither is ever logged or saved with the catalog.
 */
@OptIn(ExperimentalSerializationApi::class)
class StalkerClient(private val fetcher: Fetcher, private val config: ProviderConfig.Stalker, private val timeZone: String) {

    private val mac = StalkerMac.normalize(config.mac.reveal()) ?: throw ProviderException(ProviderError.WRONG_LOGIN)
    private val identity = StalkerIdentity(mac, config.serial?.reveal(), config.deviceId?.reveal(), config.deviceId2?.reveal(), config.signature?.reveal())
    private var endpoint: ProviderUrl? = null

    /** Which of [MODELS] this client says it is: the one this portal took last time, else the viewer's choice, else the newest. */
    private val modelKey = (config.portal.host + "|" + config.portal.path + "|" + mac + "|" + config.model).encodeUtf8().sha256().hex()
    private var model = acceptedModel(modelKey) ?: MODELS.indexOfFirst { it.name == config.model }.takeIf { it >= 0 } ?: 0

    /** The MAG model the portal took (or is being tried), for the portal settings page. */
    val modelName: String get() = MODELS[model].name
    private var signedIn = false
    private var reSignIns = 0
    private var reSignInsInARow = 0
    private var token: String? = null

    /** Handshake and sign in; then the account's details, when the portal gives them. */
    suspend fun signIn(): AccountInfo {
        // Portals can be set to take only some MAG models: if this one is turned away, the others are
        // tried in turn, and the one taken is remembered (for this run of the app) to go first.
        val first = model
        var refusal: ProviderException? = null
        for (n in MODELS.indices) {
            model = (first + n) % MODELS.size
            try {
                profile()
                rememberModel(modelKey, model)
                streamModel = model
                refusal = null
                break
            } catch (e: ProviderException) {
                if (e.error !in MODEL_REFUSED) throw e
                if (refusal == null) refusal = e
            }
        }
        refusal?.let { throw it }
        signedIn = true
        val info = runCatching { call("account_info", "get_main_info", emptyList(), Limits.MAX_ACCOUNT_BYTES) as? JsonObject }.getOrNull()
        val expiry = info?.let { parseDate(it.text("end_date") ?: it.text("phone")) }
        val sections = runCatching { sections() }.getOrNull()
        return AccountInfo(status = "Active", expiresAt = expiry, maxConnections = null, sections = sections)
    }

    /** Handshake, then the profile call that signs the MAC in as the current [model]. */
    private suspend fun profile() {
        handshake()
        val profile = call("stb", "get_profile", profileParams(), Limits.MAX_ACCOUNT_BYTES) as? JsonObject
            ?: throw ProviderException(ProviderError.BAD_RESPONSE)
        when {
            profile.text("blocked") == "1" -> throw ProviderException(ProviderError.ACCOUNT_NOT_ACTIVE)
            // An unknown MAC (or a model the portal won't take) gets a profile without an id (status 1 or 2).
            profile.text("id") == null && profile.text("status") in setOf("1", "2") -> throw ProviderException(ProviderError.WRONG_LOGIN)
        }
    }

    /**
     * The sections this portal has switched on, as a MAG box asks for them: its modules, less the
     * disabled ones, kept to those the app knows (the rest are games, weather and the like).
     */
    private suspend fun sections(): List<String>? {
        val js = call("stb", "get_modules", emptyList(), Limits.MAX_ACCOUNT_BYTES) as? JsonObject ?: return null
        fun names(key: String) = (js[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }.orEmpty()
        val all = names("all_modules").takeIf { it.isNotEmpty() } ?: return null
        val off = names("disabled_modules").toSet()
        return SECTIONS.filter { it in all && it !in off }
    }

    /** Live groups and channels. Returns (categories, channels, skipped). */
    suspend fun loadLive(sink: CatalogSink, progress: (LoadProgress) -> Unit): Triple<Int, Int, Int> {
        progress(LoadProgress(LoadStep.LIVE, 0))
        var categories = 0
        (call("itv", "get_genres", emptyList(), Limits.MAX_ACCOUNT_BYTES) as? JsonArray)?.forEach { g ->
            val obj = g as? JsonObject ?: return@forEach
            // "*" is the portal's own "All": the app has its own All Channels.
            val id = obj.id("id")?.takeIf { it != "*" } ?: return@forEach
            val name = cleanText(obj.text("title")) ?: return@forEach
            if (categories >= Limits.MAX_CATEGORIES_PER_KIND) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
            sink.category(Category(ContentKind.LIVE, id, name, categories++, adult = obj.text("censored") == "1"))
        }
        val all = call("itv", "get_all_channels", emptyList(), Limits.MAX_LIST_BYTES) as? JsonObject
        var ok = 0
        var bad = 0
        for (e in all?.get("data") as? JsonArray ?: JsonArray(emptyList())) {
            val item = (e as? JsonObject)?.let(::channel)
            if (item == null) { bad++; continue }
            if (ok >= Limits.MAX_ITEMS_PER_KIND) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
            sink.item(item)
            if (++ok % 500 == 0) progress(LoadProgress(LoadStep.LIVE, ok))
        }
        // The portal's radio stations, as a Radio group with the channels (a MAG box lists them in a section of its own).
        val radio = runCatching { loadRadio(sink, categories) }.getOrDefault(0)
        if (radio > 0) categories++
        ok += radio
        progress(LoadProgress(LoadStep.LIVE, ok))
        return Triple(categories, ok, bad)
    }

    /** Radio stations into a "Radio" group at [order]; how many. A station's plain address plays directly. */
    private suspend fun loadRadio(sink: CatalogSink, order: Int): Int {
        var count = 0
        var page = 1
        var announced = false
        while (page <= MAX_RADIO_PAGES) {
            val js = call("radio", "get_ordered_list", listOf("p" to page.toString()), Limits.MAX_LIST_BYTES) as? JsonObject ?: break
            val data = js["data"] as? JsonArray ?: break
            if (data.isEmpty()) break
            for (e in data) {
                val o = e as? JsonObject ?: continue
                val id = o.id("id") ?: continue
                val name = cleanText(o.text("name")) ?: continue
                val cmd = o.text("cmd")?.takeIf { it.length <= MAX_CMD } ?: continue
                val plain = addressIn(cmd)?.takeIf { !cmd.contains(mac, ignoreCase = true) && !cmd.contains(mac.replace(":", "%3A"), ignoreCase = true) }
                if (!announced) { sink.category(Category(ContentKind.LIVE, RADIO_GROUP, "Radio", order)); announced = true }
                sink.item(CatalogItem(
                    kind = ContentKind.LIVE, id = RADIO_ID + id, name = name, number = null, image = image(o.text("logo")),
                    categoryId = RADIO_GROUP, epgId = null, year = null, rating = null,
                    stream = plain?.let { StreamLocator.Direct(it) } ?: StreamLocator.Stalker(ContentKind.LIVE, RADIO_MARK + StalkerMac.hide(cmd, mac)),
                ))
                if (++count >= Limits.MAX_ITEMS_PER_KIND) return count
            }
            val perPage = js.text("max_page_items")?.toIntOrNull()?.coerceAtLeast(1) ?: data.size
            val total = js.text("total_items")?.toIntOrNull() ?: 0
            if (page * perPage >= total) break
            page++
        }
        return count
    }

    /**
     * The film and series categories only, as a MAG box does: their titles are asked for a page at
     * a time ([vodPage]) when a category opens, so even a catalogue of tens of thousands of films is
     * ready in seconds. Films and series a portal keeps together are Movies categories; a series
     * module of its own gives Series categories. Returns how many categories there were.
     */
    suspend fun loadVodCategories(sink: CatalogSink): Int {
        val vod = categoryList("vod")
        vod.forEachIndexed { position, (id, name, adult) -> sink.category(Category(ContentKind.MOVIE, id, name, position, adult = adult)) }
        // The Series section only when the portal's own series module holds something: many portals keep
        // every series in Video Club, and an empty Series section only confuses.
        val series = runCatching { categoryList("series") }.getOrNull().orEmpty()
            .takeIf { it.isNotEmpty() && (runCatching { vodPage(SERIES_MODULE + ALL, 1) }.getOrNull()?.items?.isNotEmpty() == true) }.orEmpty()
        series.forEachIndexed { position, (id, name, adult) -> sink.category(Category(ContentKind.SERIES, SERIES_MODULE + id, name, position, adult = adult)) }
        return vod.size + series.size
    }

    /** A portal list's categories (its own "All" left out): id, name, and whether it's for adults. */
    private suspend fun categoryList(type: String): List<Triple<String, String, Boolean>> =
        (call(type, "get_categories", emptyList(), Limits.MAX_ACCOUNT_BYTES) as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.id("id")?.takeIf { it != "*" } ?: return@mapNotNull null
            Triple(id, cleanText(o.text("title")) ?: return@mapNotNull null, o.text("censored") == "1")
        }.take(Limits.MAX_CATEGORIES_PER_KIND)

    /** One page of a category's titles, and whether more pages follow. */
    class VodPage(val items: List<CatalogItem>, val total: Int, val hasMore: Boolean)

    /**
     * Page [page] (from 1) of category [categoryId], newest first: [ALL] for everything, or a
     * series module category (its id starting with [SERIES_MODULE]). A page that doesn't arrive is
     * tried again a few times; null when it never does.
     */
    suspend fun vodPage(categoryId: String, page: Int): VodPage? {
        require(page >= 1)
        val module = categoryId.startsWith(SERIES_MODULE)
        val type = if (module) "series" else "vod"
        val portalId = if (module) categoryId.removePrefix(SERIES_MODULE) else categoryId
        val params = buildList {
            add("category" to portalId); add("genre" to "*"); add("sortby" to "added")
            if (!module) add("fav" to "0")
            add("p" to page.toString())
        }
        val js = pageWithRetries(type, params) ?: return null
        val data = js["data"] as? JsonArray ?: return VodPage(emptyList(), 0, false)
        val items = data.mapNotNull { e ->
            val obj = e as? JsonObject ?: return@mapNotNull null
            if (module) return@mapNotNull vodItem(obj, ContentKind.SERIES, categoryId, idPrefix = SERIES_MODULE)
            // In "All" each title says which category it's in.
            val category = if (portalId == ALL) obj.id("category_id") ?: ALL else portalId
            // As on a MAG box, a series in Video Club stays there, among the films (it opens on its seasons);
            // only the portal's own Series section goes under Series.
            vodItem(obj, ContentKind.MOVIE, category, idPrefix = "", series = obj.text("is_series") == "1")
        }
        val perPage = js.text("max_page_items")?.toIntOrNull()?.coerceAtLeast(1) ?: data.size.coerceAtLeast(1)
        val total = js.text("total_items")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        return VodPage(items, total, data.isNotEmpty() && page.toLong() * perPage < total)
    }

    /**
     * Tells the portal this box is still here (a MAG box does so every couple of minutes), keeping the
     * session alive. Returns a message the provider sent to the box, if there is one.
     */
    suspend fun keepAlive(): PortalMessage? {
        val js = call("watchdog", "get_events", listOf("event_active_id" to "0", "init" to "0", "cur_play_type" to "0"), Limits.MAX_ACCOUNT_BYTES) as? JsonObject
        val event = js?.get("data") as? JsonObject ?: return null
        if (event.text("event") != "send_msg") return null
        return PortalMessage(event.id("id") ?: return null, messageText(event.text("msg")) ?: return null)
    }

    /** The account details a MAG box shows under Account info; null parts the portal doesn't give. */
    suspend fun accountDetails(): PortalAccount? {
        val info = call("account_info", "get_main_info", emptyList(), Limits.MAX_ACCOUNT_BYTES) as? JsonObject ?: return null
        val plan = (info["tariff_plan"] as? JsonObject)?.text("name") ?: info.text("tariff_plan")
        // Some portals put the end date in another field ("phone": "Expire: 2027-01-31"), as sign-in reads it.
        return PortalAccount(cleanText(plan, 80), cleanText(info.text("ls"), 40), parseDate(info.text("end_date")) ?: parseDate(info.text("phone")))
    }

    /** The languages the portal offers its menus and names in (a MAG box's Settings, Localization). */
    suspend fun languages(): List<PortalLanguage> =
        (call("stb", "get_locales", emptyList(), Limits.MAX_ACCOUNT_BYTES) as? JsonArray).orEmpty().mapNotNull { e ->
            val obj = e as? JsonObject ?: return@mapNotNull null
            val code = obj.text("value")?.takeIf(::isLanguageCode) ?: return@mapNotNull null
            PortalLanguage(code, cleanText(obj.text("label"), 40) ?: code, obj.text("selected") in setOf("1", "true", "selected"))
        }.take(MAX_LANGUAGES)

    /** Chooses the portal's language, as a MAG box does; false when the portal refuses it. */
    suspend fun setLanguage(code: String): Boolean {
        if (!isLanguageCode(code)) return false
        return runCatching { call("stb", "set_locale", listOf("locale" to code, "city" to "0"), Limits.MAX_ACCOUNT_BYTES) }.isSuccess
    }

    /** Films and series whose name matches [text], from the portal itself (its first page). */
    suspend fun vodSearch(text: String): List<CatalogItem> {
        val q = cleanText(text, 60)?.takeIf { it.length >= 2 } ?: return emptyList()
        val js = pageWithRetries("vod", listOf("category" to ALL, "genre" to "*", "sortby" to "added", "search" to q, "fav" to "0", "p" to "1")) ?: return emptyList()
        return (js["data"] as? JsonArray).orEmpty().mapNotNull { e ->
            val obj = e as? JsonObject ?: return@mapNotNull null
            // A title the portal marks for adults never shows in Search, even when it doesn't say its category.
            if (obj.text("censored") == "1") return@mapNotNull null
            vodItem(obj, ContentKind.MOVIE, obj.id("category_id") ?: ALL, idPrefix = "", series = obj.text("is_series") == "1")
        }
    }

    /** One page of a list, tried again after a short pause when it doesn't arrive; null if it never does. */
    private suspend fun pageWithRetries(type: String, params: List<Pair<String, String>>): JsonObject? {
        for (attempt in 1..PAGE_TRIES) {
            try {
                return call(type, "get_ordered_list", params, Limits.MAX_LIST_BYTES) as? JsonObject
            } catch (e: ProviderException) {
                if (e.error !in PAGE_HICCUPS) throw e
                if (attempt < PAGE_TRIES) delay(PAGE_PAUSE_MS * attempt)
            }
        }
        return null
    }

    /** A series' seasons and episodes, asked for when its page opens. */
    suspend fun seriesDetails(seriesId: String): SeriesDetails {
        val module = seriesId.startsWith(SERIES_MODULE)
        val id = checkedId(seriesId.removePrefix(SERIES_MODULE))
        val type = if (module) "series" else "vod"
        val seasons = ArrayList<Season>()
        var total = 0
        val list = pagesOf(type, listOf("movie_id" to id, "season_id" to "0", "episode_id" to "0"))
        for ((i, s) in list.withIndex()) {
            val number = s.text("season_number")?.toIntOrNull() ?: Regex("\\d+").find(s.text("name").orEmpty())?.value?.toIntOrNull() ?: (i + 1)
            val name = cleanText(s.text("name")) ?: cleanText(s.text("season_name")) ?: "Season $number"
            val cmd = s.text("cmd")?.takeIf { it.length <= MAX_CMD }
            val numbers = (s["series"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }.orEmpty()
            val episodes = if (cmd != null && numbers.isNotEmpty()) {
                // Older portals: one command per season, the episode chosen by number.
                numbers.sorted().map { n -> Episode("$id-$number-$n", number, n, "Episode $n", null, null, null, StreamLocator.Stalker(ContentKind.SERIES, StalkerMac.hide(cmd, mac), n)) }
            } else {
                // Newer portals: the season lists its episodes, each with its own command.
                val seasonId = s.id("id") ?: continue
                val eps = pagesOf(type, listOf("movie_id" to id, "season_id" to seasonId, "episode_id" to "0"))
                eps.mapIndexedNotNull { j, ep ->
                    // Its number, else the one in its name ("Episode 12"), else its place in the list.
                    val n = ep.text("series_number")?.toIntOrNull() ?: Regex("\\d+").find(ep.text("name").orEmpty())?.value?.toIntOrNull() ?: (j + 1)
                    val epCmd = ep.text("cmd")?.takeIf { it.length <= MAX_CMD }
                    // The newest portals list episodes without a command: it's in the episode's files, asked for when it plays.
                    val locator = if (epCmd != null) StreamLocator.Stalker(ContentKind.SERIES, StalkerMac.hide(epCmd, mac))
                        else StreamLocator.Stalker(ContentKind.SERIES, "", movieId = id, seasonId = seasonId, episodeId = ep.id("id") ?: return@mapIndexedNotNull null)
                    Episode("$id-$number-$n", number, n, cleanText(ep.text("name")) ?: "Episode $n", cleanText(ep.text("description"), Limits.MAX_PLOT_LENGTH), null, image(ep.text("screenshot_uri") ?: ep.text("pic")), locator)
                }
            }
            total += episodes.size
            if (total > Limits.MAX_EPISODES) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
            if (episodes.isNotEmpty()) seasons += Season(number, name, episodes)
        }
        return SeriesDetails(Details(null, null, null, null, null, null, null, null, null), seasons.sortedBy { it.number })
    }

    /** Turns an item's command into the address to play, for this session only. */
    suspend fun playAddress(locator: StreamLocator.Stalker): ProviderUrl {
        // A TV Archive programme: the portal links it as its archive, from its own programme id.
        if (locator.archive) return linkFor("tv_archive", locator.cmd, null) ?: throw ProviderException(ProviderError.BAD_RESPONSE)
        val type = if (locator.kind == ContentKind.LIVE) "itv" else "vod"
        // An episode listed without a command: linked through its file, as a MAG box does.
        if (locator.episodeId != null && locator.movieId != null && locator.seasonId != null) {
            return fileLink(type, locator.movieId, locator.seasonId, locator.episodeId) ?: throw ProviderException(ProviderError.BAD_RESPONSE)
        }
        // A radio station plays its own address, as a MAG box plays it (asking the TV channels' link maker
        // for one gets a link that doesn't work). One carrying the MAC goes only to the portal's own server.
        if (locator.cmd.startsWith(RADIO_MARK)) {
            val radio = StalkerMac.restore(locator.cmd.removePrefix(RADIO_MARK), mac)
            addressIn(radio)?.takeIf { a -> !a.host.equals("localhost", ignoreCase = true) && (!StalkerMac.hide(radio, mac).contains(StalkerMac.PLACEHOLDER) || sameServer(a)) }?.let { return it }
            linkFor(type, radio, null)?.let { return it }
            throw ProviderException(ProviderError.BAD_RESPONSE)
        }
        val cmd = StalkerMac.restore(locator.cmd, mac)
        // A film whose command isn't an address: through its file first, as a MAG box does (newer
        // Ministra portals answer slowly, or not at all, when asked with the film's own command).
        if (locator.kind == ContentKind.MOVIE && locator.movieId != null && addressIn(cmd) == null) fileLink(type, locator.movieId, "0", "0")?.let { return it }
        linkFor(type, cmd, locator.episode)?.let { return it }
        throw ProviderException(ProviderError.BAD_RESPONSE)
    }

    /**
     * The versions (files) a film or episode has, as a MAG box lists them to choose from; empty when
     * the portal lists none, or it isn't a portal film or episode.
     */
    suspend fun versions(locator: StreamLocator.Stalker): List<dev.hew7.tv.core.provider.TitleVersion> {
        if (locator.archive || locator.kind == ContentKind.LIVE) return emptyList()
        val movie = locator.movieId ?: return emptyList()
        val files = pagesOf("vod", listOf("movie_id" to checkedId(movie), "season_id" to checkedId(locator.seasonId ?: "0"), "episode_id" to checkedId(locator.episodeId ?: "0")))
        return files.mapIndexedNotNull { i, f ->
            val id = f.id("id") ?: return@mapIndexedNotNull null
            val label = listOfNotNull(cleanText(f.text("name"), 60), cleanText(f.text("quality"), 20), cleanText(f.text("languages"), 30))
                .distinct().joinToString(" ").ifEmpty { "Version ${i + 1}" }
            dev.hew7.tv.core.provider.TitleVersion(id, label, f.text("cmd")?.takeIf { it.length <= MAX_CMD })
        }.take(MAX_VERSIONS)
    }

    /** The address to play [version] of a film or episode, linked the way a MAG box links a file. */
    suspend fun versionAddress(version: dev.hew7.tv.core.provider.TitleVersion): ProviderUrl? {
        val id = checkedId(version.id)
        version.cmd?.takeIf { it.startsWith("/media/") }?.let { cmd -> portalLink("vod", cmd, null)?.let { return it } }
        portalLink("vod", "/media/file_$id.mpg", null)?.let { return it }
        return version.cmd?.let(::addressIn)?.takeIf { !it.host.equals("localhost", ignoreCase = true) }
    }

    /**
     * The address to play for [cmd]: the link the portal makes from it, or, when it makes none, a
     * real address already in the command (never one on the device itself).
     */
    /** True when [address] is on the portal's own server (where the MAC may go). */
    private fun sameServer(address: ProviderUrl): Boolean =
        address.host.equals((endpoint ?: config.portal).host, ignoreCase = true) || address.host.equals(config.portal.host, ignoreCase = true)

    private suspend fun linkFor(type: String, cmd: String, episode: Int?): ProviderUrl? =
        portalLink(type, cmd, episode) ?: addressIn(cmd)?.takeIf { !it.host.equals("localhost", ignoreCase = true) }

    /** The link the portal makes for [cmd] (with its temporary token, where it uses one); null when it makes none. */
    private suspend fun portalLink(type: String, cmd: String, episode: Int?): ProviderUrl? {
        val params = listOf("cmd" to cmd, "series" to (episode?.toString() ?: ""), "forced_storage" to "0", "disable_ad" to "0", "download" to "0")
        return addressIn(runCatching { (call(type, "create_link", params, Limits.MAX_ACCOUNT_BYTES) as? JsonObject)?.text("cmd") }.getOrNull())
    }

    /**
     * A title's (season "0" and episode "0" for a film) or an episode's link through its files, the
     * way a MAG box asks: the portal makes the link for "/media/file_<file id>.mpg" and adds the
     * temporary token its storage needs. A file's own command, when it's a storage address, isn't
     * linkable that way and plays only with that token, so it's the last resort.
     */
    private suspend fun fileLink(type: String, movieId: String, seasonId: String, episodeId: String): ProviderUrl? {
        val files = pagesOf("vod", listOf("movie_id" to checkedId(movieId), "season_id" to checkedId(seasonId), "episode_id" to checkedId(episodeId)))
        for (file in files) {
            val cmd = file.text("cmd")?.takeIf { it.length <= MAX_CMD }
            if (cmd != null && cmd.startsWith("/media/")) portalLink(type, cmd, null)?.let { return it }
            file.id("id")?.let { id -> portalLink(type, "/media/file_$id.mpg", null)?.let { return it } }
        }
        val last = files.firstNotNullOfOrNull { f -> f.text("cmd")?.takeIf { it.length <= MAX_CMD }?.let(::addressIn) }
        return last
    }

    // ---- requests ----

    private suspend fun handshake() {
        // Once an address has answered, later handshakes (another model, a new session) stay on it.
        endpoint?.let { known -> if (tryHandshake(listOf(known), probing = false) == null) return }
        val typed = config.portal
        // 1. The usual paths on the address as typed.
        var last = tryHandshake(endpoints(typed), probing = false) ?: return
        // 2. Like a MAG box: an address that forwards elsewhere (a short name leading to the real
        // portal) is followed, and the usual paths are tried where it lands.
        // No portal headers: they carry the MAC, and a MAG box loading a page doesn't send it either.
        val landing = runCatching { fetcher.landing(typed.at("/")) }.getOrNull()
        val forwards = landing != null && (landing.host != typed.host || landing.port != typed.port || landing.scheme != typed.scheme)
        if (forwards) {
            last = tryHandshake(endpoints(landing!!), probing = false)?.let { if (last.error == ProviderError.SERVER_ERROR) it else last } ?: return
        }
        // 3. Typed without a port (and not forwarding to the real portal): the usual portal ports. A
        // port that's closed or silent there says nothing about the address, so it never hides what
        // the usual places answered.
        if (typed.port == null && !forwards) tryHandshake(COMMON_PORTS.flatMap { port -> typed.withPort(port).let { listOf(it.at("/portal.php"), it.at("/stalker_portal/server/load.php")) } }, probing = true) ?: return
        endpoint = null
        // Every usual place answered "nothing here": the address isn't a portal.
        // A portal reached through its forward that only errors is having trouble, not missing.
        throw if (!forwards && (last.error == ProviderError.SERVER_ERROR || last.error == ProviderError.BAD_RESPONSE)) ProviderException(ProviderError.NOT_A_PORTAL) else last
    }

    /**
     * Tries the handshake at each of [candidates] in turn; null once one answers, else the error to
     * report. A refusal is final (it says the address is right), except while [probing] other ports,
     * where a timeout only means that port isn't the one.
     */
    private suspend fun tryHandshake(candidates: List<ProviderUrl>, probing: Boolean): ProviderException? {
        var last: ProviderException? = null
        for (candidate in candidates) {
            try {
                endpoint = candidate
                token = null
                val js = call("stb", "handshake", listOf("token" to "", "prehash" to "0"), Limits.MAX_ACCOUNT_BYTES) as? JsonObject
                val t = js?.text("token")?.takeIf { it.length <= 256 && it.all(Char::isLetterOrDigit) }
                if (t != null) { token = t; return null }
                last = ProviderException(ProviderError.BAD_RESPONSE)
            } catch (e: ProviderException) {
                if (e.error in FINAL && !(probing && e.error in PROBE_MISSES)) throw e
                last = e
            }
        }
        return last ?: ProviderException(ProviderError.BAD_RESPONSE)
    }

    /** The portal's API address at [p]: from what was typed, then the usual places. */
    private fun endpoints(p: ProviderUrl): List<ProviderUrl> {
        val path = p.path.trimEnd('/')
        val base = if (path.contains("/stalker_portal")) path.substringBefore("/stalker_portal") + "/stalker_portal" else null
        return buildList {
            if (path.endsWith(".php")) add(p.at(path))
            if (base != null) add(p.at("$base/server/load.php"))
            add(p.at("/portal.php"))
            add(p.at("/server/load.php"))
            add(p.at("/stalker_portal/server/load.php"))
        }.distinct()
    }

    /**
     * A portal call. Sessions run out (some portals after minutes): an answer that isn't the portal's
     * usual reply, once signed in, is taken for that, so the client signs in again (same model) and
     * asks once more. A long load may need that many times; but if signing in again doesn't help
     * (twice in a row with no good answer between), or it has happened [MAX_RE_SIGN_INS] times in
     * all, the error stands, so a broken portal can't keep the client looping.
     */
    private suspend fun call(type: String, action: String, params: List<Pair<String, String>>, maxBytes: Long): JsonElement? {
        try {
            return request(type, action, params, maxBytes).also { reSignInsInARow = 0 }
        } catch (e: ProviderException) {
            if (!signedIn || e.error != ProviderError.BAD_RESPONSE || reSignInsInARow >= 2 || reSignIns >= MAX_RE_SIGN_INS) throw e
        }
        reSignIns++
        reSignInsInARow++
        signedIn = false
        profile()
        signedIn = true
        return request(type, action, params, maxBytes).also { reSignInsInARow = 0 }
    }

    private suspend fun request(type: String, action: String, params: List<Pair<String, String>>, maxBytes: Long): JsonElement? {
        val url = (endpoint ?: throw ProviderException(ProviderError.BAD_RESPONSE)).let { ep ->
            ep.at(ep.path, listOf("type" to type, "action" to action) + params + ("JsHttpRequest" to "1-xml"))
        }
        val root = fetcher.fetch(url, maxBytes, headers = headers()) { source ->
            try {
                json.decodeFromBufferedSource(JsonElement.serializer(), source)
            } catch (e: SerializationException) {
                throw ProviderException(ProviderError.BAD_RESPONSE, e)
            } catch (e: IllegalArgumentException) {
                throw ProviderException(ProviderError.BAD_RESPONSE, e)
            }
        }
        return (root as? JsonObject)?.get("js") ?: throw ProviderException(ProviderError.BAD_RESPONSE)
    }

    private suspend fun pagesOf(type: String, params: List<Pair<String, String>>): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var page = 1
        while (page <= MAX_DETAIL_PAGES) {
            val js = call(type, "get_ordered_list", params + ("p" to page.toString()), Limits.MAX_DETAILS_BYTES) as? JsonObject ?: break
            val data = js["data"] as? JsonArray ?: break
            if (data.isEmpty()) break
            data.forEach { (it as? JsonObject)?.let(out::add) }
            val perPage = js.text("max_page_items")?.toIntOrNull()?.coerceAtLeast(1) ?: data.size
            val total = js.text("total_items")?.toIntOrNull() ?: 0
            if (page * perPage >= total) break
            page++
        }
        return out
    }

    private fun headers(): Map<String, String> = buildMap {
        put("User-Agent", MODELS[model].userAgent)
        put("X-User-Agent", "Model: ${MODELS[model].name}; Link: WiFi")
        put("Cookie", "mac=${ProviderUrl.encodeQuery(mac)}; stb_lang=en; timezone=${ProviderUrl.encodeQuery(timeZone)}")
        put("Referer", config.portal.full())
        token?.let { put("Authorization", "Bearer $it") }
    }

    private fun profileParams() = listOf(
        "hd" to "1", "ver" to "ImageDescription: 0.2.18-r23-${MODELS[model].name.removePrefix("MAG")}; ImageDate: Thu Sep 13 11:31:16 EEST 2018; PORTAL version: 5.6.2; API Version: JS API version: 343",
        "num_banks" to "2", "sn" to identity.serial, "stb_type" to MODELS[model].name, "client_type" to "STB", "image_version" to "218",
        "video_out" to "hdmi", "device_id" to identity.deviceId, "device_id2" to identity.deviceId2, "signature" to identity.signature,
        "auth_second_step" to "1", "hw_version" to MODELS[model].hardware, "not_valid_token" to "0", "api_signature" to "262",
    )

    // ---- reading ----

    private fun channel(obj: JsonObject): CatalogItem? {
        val id = obj.id("id") ?: return null
        val name = cleanText(obj.text("name")) ?: return null
        val cmd = obj.text("cmd")?.takeIf { it.length <= MAX_CMD } ?: return null
        return CatalogItem(
            kind = ContentKind.LIVE, id = id, name = name,
            number = obj.text("number")?.toIntOrNull()?.takeIf { it in 0..99_999 },
            image = image(obj.text("logo")),
            categoryId = obj.id("tv_genre_id"),
            epgId = cleanText(obj.text("xmltv_id"), Limits.MAX_ID_LENGTH),
            stream = StreamLocator.Stalker(ContentKind.LIVE, StalkerMac.hide(cmd, mac)),
            year = null, rating = null,
            // In the portal's TV Archive: for as long as it says (in hours), else a week, as is usual.
            archiveDays = if (obj.text("archive") == "1" || obj.text("enable_tv_archive") == "1")
                (obj.text("tv_archive_duration")?.toIntOrNull()?.let { (it + 23) / 24 } ?: DEFAULT_ARCHIVE_DAYS).coerceIn(1, MAX_ARCHIVE_DAYS) else 0,
        )
    }

    /**
     * A channel's programmes on [date] ("2026-11-29", as the portal's TV Archive lists a day), oldest
     * first; those the portal has in its archive can play ([ArchiveProgramme.playable]).
     */
    suspend fun archiveDay(channelId: String, date: String): List<ArchiveProgramme> {
        val ch = checkedId(channelId)
        if (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(date)) return emptyList()
        val out = ArrayList<ArchiveProgramme>()
        var page = 1
        while (page <= MAX_DETAIL_PAGES) {
            val js = call("epg", "get_simple_data_table", listOf("ch_id" to ch, "date" to date, "p" to page.toString()), Limits.MAX_DETAILS_BYTES) as? JsonObject ?: break
            val data = js["data"] as? JsonArray ?: break
            if (data.isEmpty()) break
            for (e in data) {
                val obj = e as? JsonObject ?: continue
                val start = obj.text("start_timestamp")?.toLongOrNull() ?: continue
                val stop = obj.text("stop_timestamp")?.toLongOrNull()?.takeIf { it > start } ?: continue
                out += ArchiveProgramme(
                    id = obj.id("id") ?: continue, title = cleanText(obj.text("name")) ?: continue,
                    start = start, stop = stop, playable = obj.text("mark_archive") == "1",
                    description = cleanText(obj.text("descr"), Limits.MAX_PLOT_LENGTH),
                )
            }
            val perPage = js.text("max_page_items")?.toIntOrNull()?.coerceAtLeast(1) ?: data.size
            val total = js.text("total_items")?.toIntOrNull() ?: 0
            if (page * perPage >= total) break
            page++
        }
        return out.distinctBy { it.id }.sortedBy { it.start }
    }

    /**
     * The portal's own TV guide, as a MAG box reads it: every channel's programmes for about the next
     * [hours] hours, handed to [sink] under the channel key "portal:<channel id>". Returns how many.
     */
    suspend fun guide(hours: Int, sink: (dev.hew7.tv.core.guide.Programme) -> Unit): Int {
        val js = call("itv", "get_epg_info", listOf("period" to hours.coerceIn(1, 24).toString()), Limits.MAX_GUIDE_DOWNLOAD_BYTES) as? JsonObject ?: return 0
        var count = 0
        fun one(channelId: String?, obj: JsonObject) {
            if (count >= Limits.MAX_PROGRAMMES) return
            val ch = channelId ?: obj.id("ch_id") ?: return
            val start = obj.text("start_timestamp")?.toLongOrNull() ?: return
            val stop = obj.text("stop_timestamp")?.toLongOrNull()?.takeIf { it > start } ?: return
            val title = cleanText(obj.text("name")) ?: return
            sink(dev.hew7.tv.core.guide.Programme(PORTAL_GUIDE + ch, start, stop, title, cleanText(obj.text("descr"), Limits.MAX_PLOT_LENGTH)))
            count++
        }
        // Keyed by channel id, or one list where each programme names its channel.
        when (val data = js["data"]) {
            is JsonObject -> data.forEach { (key, list) ->
                val ch = key.takeIf { it.length <= Limits.MAX_ID_LENGTH && it.all(::isIdChar) }
                (list as? JsonArray)?.forEach { (it as? JsonObject)?.let { o -> one(ch, o) } }
            }
            is JsonArray -> data.forEach { (it as? JsonObject)?.let { o -> one(null, o) } }
            else -> Unit
        }
        return count
    }

    /** How a TV Archive programme is asked for when it plays. */
    fun archiveLocator(programme: ArchiveProgramme) = StreamLocator.Stalker(ContentKind.LIVE, "auto /media/${programme.id}.mpg", archive = true)

    /** A film or series title; a [series] has no play address of its own (its episodes do). */
    private fun vodItem(obj: JsonObject, kind: ContentKind, categoryId: String, idPrefix: String, series: Boolean = kind == ContentKind.SERIES): CatalogItem? {
        val id = obj.id("id") ?: return null
        val name = cleanText(obj.text("name")) ?: return null
        val cmd = obj.text("cmd")?.takeIf { it.length <= MAX_CMD }
        if (!series && cmd == null) return null
        return CatalogItem(
            kind = kind, id = idPrefix + id, name = name, number = null,
            image = image(obj.text("screenshot_uri") ?: obj.text("pic") ?: obj.text("cover_big")),
            categoryId = categoryId, epgId = null,
            stream = if (series) null else StreamLocator.Stalker(kind, StalkerMac.hide(cmd!!, mac), movieId = idPrefix + id),
            year = cleanText(obj.text("year"), 8)?.take(4),
            rating = cleanText(obj.text("rating_imdb"), 8)?.takeIf { it != "0" && it != "N/A" },
            added = parseDate(obj.text("added")),
        )
    }

    /** Logos and posters: full addresses, or paths on the portal itself. */
    private fun image(raw: String?): String? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // A path on the portal: the one actually reached, which may be where the typed address forwards.
        if (s.startsWith("/")) return M3uParser.checkedImage((endpoint ?: config.portal).origin + s)
        return M3uParser.checkedImage(s)
    }

    private fun checkedId(id: String): String {
        if (id.isEmpty() || id.length > Limits.MAX_ID_LENGTH || !id.all(::isIdChar)) throw ProviderException(ProviderError.INVALID_ADDRESS)
        return id
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it.length <= Limits.MAX_URL_LENGTH }

    private fun JsonObject.id(key: String): String? = text(key)?.takeIf { it.length <= Limits.MAX_ID_LENGTH && it.all(::isIdChar) }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** Pages of films and series read per load: about 20,000 titles at the usual 14 a page. */
        const val MAX_PAGES = 1500
        private const val PAGE_TRIES = 3
        private const val PAGE_PAUSE_MS = 2_000L
        /** Failures worth trying a page again for: the network or the server, not a refusal. */
        private val PAGE_HICCUPS = setOf(ProviderError.CANNOT_CONNECT, ProviderError.TIMEOUT, ProviderError.SERVER_ERROR, ProviderError.BAD_RESPONSE)
        private const val MAX_DETAIL_PAGES = 50
        private const val MAX_CMD = 2048
        const val SERIES_MODULE = "S"
        /** The Live TV group the portal's radio stations go in, and the start of their ids. */
        const val RADIO_GROUP = "hew7-radio"
        /** Put before a radio station's command, so it plays as a radio station does (see playAddress). */
        private const val RADIO_MARK = "{hew7-radio}"
        private const val RADIO_ID = "R"
        private const val MAX_RADIO_PAGES = 60
        /** A portal's own "everything" category. */
        const val ALL = "*"

        /** The portal sections the app knows, in a MAG box's menu order. */
        val SECTIONS = listOf("tv", "vclub", "sclub", "radio", "tv_archive", "karaoke", "audioclub")
        private val FINAL = setOf(ProviderError.NOT_ENCRYPTED, ProviderError.REDIRECT_BLOCKED, ProviderError.WRONG_LOGIN, ProviderError.TIMEOUT, ProviderError.TURNED_AWAY)
        /** What a port that isn't the portal's looks like while trying others: closed, silent, or not plain http. */
        private val PROBE_MISSES = setOf(ProviderError.TIMEOUT, ProviderError.NOT_ENCRYPTED)

        /** Ports portals usually use besides the default one, tried when none was typed. */
        private val COMMON_PORTS = listOf(8080, 80, 8000, 2095, 25461)

        /** A MAG model as a portal sees it: its name (stb_type), browser and hardware version. */
        private class Model(val name: String, val userAgent: String, val hardware: String)

        private const val UA_MAG250 = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
        private const val UA_NEWER = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 4 rev: 2721 Mobile Safari/533.3"
        // Fifth-generation boxes name themselves in their browser string, as seen from real MAG520/524/540 boxes.
        private const val UA_MAG540 = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG540 stbapp ver: 5 rev: 980 Mobile Safari/533.3"
        private const val UA_MAG524 = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG524 stbapp ver: 5 rev: 1640 Mobile Safari/533.3"

        /**
         * Tried in this order, newest first: a portal that tailors films to the box then sees a 4K box;
         * one that takes only older boxes refuses the newer ones and the next is tried.
         * shortcut: the 5th-generation hardware version isn't published, so the MAG424's is sent; replace it if a portal refuses them.
         */
        private val MODELS = listOf(
            Model("MAG540", UA_MAG540, "2.6-IB-00"),
            Model("MAG524", UA_MAG524, "2.6-IB-00"),
            Model("MAG424", UA_NEWER, "2.6-IB-00"),
            Model("MAG322", UA_NEWER, "2.6-IB-00"),
            Model("MAG254", UA_NEWER, "2.6-IB-00"),
            Model("MAG250", UA_MAG250, "1.7-BD-00"),
        )

        /** The models a viewer can choose, newest first. */
        val MODEL_NAMES: List<String> = MODELS.map { it.name }

        /** The model a portal last took: its own streams are asked for as that same box. */
        @kotlin.concurrent.Volatile
        private var streamModel = MODELS.lastIndex
        val streamUserAgent: String get() = MODELS[streamModel].userAgent
        val streamXUserAgent: String get() = "Model: ${MODELS[streamModel].name}; Link: WiFi"

        /** Answers that may mean "not this model" (an unknown MAC looks the same, so all are tried). */
        private val MODEL_REFUSED = setOf(ProviderError.WRONG_LOGIN, ProviderError.ACCOUNT_NOT_ACTIVE)
        private const val MAX_RE_SIGN_INS = 200

        /**
         * Per portal and MAC (a hash, never the MAC itself): the model it took, kept in memory only.
         * Replaced whole, never changed in place, so readers on other threads always see a complete map.
         */
        @kotlin.concurrent.Volatile
        private var accepted: Map<String, Int> = emptyMap()
        private const val MAX_REMEMBERED = 32

        private fun acceptedModel(key: String): Int? = accepted[key]

        private fun rememberModel(key: String, index: Int) {
            val now = accepted
            if (now[key] == index) return
            accepted = (if (now.size >= MAX_REMEMBERED) emptyMap() else now) + (key to index)
        }

        private fun isIdChar(c: Char) = c.isLetterOrDigit() || c == '-' || c == '_' || c == '*'

        /** "ffmpeg http://…" or a bare address → the address, if it is a valid http(s) one. */
        internal fun addressIn(cmd: String?): ProviderUrl? {
            val s = cmd?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val address = s.substringAfterLast(' ')
            return (ProviderUrl.parse(address) as? UrlCheck.Valid)?.url
        }

        /** "2024-05-10 12:30:00" or "2024-05-10" (or the first such date in the text) → seconds since 1970. */
        private const val MAX_MESSAGE = 500
        private const val DEFAULT_ARCHIVE_DAYS = 7
        private const val MAX_VERSIONS = 12
        /** Starts a portal channel's key in the TV guide ("portal:123"), matched to channel 123. */
        const val PORTAL_GUIDE = "portal:"
        private const val MAX_ARCHIVE_DAYS = 31
        private const val MAX_LANGUAGES = 40

        /**
         * A provider's message as plain text: portals send it as a scrap of web page, so line breaks
         * are kept, tags dropped and the usual entities turned back into characters; each line cleaned.
         */
        fun messageText(raw: String?): String? {
            if (raw == null) return null
            val text = raw.take(MAX_MESSAGE * 4)
                .replace(Regex("(?i)<\\s*br\\s*/?>|</\\s*(p|div|li|h\\d)\\s*>"), "\n")
                .replace(Regex("<[^>]*>"), "")
                .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&amp;", "&")
            val lines = text.split('\n').mapNotNull { cleanText(it, MAX_MESSAGE) }
            return lines.joinToString("\n").take(MAX_MESSAGE).ifEmpty { null }
        }

        /** A locale code such as "en_GB.utf8": letters, digits and a few marks, short. */
        fun isLanguageCode(code: String) = code.length in 2..16 && code.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }

        internal fun parseDate(text: String?): Long? {
            val m = Regex("(\\d{4})-(\\d{2})-(\\d{2})(?:[ T](\\d{2}):(\\d{2})(?::(\\d{2}))?)?").find(text ?: return null) ?: return null
            val (y, mo, d) = Triple(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            if (y !in 2000..2100 || mo !in 1..12 || d !in 1..31) return null
            val h = m.groupValues[4].toIntOrNull() ?: 0
            val mi = m.groupValues[5].toIntOrNull() ?: 0
            val s = m.groupValues[6].toIntOrNull() ?: 0
            return daysFromCivil(y, mo, d) * 86_400L + h * 3600 + mi * 60 + s
        }

        // Days since 1970-01-01 for a Gregorian date (Howard Hinnant's algorithm).
        private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
            val y = if (month <= 2) year - 1 else year
            val era = (if (y >= 0) y else y - 399) / 400
            val yoe = y - era * 400
            val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
            val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
            return era * 146_097L + doe - 719_468
        }
    }
}
