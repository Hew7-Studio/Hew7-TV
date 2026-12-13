package dev.hew7.tv.ui

import dev.hew7.tv.i18n.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The top bar's sections, named and shown the way the provider in use does, so what's on screen
 * matches what its support team and its own boxes call things: a MAG portal's "TV" and "Video Club",
 * an Xtream login's "Live TV" and "Movies". A section the provider has nothing in is left out.
 * Only names and which pills show change; the screens and the remote work the same for all.
 */
object Sections {
    /** What kind of provider this is, in words ("MAG portal", "Xtream package"…); null before setup. */
    var providerType by mutableStateOf<String?>(null)
        private set
    private var portal by mutableStateOf(false)

    /** True while the provider in use is a MAG portal. */
    val isPortal: Boolean get() = portal
    private var hasMovies by mutableStateOf(true)
    private var hasSeries by mutableStateOf(true)
    private var hasRadio by mutableStateOf(false)
    private var hasArchive by mutableStateOf(false)

    /** True when some channel of the portal keeps an archive, even if the portal doesn't list TV Archive. */
    var archiveChannels by mutableStateOf(false)

    /** True while the Adult section is open: only then does its pill show. */
    var adultOpen by mutableStateOf(false)

    /** True while the rest of a portal's films and series load in the background after a quick first load. */
    var stillLoading by mutableStateOf(false)

    /** A portal's switched-on sections that Hew7 TV doesn't open yet (Radio, TV Archive…). */
    var notYetShown by mutableStateOf<List<String>>(emptyList())
        private set

    /** As MAG boxes name a portal's sections. */
    private val NAMES = mapOf(
        "tv" to "TV", "vclub" to "Video Club", "sclub" to "Series", "radio" to "Radio",
        "tv_archive" to "TV Archive", "karaoke" to "Karaoke", "audioclub" to "Audio Club",
    )

    /**
     * After a provider's lists load (or another provider is chosen). [sections] are a portal's
     * switched-on sections, or null when the provider doesn't say.
     */
    fun update(type: String?, isPortal: Boolean, movies: Int, series: Int, sections: List<String>?) {
        providerType = type
        portal = isPortal
        hasMovies = type == null || movies > 0
        hasSeries = type == null || series > 0
        // A portal's radio has a section of its own, as on a MAG box.
        hasRadio = isPortal && sections.orEmpty().contains("radio")
        hasArchive = isPortal && sections.orEmpty().contains("tv_archive")
        notYetShown = sections.orEmpty().filter { it !in setOf("tv", "vclub", "sclub", "radio", "tv_archive") }.mapNotNull(NAMES::get)
    }

    fun label(tab: Tab): String = when (tab) {
        Tab.HOME -> tr("Home")
        Tab.LIVE -> if (portal) "TV" else tr("Live TV")
        Tab.MOVIES -> if (portal) tr("Video Club") else tr("Movies")
        Tab.SERIES -> tr("Series")
        Tab.RADIO -> tr("Radio")
        Tab.ARCHIVE -> tr("TV Archive")
        Tab.ADULT -> tr("Adult")
    }

    /** A Home row of the newest titles in [tab]: "Recently Added Movies", or "New in Video Club" on a portal. */
    fun recentlyAdded(tab: Tab): String = if (portal) tr("New in ") + label(tab) else tr("Recently Added ") + label(tab)

    /** The heading of a section's everything-list: "All Movies", or "All of Video Club" on a portal. */
    fun all(tab: Tab): String = if (portal) tr("All of ") + label(tab) else tr("All ") + label(tab)

    fun shown(tab: Tab): Boolean = when (tab) {
        Tab.MOVIES -> hasMovies
        Tab.SERIES -> hasSeries
        Tab.RADIO -> hasRadio
        Tab.ARCHIVE -> portal && (hasArchive || archiveChannels)
        Tab.ADULT -> adultOpen
        else -> true
    }
}
