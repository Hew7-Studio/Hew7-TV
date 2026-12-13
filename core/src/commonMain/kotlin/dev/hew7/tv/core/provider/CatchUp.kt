package dev.hew7.tv.core.provider

import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Catch-up: playing a past programme from a channel's archive, when the provider keeps one.
 *
 * Xtream services keep it per channel ("tv_archive", for "tv_archive_duration" days) and play it at
 * /timeshift/…, timed in the server's own time zone. Playlists say it with catch-up attributes: a
 * mode, and often an address pattern with placeholders for the programme's times. Only numbers (the
 * times) are ever put into a pattern, and the result must be a plain http(s) address like any other.
 */
object CatchUp {
    /** Longest archive believed (some providers send nonsense). */
    const val MAX_DAYS = 30

    /** The playlist catch-up modes understood ("xc" is Xtream's own form, behind a playlist). */
    val MODES = setOf("default", "append", "shift", "timeshift", "xc")

    /** A playlist's catch-up rule, as stored: "mode\tpattern" (pattern may be empty). */
    fun rule(mode: String?, source: String?): String? {
        val m = mode?.trim()?.lowercase()?.takeIf { it in MODES } ?: return null
        val s = source?.trim()?.take(1024)?.takeIf { it.none { c -> c.isISOControl() } }.orEmpty()
        if (m == "default" && s.isEmpty()) return null
        return "$m\t$s"
    }

    /** Days of archive from a provider's text, or 0 when there's none (or it's not a sensible number). */
    fun days(text: String?): Int = text?.trim()?.toIntOrNull()?.takeIf { it in 1..MAX_DAYS } ?: 0

    /** True when a programme from [start] to [stop] is in an archive of [days] days, as of [now] (seconds). */
    fun available(days: Int, start: Long, stop: Long, now: Long): Boolean =
        days > 0 && stop <= now && start >= now - days * 86_400L && start < stop

    /** Xtream's catch-up address for [streamId], timed in the server's time zone [zone] (UTC if unknown). */
    fun xtream(config: ProviderConfig.Xtream, streamId: String, start: Long, stop: Long, zone: String?): ProviderUrl {
        require(streamId.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "bad id" }
        val minutes = ((stop - start + 59) / 60).coerceIn(1, 24 * 60)
        val time = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm").withZone(zoneOf(zone)).format(Instant.ofEpochSecond(start))
        val user = ProviderUrl.encodeQuery(config.username.reveal())
        val pass = ProviderUrl.encodeQuery(config.password.reveal())
        return config.server.resolve("/timeshift/$user/$pass/$minutes/$time/$streamId.ts")
    }

    /** A playlist channel's catch-up address from its [rule] (see [rule]), or null when it can't be made. */
    fun playlist(live: ProviderUrl, rule: String, start: Long, stop: Long, now: Long): ProviderUrl? {
        val mode = rule.substringBefore('\t')
        val pattern = rule.substringAfter('\t', "")
        val text = when (mode) {
            "default" -> fill(pattern, start, stop, now)
            "append" -> live.full() + fill(pattern.ifEmpty { "?utc={utc}&lutc={lutc}" }, start, stop, now)
            "shift", "timeshift" -> live.full() + (if ('?' in live.full()) "&" else "?") + "utc=$start&lutc=$now"
            "xc" -> xcForm(live, start, stop) ?: return null
            else -> return null
        }
        return (ProviderUrl.parse(text) as? UrlCheck.Valid)?.url?.takeIf { it.scheme == "http" || it.scheme == "https" }
    }

    /** Xtream's own live form behind a playlist (/live/user/pass/id.ext): its /timeshift/ address. */
    private fun xcForm(live: ProviderUrl, start: Long, stop: Long): String? {
        val parts = live.path.trim('/').split('/')
        val at = parts.indexOf("live").takeIf { it >= 0 && parts.size >= it + 4 } ?: return null
        val (user, pass, file) = Triple(parts[at + 1], parts[at + 2], parts[at + 3])
        val id = file.substringBefore('.')
        if (!id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return null
        val minutes = ((stop - start + 59) / 60).coerceIn(1, 24 * 60)
        val time = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm").withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(start))
        return live.at("/timeshift/$user/$pass/$minutes/$time/$id.ts").full()
    }

    /** The placeholders players commonly use, each replaced by a number (or a two-digit date part). */
    private fun fill(pattern: String, start: Long, stop: Long, now: Long): String {
        val t = Instant.ofEpochSecond(start).atZone(ZoneOffset.UTC)
        val values = linkedMapOf(
            "\${start}" to start, "\${end}" to stop, "\${now}" to now, "\${timestamp}" to now, "\${offset}" to (now - start),
            "{utcend}" to stop, "{utc}" to start, "{start}" to start, "{end}" to stop, "{lutc}" to now, "{now}" to now,
            "{timestamp}" to now, "{offset}" to (now - start), "{duration}" to (stop - start),
        )
        var out = pattern
        for ((key, v) in values) out = out.replace(key, v.toString())
        out = out.replace(Regex("\\{duration:(\\d{1,5})\\}")) { m -> ((stop - start) / m.groupValues[1].toLong().coerceAtLeast(1)).toString() }
        out = out.replace("{Y}", "%04d".format(t.year)).replace("{m}", "%02d".format(t.monthValue)).replace("{d}", "%02d".format(t.dayOfMonth))
            .replace("{H}", "%02d".format(t.hour)).replace("{M}", "%02d".format(t.minute)).replace("{S}", "%02d".format(t.second))
        return out
    }

    private fun zoneOf(zone: String?): ZoneId = zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
}
