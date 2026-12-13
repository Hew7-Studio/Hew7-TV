package dev.hew7.tv.core.provider

/**
 * Spots categories for adults by their name, for providers that don't mark them (a portal's
 * "censored" mark is used as well). Whole words only, so "Middlesex" or "Essex News" aren't caught.
 */
object AdultCheck {
    private val WORDS = Regex(
        "(?i)(^|[^\\p{L}\\p{N}])(adult|adults|xxx+|porn|porno|erotic|erotica|hentai|playboy|18\\s*\\+|\\+\\s*18|for adults)(?=$|[^\\p{L}\\p{N}])",
    )

    fun looksAdult(name: String): Boolean = WORDS.containsMatchIn(name)

    private val SEPARATORS = Regex("""^[\s|»:\-–—•·*_/\\]+|[\s|»:\-–—•·*_/\\]+$""")

    /**
     * [name] without its adult words ("XXX | Asian" → "Asian"), for the Adult section, where they
     * say nothing new; separators left at either end go too. The name as it was when nothing is left.
     */
    fun withoutAdultWords(name: String): String {
        val tidy = WORDS.replace(name) { it.groupValues[1] }.replace(Regex("\\s{2,}"), " ").replace(SEPARATORS, "").trim()
        return tidy.ifEmpty { name.trim() }
    }
}
