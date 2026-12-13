package dev.hew7.tv.core.provider.xtream

import dev.hew7.tv.core.provider.CatchUp
import dev.hew7.tv.core.provider.AccountInfo
import dev.hew7.tv.core.provider.CatalogItem
import dev.hew7.tv.core.provider.CatalogSink
import dev.hew7.tv.core.provider.Category
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.Details
import dev.hew7.tv.core.provider.Episode
import dev.hew7.tv.core.provider.Season
import dev.hew7.tv.core.provider.SeriesDetails
import kotlinx.serialization.json.JsonArray
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.core.provider.m3u.M3uParser
import dev.hew7.tv.core.security.Limits
import dev.hew7.tv.core.security.cleanText
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.json.okio.decodeBufferedSourceToSequence
import okio.BufferedSource

/**
 * Reads Xtream API answers. Servers differ wildly (numbers sent as text, missing fields, `null`s),
 * so every field is read leniently and checked; an entry missing its id or name is skipped.
 * Arrays are read one element at a time, so a 100,000-item list never sits in memory whole.
 */
@OptIn(ExperimentalSerializationApi::class)
object XtreamParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun account(source: BufferedSource): AccountInfo {
        val root = decode { json.decodeFromBufferedSource(JsonObject.serializer(), source) }
        val user = root["user_info"] as? JsonObject ?: throw ProviderException(ProviderError.BAD_RESPONSE)
        val auth = user.text("auth")
        if (auth != "1" && auth != "true") throw ProviderException(ProviderError.WRONG_LOGIN)
        val status = cleanText(user.text("status"), 32)
        val expires = user.text("exp_date")?.toLongOrNull()?.takeIf { it > 0 }
        // The server's time zone, for catch-up times; only a zone Java knows is kept.
        val zone = (root["server_info"] as? JsonObject)?.text("timezone")?.trim()?.take(64)
            ?.takeIf { z -> runCatching { java.time.ZoneId.of(z) }.isSuccess }
        val info = AccountInfo(status, zone, expires, user.text("max_connections")?.toIntOrNull())
        when {
            status != null && status.equals("Expired", ignoreCase = true) -> throw ProviderException(ProviderError.ACCOUNT_EXPIRED)
            status != null && !status.equals("Active", ignoreCase = true) -> throw ProviderException(ProviderError.ACCOUNT_NOT_ACTIVE)
        }
        return info
    }

    /** Reads a category list; returns how many were accepted. */
    fun categories(kind: ContentKind, source: BufferedSource, sink: CatalogSink): Int {
        var n = 0
        forEachObject(source) { obj ->
            val id = cleanText(obj.text("category_id"), Limits.MAX_ID_LENGTH) ?: return@forEachObject false
            val name = cleanText(obj.text("category_name")) ?: return@forEachObject false
            if (n >= Limits.MAX_CATEGORIES_PER_KIND) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
            // "0" (or nothing) means the category sits at the top.
            val parent = cleanText(obj.text("parent_id"), Limits.MAX_ID_LENGTH)?.takeIf { it != "0" && it != id }
            sink.category(Category(kind, id, name, n, parent))
            n++
            true
        }
        return n
    }

    /** Reads a live, movie or series list. Returns (accepted, skipped). */
    fun items(kind: ContentKind, source: BufferedSource, sink: CatalogSink, onProgress: (Int) -> Unit): Pair<Int, Int> {
        var accepted = 0
        var skipped = 0
        forEachObject(source) { obj ->
            val item = toItem(kind, obj)
            if (item == null) {
                skipped++
            } else {
                if (accepted >= Limits.MAX_ITEMS_PER_KIND) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
                sink.item(item)
                accepted++
                if (accepted % 500 == 0) onProgress(accepted)
            }
            true
        }
        onProgress(accepted)
        return accepted to skipped
    }

    internal fun toItem(kind: ContentKind, obj: JsonObject): CatalogItem? {
        val idKey = if (kind == ContentKind.SERIES) "series_id" else "stream_id"
        val id = obj.text(idKey)?.takeIf { it.length <= Limits.MAX_ID_LENGTH && it.all(::isIdChar) } ?: return null
        val name = cleanText(obj.text("name")) ?: return null
        val image = M3uParser.checkedImage(obj.text(if (kind == ContentKind.SERIES) "cover" else "stream_icon"))
        val extension = obj.text("container_extension")?.lowercase()?.takeIf { it.length <= 8 && it.all(Char::isLetterOrDigit) }
        return CatalogItem(
            kind = kind,
            id = id,
            name = name,
            number = obj.text("num")?.toIntOrNull()?.takeIf { it in 0..99_999 },
            image = image,
            categoryId = cleanText(obj.text("category_id"), Limits.MAX_ID_LENGTH),
            epgId = if (kind == ContentKind.LIVE) cleanText(obj.text("epg_channel_id"), Limits.MAX_ID_LENGTH) else null,
            stream = if (kind == ContentKind.SERIES) null else StreamLocator.Xtream(kind, id, extension),
            year = cleanText(obj.text("year") ?: obj.text("releaseDate")?.take(4), 8),
            rating = cleanText(obj.text("rating"), 8),
            // Movies give "added", series "last_modified"; anything outside 2000–2100 is ignored.
            added = (obj.text("added") ?: obj.text("last_modified"))?.toLongOrNull()?.takeIf { it in ADDED_RANGE },
            // Catch-up: "tv_archive" 1, for "tv_archive_duration" days.
            archiveDays = if (kind == ContentKind.LIVE && obj.text("tv_archive") == "1") CatchUp.days(obj.text("tv_archive_duration")) else 0,
        )
    }

    private val ADDED_RANGE = 946_684_800L..4_102_444_800L

    /** Reads `get_vod_info`. */
    fun movieDetails(source: BufferedSource): Details {
        val root = decode { json.decodeFromBufferedSource(JsonElement.serializer(), source) } as? JsonObject
            ?: throw ProviderException(ProviderError.BAD_RESPONSE)
        return details(root["info"] as? JsonObject ?: JsonObject(emptyMap()))
    }

    /**
     * Reads `get_series_info`. Episodes come either as `{"1": [..], "2": [..]}` or as a list of
     * lists, depending on the server; both are accepted.
     */
    fun seriesDetails(source: BufferedSource): SeriesDetails {
        val root = decode { json.decodeFromBufferedSource(JsonElement.serializer(), source) } as? JsonObject
            ?: throw ProviderException(ProviderError.BAD_RESPONSE)
        val details = details(root["info"] as? JsonObject ?: JsonObject(emptyMap()))
        val seasonNames = HashMap<Int, String>()
        (root["seasons"] as? JsonArray)?.forEach { s ->
            val obj = s as? JsonObject ?: return@forEach
            val n = obj.text("season_number")?.toIntOrNull() ?: return@forEach
            cleanText(obj.text("name"))?.let { seasonNames[n] = it }
        }
        val groups: List<JsonElement> = when (val e = root["episodes"]) {
            is JsonObject -> e.values.toList()
            is JsonArray -> e.toList()
            else -> emptyList()
        }
        val bySeason = sortedMapOf<Int, MutableList<Episode>>()
        var total = 0
        for (group in groups) {
            for (raw in group as? JsonArray ?: continue) {
                val obj = raw as? JsonObject ?: continue
                val episode = episode(obj) ?: continue
                if (++total > Limits.MAX_EPISODES) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
                bySeason.getOrPut(episode.season) { ArrayList() } += episode
            }
        }
        val seasons = bySeason.map { (n, list) ->
            Season(n, seasonNames[n] ?: "Season $n", list.sortedWith(compareBy({ it.number ?: Int.MAX_VALUE }, { it.title })))
        }
        return SeriesDetails(details, seasons)
    }

    private fun details(info: JsonObject): Details {
        val backdrop = when (val b = info["backdrop_path"]) {
            is JsonArray -> (b.firstOrNull() as? JsonPrimitive)?.contentOrNull
            is JsonPrimitive -> b.contentOrNull
            else -> null
        }
        return Details(
            plot = cleanText(info.text("plot") ?: info.text("description"), Limits.MAX_PLOT_LENGTH),
            genre = cleanText(info.text("genre")),
            cast = cleanText(info.text("cast") ?: info.text("actors"), Limits.MAX_NAME_LENGTH * 2),
            director = cleanText(info.text("director")),
            duration = cleanText(info.text("duration"), 16),
            year = cleanText(info.text("releasedate") ?: info.text("releaseDate") ?: info.text("release_date"), 10)?.take(4),
            rating = cleanText(info.text("rating"), 8)?.takeIf { it != "0" },
            poster = M3uParser.checkedImage(info.text("movie_image") ?: info.text("cover")),
            backdrop = M3uParser.checkedImage(backdrop?.trim()),
        )
    }

    private fun episode(obj: JsonObject): Episode? {
        val id = obj.text("id")?.takeIf { it.length <= Limits.MAX_ID_LENGTH && it.all(::isIdChar) } ?: return null
        val info = obj["info"] as? JsonObject
        val number = obj.text("episode_num")?.toIntOrNull()?.takeIf { it in 0..99_999 }
        val season = obj.text("season")?.toIntOrNull()?.takeIf { it in 0..9_999 } ?: 1
        val extension = obj.text("container_extension")?.lowercase()?.takeIf { it.length <= 8 && it.all(Char::isLetterOrDigit) }
        return Episode(
            id = id,
            season = season,
            number = number,
            title = cleanText(obj.text("title")) ?: ("Episode " + (number ?: "")).trim(),
            plot = info?.let { cleanText(it.text("plot"), Limits.MAX_PLOT_LENGTH) },
            durationSeconds = info?.text("duration_secs")?.toIntOrNull()?.takeIf { it in 1..86_400 },
            image = info?.let { M3uParser.checkedImage(it.text("movie_image")) },
            stream = StreamLocator.Xtream(ContentKind.SERIES, id, extension),
        )
    }

    // Ids go into stream addresses later, so only plain characters are allowed.
    private fun isIdChar(c: Char) = c.isLetterOrDigit() || c == '-' || c == '_'

    private inline fun forEachObject(source: BufferedSource, crossinline each: (JsonObject) -> Boolean) {
        decode {
            for (element in json.decodeBufferedSourceToSequence(source, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED)) {
                val obj = element as? JsonObject ?: continue
                each(obj)
            }
        }
    }

    /** Turns any parsing failure, including absurdly deep nesting, into BAD_RESPONSE. */
    private inline fun <T> decode(block: () -> T): T = try {
        block()
    } catch (e: ProviderException) {
        throw e
    } catch (e: SerializationException) {
        throw ProviderException(ProviderError.BAD_RESPONSE, e)
    } catch (e: IllegalArgumentException) {
        throw ProviderException(ProviderError.BAD_RESPONSE, e)
    } catch (e: IllegalStateException) {
        throw ProviderException(ProviderError.BAD_RESPONSE, e)
    } catch (e: StackOverflowError) {
        throw ProviderException(ProviderError.BAD_RESPONSE)
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it.length <= Limits.MAX_URL_LENGTH }
}
