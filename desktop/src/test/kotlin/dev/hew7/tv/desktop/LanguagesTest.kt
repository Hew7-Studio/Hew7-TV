package dev.hew7.tv.desktop

import dev.hew7.tv.i18n.I18n
import dev.hew7.tv.i18n.tr
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every language: each line fits its English (same {} parts), and matches a line the app really shows. */
class LanguagesTest {
    @AfterTest
    fun backToEnglish() = I18n.use("en")

    /** Every English line in tr("…") across the app's code. */
    private val appLines: Set<String> by lazy {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val literal = Regex("""\btr\("((?:[^"\\]|\\.)*)"""")
        listOf("shared/src/commonMain", "app/src/main", "desktop/src/main").flatMap { dir ->
            File(root, dir).walkTopDown().filter { it.extension == "kt" }.flatMap { f -> literal.findAll(f.readText()).map { it.groupValues[1] } }.toList()
        }.toSet()
    }

    @Test
    fun everyTranslationFits() {
        for (lang in I18n.languages.drop(1)) {
            val (english, dropped) = I18n.table(lang.code)
            assertTrue(english.size > 400, "${lang.code} has only ${english.size} lines")
            assertEquals(emptyList(), dropped, "${lang.code}: lines whose {} parts don't match")
            assertEquals(english.size, english.toSet().size, "${lang.code}: a line twice")
        }
    }

    @Test
    fun linesLeftFromOldWordingAreFewOnly() {
        // Lines from enum labels, key hints and similar aren't in tr("…"), so only a share is checked.
        val (english, _) = I18n.table("es")
        val shown = english.count { it in appLines }
        assertTrue(shown > english.size * 0.7, "only $shown of ${english.size} Spanish lines match the app")
    }

    @Test
    fun partsFillInAndUnknownLinesStayEnglish() {
        I18n.use("es")
        assertEquals("Canal 12", tr("Channel {}", 12))
        assertEquals("Not in any table", tr("Not in any table"))
        assertEquals("Ajustes", tr("Settings"))
        // What's filled in is plain text, never read as a pattern.
        assertEquals("Canal \$1 {}", tr("Channel {}", "\$1 {}"))
        I18n.use("xx", deviceLanguage = "xx")
        assertEquals("en", I18n.code)
        I18n.use("", deviceLanguage = "de")
        assertEquals("de", I18n.code)
    }
}
