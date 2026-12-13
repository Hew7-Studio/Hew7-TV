package dev.hew7.tv.core.provider

/** Extra information about a movie or series, fetched when its page is opened. All fields are cleaned. */
data class Details(
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val director: String?,
    /** As the provider wrote it, e.g. "01:52:10" or "112 min". */
    val duration: String?,
    val year: String?,
    val rating: String?,
    /** Checked http/https image addresses. */
    val poster: String?,
    val backdrop: String?,
)

data class Episode(
    val id: String,
    val season: Int,
    val number: Int?,
    val title: String,
    val plot: String?,
    val durationSeconds: Int?,
    val image: String?,
    val stream: StreamLocator,
)

data class Season(val number: Int, val name: String, val episodes: List<Episode>)

data class SeriesDetails(val details: Details, val seasons: List<Season>)

/**
 * Seasons and episodes in watching order (Season 1 first, Episode 1 first), whatever order the
 * provider sent them in; ones without a number keep their place after the numbered ones.
 */
fun SeriesDetails.inOrder(): SeriesDetails = copy(
    seasons = seasons.sortedBy { it.number }.map { s -> s.copy(episodes = s.episodes.sortedWith(compareBy(nullsLast()) { it.number })) },
)
