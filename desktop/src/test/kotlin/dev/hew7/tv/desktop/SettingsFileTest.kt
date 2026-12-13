package dev.hew7.tv.desktop

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsFileTest {
    @Test
    fun aDamagedSettingsFileFallsBackToTheCopyBeforeIt() {
        val dir = Files.createTempDirectory("hew7-prefs")
        try {
            val prefs = DesktopPrefsFiles(dir).open("settings")
            prefs.edit { putString("pin_hash", "kept") }
            prefs.edit { putString("theme", "dark") } // the second save keeps the first as the copy
            Files.writeString(dir.resolve("settings.json"), "{ not json")
            val reopened = DesktopPrefsFiles(dir).open("settings")
            assertEquals("kept", reopened.getString("pin_hash", null))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
