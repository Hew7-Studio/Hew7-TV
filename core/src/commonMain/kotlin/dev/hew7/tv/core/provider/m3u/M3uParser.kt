package dev.hew7.tv.core.provider.m3u

import dev.hew7.tv.core.provider.CatchUp
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.CatalogItem
import dev.hew7.tv.core.provider.CatalogSink
import dev.hew7.tv.core.provider.Category
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.core.security.Limits
import dev.hew7.tv.core.security.cleanText
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8

/**
 * Reads an M3U playlist line by line. Only the entry's name, group, logo, channel number and guide
 * id are taken from `#EXTINF`; every other directive (player options, headers, scripts) is ignored,
 * and entries whose address isn't plain http/https are skipped.
 */
class M3uParser(
    private val sink: CatalogSink,
    private val onProgress: (Int) -> Unit = {},
) {
    var skipped = 0
        private set
    private val counts = IntArray(ContentKind.entries.size)
    private val categories = HashMap<Pair<ContentKind, String>, Unit>()

    /** TV guide addresses the playlist names in its header (`url-tvg` / `x-tvg-url`), checked. */
    var guideUrls: List<ProviderUrl> = emptyList()
        private set

    fun count(kind: ContentKind) = counts[kind.ordinal]
    val categoryCount: Int get() = categories.size

    fun parse(source: BufferedSource) {
        var header = readLine(source) ?: throw ProviderException(ProviderError.NOT_A_PLAYLIST)
        while (header.isBlank()) header = readLine(source) ?: throw ProviderException(ProviderError.NOT_A_PLAYLIST)
        if (!header.removePrefix("﻿").trimStart().startsWith("#EXTM3U")) {
            throw ProviderException(ProviderError.NOT_A_PLAYLIST)
        }
        guideUrls = guideUrlsOf(header)

        var pending: Extinf? = null
        var group: String? = null
        var total = 0
        while (true) {
            val line = readLine(source)?.trim() ?: break
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    if (pending != null) skipped++ // an entry with no address
                    pending = parseExtinf(line)
                    group = null
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> group = line.substringAfter(':')
                line.startsWith("#") -> Unit
                else -> {
                    val entry = pending
                    pending = null
                    if (entry == null) { skipped++; continue }
                    if (emit(entry, group, line)) {
                        total++
                        if (total % PROGRESS_EVERY == 0) onProgress(total)
                    } else skipped++
                }
            }
        }
        if (pending != null) skipped++
        onProgress(total)
    }

    private fun emit(entry: Extinf, extgrp: String?, rawUrl: String): Boolean {
        val url = (ProviderUrl.parse(rawUrl) as? UrlCheck.Valid)?.url ?: return false
        val name = cleanText(entry.title) ?: cleanText(entry.attrs["tvg-name"]) ?: return false
        val kind = kindOf(url.path)
        if (counts[kind.ordinal] >= Limits.MAX_ITEMS_PER_KIND) throw ProviderException(ProviderError.TOO_MANY_ITEMS)

        val groupName = cleanText(entry.attrs["group-title"]) ?: cleanText(extgrp)
        val categoryId = groupName?.let { cleanText(it, Limits.MAX_ID_LENGTH) }
        if (groupName != null && categoryId != null) {
            val key = kind to categoryId
            if (key !in categories) {
                if (categories.size >= Limits.MAX_CATEGORIES_PER_KIND * ContentKind.entries.size) {
                    throw ProviderException(ProviderError.TOO_MANY_ITEMS)
                }
                categories[key] = Unit
                sink.category(Category(kind, categoryId, groupName, categories.size))
            }
        }

        sink.item(
            CatalogItem(
                kind = kind,
                // Stable across refreshes, so favourites and resume points survive a reload.
                id = url.full().encodeUtf8().sha256().hex().take(32),
                name = name,
                number = entry.attrs["tvg-chno"]?.trim()?.toIntOrNull()?.takeIf { it in 0..99_999 },
                image = checkedImage(entry.attrs["tvg-logo"]),
                categoryId = categoryId,
                epgId = cleanText(entry.attrs["tvg-id"], Limits.MAX_ID_LENGTH),
                stream = StreamLocator.Direct(url),
                year = null,
                rating = null,
                // Catch-up, when the playlist says how: its mode, address pattern and days.
                archiveDays = if (kind == ContentKind.LIVE) catchUpRule(entry.attrs)?.let { CatchUp.days(entry.attrs["catchup-days"]).takeIf { d -> d > 0 } ?: DEFAULT_CATCHUP_DAYS } ?: 0 else 0,
                catchUp = if (kind == ContentKind.LIVE) catchUpRule(entry.attrs) else null,
            ),
        )
        counts[kind.ordinal]++
        return true
    }

    private class Extinf(val attrs: Map<String, String>, val title: String?)

    companion object {
        private const val PROGRESS_EVERY = 500
        private val NEWLINE = '\n'.code.toByte()

        /** Reads one line of at most [Limits.MAX_LINE_BYTES]; a longer line ends parsing. */
        internal fun readLine(source: BufferedSource): String? {
            if (source.exhausted()) return null
            val newline = source.indexOf(NEWLINE, 0, Limits.MAX_LINE_BYTES.toLong() + 1)
            if (newline == -1L) {
                if (source.request(Limits.MAX_LINE_BYTES.toLong() + 1)) {
                    throw ProviderException(ProviderError.BAD_RESPONSE)
                }
                return source.readUtf8().removeSuffix("\r")
            }
            val line = source.readUtf8(newline)
            source.skip(1)
            return line.removeSuffix("\r")
        }

        /**
         * Splits `#EXTINF:-1 key="value" key2="v,2",Title` into attributes and title. The title starts
         * after the first comma that isn't inside quotes.
         */
        internal fun parseExtinfParts(line: String): Pair<Map<String, String>, String?> {
            val body = line.substringAfter(':')
            val attrs = HashMap<String, String>()
            var i = 0
            // Skip the duration.
            while (i < body.length && body[i] != ' ' && body[i] != ',') i++
            while (i < body.length) {
                val c = body[i]
                when {
                    c == ',' -> return attrs to body.substring(i + 1)
                    c == ' ' || c == '\t' -> i++
                    else -> {
                        val eq = body.indexOf('=', i)
                        val comma = body.indexOf(',', i)
                        if (eq < 0 || (comma in 0 until eq)) {
                            // Not a key=value pair: everything after the next comma is the title.
                            return attrs to (if (comma < 0) null else body.substring(comma + 1))
                        }
                        val key = body.substring(i, eq).trim().lowercase()
                        var j = eq + 1
                        val value: String
                        if (j < body.length && body[j] == '"') {
                            val close = body.indexOf('"', j + 1)
                            if (close < 0) return attrs to null
                            value = body.substring(j + 1, close)
                            j = close + 1
                        } else {
                            val end = body.indexOfAny(charArrayOf(' ', ','), j).let { if (it < 0) body.length else it }
                            value = body.substring(j, end)
                            j = end
                        }
                        if (key.length <= 32 && attrs.size < 32) attrs[key] = value
                        i = j
                    }
                }
            }
            return attrs to null
        }

        private fun parseExtinf(line: String): Extinf {
            val (attrs, title) = parseExtinfParts(line)
            return Extinf(attrs, title)
        }

        /** Reads `#EXTM3U url-tvg="a,b" x-tvg-url="c"` into at most [Limits.MAX_GUIDE_SOURCES] checked addresses. */
        internal fun guideUrlsOf(header: String): List<ProviderUrl> {
            val body = header.substringAfter("#EXTM3U").trim()
            if (body.isEmpty()) return emptyList()
            val attrs = parseExtinfParts("#EXTINF:0 $body,").first
            return listOfNotNull(attrs["url-tvg"], attrs["x-tvg-url"])
                .flatMap { it.split(',') }
                .mapNotNull { (ProviderUrl.parse(it.trim()) as? UrlCheck.Valid)?.url }
                .distinctBy { it.full() }
                .take(Limits.MAX_GUIDE_SOURCES)
        }

        /** Movies and series are told apart by the path Xtream-style servers use in their playlists. */
        internal fun kindOf(path: String): ContentKind {
            val p = path.lowercase()
            return when {
                p.contains("/movie/") -> ContentKind.MOVIE
                p.contains("/series/") -> ContentKind.SERIES
                else -> ContentKind.LIVE
            }
        }

        /** Keeps a logo or poster address only if it passes the same checks as any provider address. */
        fun checkedImage(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            return (ProviderUrl.parse(raw) as? UrlCheck.Valid)?.url?.full()
        }
    }

    /** A channel's catch-up rule from its attributes ("catchup" or "catchup-type", and "catchup-source"). */
    private val DEFAULT_CATCHUP_DAYS = 3

    private fun catchUpRule(attrs: Map<String, String>): String? =
        CatchUp.rule(attrs["catchup"] ?: attrs["catchup-type"], attrs["catchup-source"])

}
