package dev.hew7.tv.core.guide

/** One programme from the TV guide. Times are Unix seconds. */
data class Programme(
    /** The guide's channel id, lower-cased (see [guideKey]). */
    val channel: String,
    val start: Long,
    val stop: Long,
    val title: String,
    val description: String?,
)

/** Receives a TV guide as it is parsed. */
interface GuideSink {
    /** A name the guide uses for channel [id]; a channel can have several. */
    fun channelName(id: String, name: String)
    fun programme(programme: Programme)
}

data class GuideSummary(val channels: Int, val programmes: Int, val skipped: Int)

/**
 * Guides and playlists don't agree on letter case for channel ids ("BBCOne.uk" vs "bbcone.uk"),
 * so both sides are matched on this form.
 */
fun guideKey(id: String): String = id.trim().lowercase()

/**
 * Channel names are matched loosely when a playlist has no guide id: "BBC One HD" and "bbc one"
 * should find each other, so case, punctuation and quality suffixes are ignored.
 */
fun nameKey(name: String): String? {
    val words = name.lowercase()
        .map { if (it.isLetterOrDigit()) it else ' ' }
        .joinToString("")
        .split(' ')
        .filter { it.isNotEmpty() }
        .toMutableList()
    while (words.size > 1 && words.last() in QUALITY_WORDS) words.removeAt(words.size - 1)
    return words.joinToString("").ifEmpty { null }
}

private val QUALITY_WORDS = setOf("hd", "fhd", "uhd", "sd", "4k", "hevc", "h265", "1080p", "720p", "backup")
