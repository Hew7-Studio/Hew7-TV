package dev.hew7.tv.desktop

import dev.hew7.tv.data.AppSettings
import dev.hew7.tv.data.BackupFile
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Backups: sealed with the viewer's password, unreadable and unchangeable without it, and never carrying the PIN. */
class BackupTest {
    private val pw = "correct horse".toCharArray()

    @Test
    fun opensOnlyWithThePassword() {
        val plain = """{"hew7tv":1}""".encodeToByteArray()
        val file = BackupFile.seal(plain, pw)
        assertContentEquals(plain, BackupFile.open(file, pw))
        assertNull(BackupFile.open(file, "wrong password".toCharArray()))
        // The contents aren't in the file as they are.
        assertTrue(String(file, Charsets.ISO_8859_1).indexOf("hew7tv") < 0)
        // Two backups of the same thing differ (random salt and nonce).
        assertTrue(!BackupFile.seal(plain, pw).contentEquals(file))
    }

    @Test
    fun anyChangeIsRefused() {
        val file = BackupFile.seal("""{"hew7tv":1}""".encodeToByteArray(), pw)
        for (i in listOf(3, 9, 12, 30, file.size - 1)) {
            val bad = file.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertNull(BackupFile.open(bad, pw), "byte $i changed")
        }
        assertNull(BackupFile.open(file.copyOf(20), pw))
        assertNull(BackupFile.open(ByteArray(BackupFile.MAX_BYTES + 1), pw))
    }

    @Test
    fun shortPasswordsAreRefused() {
        assertFailsWith<IllegalArgumentException> { BackupFile.seal(ByteArray(4), "short".toCharArray()) }
    }

    @Test
    fun choicesTravelButNeverThePin() {
        val from = AppSettings(DesktopPrefsFiles(Files.createTempDirectory("hew7-bk-a")))
        from.setPin("1234")
        from.setFavourite("c1", true)
        from.createList("Sports", "c2")
        from.setChannelHidden("c3", true)
        from.subtitleLook = "SANS|YELLOW|NONE|ROUNDED|OUTLINE|RAISED"
        val app = from.exportAppChoices().toString()
        val provider = from.exportProviderChoices()
        assertTrue("pin" !in app.lowercase() && "pin" !in provider.toString().lowercase())

        val to = AppSettings(DesktopPrefsFiles(Files.createTempDirectory("hew7-bk-b")))
        to.importProviderChoices(provider)
        to.importAppChoices(dev.hew7.tv.platform.JSONObject(app))
        assertEquals(listOf("c1"), to.favouriteChannels())
        assertEquals("Sports", to.channelLists().single().name)
        assertEquals(setOf("c3"), to.hiddenChannels())
        assertEquals("SANS|YELLOW|NONE|ROUNDED|OUTLINE|RAISED", to.subtitleLook)
        assertTrue(!to.hasPin)
    }
}
