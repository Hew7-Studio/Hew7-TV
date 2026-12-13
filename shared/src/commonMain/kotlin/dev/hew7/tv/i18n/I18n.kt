package dev.hew7.tv.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The language Hew7 TV speaks. The app's words are written in English in the code; each other
 * language is a table from those English words to its own (in this package, one file per language).
 * Anything a table lacks, or gets wrong, shows in English instead, so a missing line never breaks a
 * screen. Only the words change: the layout stays left to right in every language.
 *
 * Tables are part of the app (never downloaded), and what's filled into a line ({} parts) is
 * always plain text put in place, never read as a pattern.
 */
object I18n {
    class Language(val code: String, val name: String, val english: String, internal val table: (() -> Array<String>)?)

    /** In the order Settings lists them; names are as each language writes itself. */
    val languages: List<Language> = listOf(
        Language("en", "English", "English", null),
        Language("es", "Español", "Spanish", ::spanish),
        Language("pt", "Português (Brasil)", "Portuguese (Brazil)", ::portuguese),
        Language("fr", "Français", "French", ::french),
        Language("de", "Deutsch", "German", ::german),
        Language("it", "Italiano", "Italian", ::italian),
        Language("nl", "Nederlands", "Dutch", ::dutch),
        Language("pl", "Polski", "Polish", ::polish),
        Language("tr", "Türkçe", "Turkish", ::turkish),
        Language("ru", "Русский", "Russian", ::russian),
        Language("ar", "العربية", "Arabic", ::arabic),
        Language("hi", "हिन्दी", "Hindi", ::hindi),
    )

    /** The language in use. Reading it in a screen makes the screen redraw when it changes. */
    var code by mutableStateOf("en")
        private set

    @Volatile
    private var words: Map<String, String> = emptyMap()

    /**
     * Uses [choice] ("" or "system" = the device's language), falling back to English for a language
     * Hew7 TV doesn't have.
     */
    fun use(choice: String, deviceLanguage: String = java.util.Locale.getDefault().language) {
        val wanted = if (choice.isEmpty() || choice == SYSTEM) deviceLanguage.lowercase() else choice
        val lang = languages.firstOrNull { it.code == wanted } ?: languages.first()
        words = lang.table?.let { build(it()) } ?: emptyMap()
        code = lang.code
    }

    const val SYSTEM = "system"

    /** For checks: a table's English lines, and those whose translation was left out ({} parts not matching). */
    fun table(code: String): Pair<List<String>, List<String>> {
        val pairs = languages.firstOrNull { it.code == code }?.table?.invoke() ?: return emptyList<String>() to emptyList()
        val english = pairs.filterIndexed { i, _ -> i % 2 == 0 }
        val kept = build(pairs)
        return english to english.filter { it !in kept }
    }

    /** The English line's translation, or the English itself. */
    internal fun lookup(en: String): String = words[en] ?: en

    /** Pairs of (English, translation); a translation whose {} parts don't match the English is left out. */
    private fun build(pairs: Array<String>): Map<String, String> {
        val out = HashMap<String, String>(pairs.size)
        var i = 0
        while (i + 1 < pairs.size) {
            val en = pairs[i]; val to = pairs[i + 1]
            if (to.isNotBlank() && slots(en) == slots(to)) out[en] = to
            i += 2
        }
        return out
    }

    /** How many parts a line fills in ({} or {1}, {2}… to put them in another order). */
    private fun slots(s: String): Int {
        val numbered = NUMBERED.findAll(s).map { it.groupValues[1].toInt() }.toSet()
        return if (numbered.isNotEmpty()) numbered.size.takeIf { numbered == (1..numbered.size).toSet() } ?: -1
        else s.windowed(2).count { it == "{}" }
    }

    internal val NUMBERED = Regex("""\{([1-9])\}""")
}

/** [en] in the viewer's language. */
fun tr(en: String): String {
    I18n.code // redraw when the language changes
    return I18n.lookup(en)
}

/** [en] in the viewer's language, with each {} (or {1}, {2}…) replaced by the next of [parts]. */
fun tr(en: String, vararg parts: Any?): String {
    I18n.code
    val line = I18n.lookup(en)
    val text = parts.map { it.toString() }
    if (I18n.NUMBERED.containsMatchIn(line)) {
        return I18n.NUMBERED.replace(line) { m -> text.getOrElse(m.groupValues[1].toInt() - 1) { "" } }
    }
    val out = StringBuilder(line.length + 16)
    var next = 0
    var i = 0
    while (i < line.length) {
        if (line.startsWith("{}", i)) {
            out.append(text.getOrElse(next++) { "" }); i += 2
        } else {
            out.append(line[i]); i++
        }
    }
    return out.toString()
}
