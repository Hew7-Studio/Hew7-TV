package dev.hew7.tv.core.security

/**
 * Upper bounds on everything a provider sends. They sit far above what real providers send, and
 * exist so a broken or hostile provider can't exhaust the TV's memory or storage.
 */
object Limits {
    // Signed CDN and ad-insertion links run past 2,000 characters; 8 KB still bounds them.
    const val MAX_URL_LENGTH = 8192
    const val MAX_NAME_LENGTH = 200
    const val MAX_ID_LENGTH = 64
    const val MAX_LINE_BYTES = 64 * 1024
    const val MAX_PLAYLIST_BYTES = 256L * 1024 * 1024
    const val MAX_LIST_BYTES = 256L * 1024 * 1024
    const val MAX_ACCOUNT_BYTES = 1L * 1024 * 1024
    const val MAX_ITEMS_PER_KIND = 300_000
    const val MAX_CATEGORIES_PER_KIND = 20_000

    // TV guide (XMLTV). Big providers publish 100-300 MB of guide; the caps sit above that.
    const val MAX_GUIDE_DOWNLOAD_BYTES = 256L * 1024 * 1024
    const val MAX_GUIDE_BYTES = 1024L * 1024 * 1024 // after unpacking a .gz guide
    const val MAX_GUIDE_SOURCES = 3
    const val MAX_GUIDE_CHANNELS = 100_000
    const val MAX_PROGRAMMES = 3_000_000
    const val MAX_DESCRIPTION_LENGTH = 1000
    const val MAX_TAG_BYTES = 16 * 1024

    // Movie and series pages.
    const val MAX_DETAILS_BYTES = 16L * 1024 * 1024
    const val MAX_EPISODES = 10_000
    const val MAX_PLOT_LENGTH = 2000
}
