package dev.hew7.tv.core.provider

/** One version of a film or episode (a provider's file): its id, and the name it's listed under. */
data class TitleVersion(val id: String, val label: String, val cmd: String? = null)

/**
 * What this device can show: the tallest picture its screen has ([screenHeight] lines), and whether it
 * decodes HEVC and shows HDR. Asked of the system by each app.
 */
data class DeviceAbility(val screenHeight: Int, val hevc: Boolean, val hdr: Boolean, val maxDecodeHeight: Int = 2160)

/**
 * Smart Auto: which version of a title to play first, then next. It weighs, in this order:
 *  1. what can't work here (a format this device can't decode) goes last;
 *  2. the viewer's language, when versions differ by language;
 *  3. the best picture worth having: up to the screen's own size (a 4K version on a 1080p screen only
 *     costs bandwidth), and only as much as the measured connection carries comfortably;
 *  4. what happened before with this provider: a kind the viewer picked rises, one that failed sinks.
 * With no speed measured yet, it starts at the best the device shows up to 1080p.
 * Pure and side-effect free; the player steps to the next one when a version fails or keeps stalling.
 */
object VersionPicker {
    /** What a version's name says about it. Heights are lines (2160 for 4K); null when it doesn't say. */
    data class Hints(val height: Int?, val hevc: Boolean, val hdr: Boolean, val language: String?)

    fun hints(label: String): Hints {
        val l = " " + label.lowercase().replace(Regex("[^a-z0-9+]+"), " ") + " "
        val height = when {
            Regex(" (4k|uhd|2160p?|ultra hd) ").containsMatchIn(l) -> 2160
            Regex(" (1440p?|2k|qhd) ").containsMatchIn(l) -> 1440
            Regex(" (fhd|1080[pi]?|full hd) ").containsMatchIn(l) -> 1080
            Regex(" (hd|720p?) ").containsMatchIn(l) -> 720
            Regex(" (sd|480p?|576p?|360p?) ").containsMatchIn(l) -> 480
            else -> null
        }
        val hevc = Regex(" (hevc|h265|h 265|x265) ").containsMatchIn(l)
        val hdr = Regex(" (hdr|hdr10|hdr10+|dv|dolby vision) ").containsMatchIn(l)
        val language = LANGUAGES.entries.firstOrNull { (_, words) -> words.any { " $it " in l } }?.key
        return Hints(height, hevc, hdr, language)
    }

    /** The kind of version [label] is ("1080|en"), for remembering what worked with a provider. */
    fun kind(label: String): String = hints(label).let { "${it.height ?: 0}|${it.language.orEmpty()}" }

    /** Rough speed (Mb/s) a version of [height] lines needs to play without stopping. */
    fun neededMbps(height: Int?): Double = when {
        height == null -> 5.0
        height >= 2160 -> 20.0
        height >= 1440 -> 12.0
        height >= 1080 -> 6.0
        height >= 720 -> 3.0
        else -> 1.5
    }

    /**
     * [versions] best first. [speedMbps]: how fast video last arrived from this provider (null: not
     * known yet). [language]: the viewer's preferred sound language ("en"). [scores]: per [kind], how
     * things went before (picked by hand: up; failed or stalled: down), each from -3 to 3.
     */
    fun order(
        versions: List<TitleVersion>,
        ability: DeviceAbility,
        speedMbps: Double?,
        language: String?,
        scores: Map<String, Int> = emptyMap(),
    ): List<TitleVersion> {
        if (versions.size < 2) return versions
        val withLanguage = language?.lowercase()?.take(2)
        val anyLanguage = versions.any { hints(it.label).language != null }
        fun score(v: TitleVersion): Double {
            val h = hints(v.label)
            var s = 0.0
            // 1. Can't work here.
            if (h.hevc && !ability.hevc) s -= 10_000
            if (h.height != null && h.height > ability.maxDecodeHeight) s -= 10_000
            // 2. The viewer's language.
            if (anyLanguage && withLanguage != null && h.language == withLanguage) s += 2_000
            // 3. Picture worth having: up to the screen's size, and what the connection carries.
            val height = h.height ?: UNKNOWN_HEIGHT
            val cap = if (speedMbps == null) minOf(ability.screenHeight, FIRST_TIME_CAP) else ability.screenHeight
            s += minOf(height, cap) - maxOf(0, height - cap) / 2.0
            if (speedMbps != null) {
                val load = neededMbps(h.height) / (speedMbps * HEADROOM)
                if (load > 1) s -= 1_500 * (load - 1).coerceAtMost(3.0)
            }
            if (h.hdr && ability.hdr) s += 50
            // 4. What happened before with this provider.
            s += 400 * (scores[kind(v.label)] ?: 0).coerceIn(-3, 3)
            return s
        }
        // Equal scores keep the provider's own order.
        return versions.withIndex().sortedWith(compareByDescending<IndexedValue<TitleVersion>> { score(it.value) }.thenBy { it.index }).map { it.value }
    }

    /** A version whose name says nothing about its picture counts as HD. */
    private const val UNKNOWN_HEIGHT = 720
    /** With no speed measured yet, nothing above 1080p comes first. */
    private const val FIRST_TIME_CAP = 1080
    /** Use only this share of the measured speed, so a dip doesn't stop the picture. */
    private const val HEADROOM = 0.7

    private val LANGUAGES = mapOf(
        "en" to listOf("en", "eng", "english"), "fr" to listOf("fr", "fre", "fra", "french", "vf", "vff"),
        "de" to listOf("de", "ger", "deu", "german"), "es" to listOf("es", "spa", "spanish", "castellano"),
        "it" to listOf("it", "ita", "italian"), "pt" to listOf("pt", "por", "portuguese"),
        "ar" to listOf("ar", "ara", "arabic"), "hi" to listOf("hi", "hin", "hindi"),
        "ta" to listOf("ta", "tam", "tamil"), "ml" to listOf("ml", "mal", "malayalam"),
        "te" to listOf("te", "tel", "telugu"), "tr" to listOf("tr", "tur", "turkish"),
        "ru" to listOf("ru", "rus", "russian"), "pl" to listOf("pl", "pol", "polish"),
        "nl" to listOf("nl", "dut", "nld", "dutch"),
    )
}
