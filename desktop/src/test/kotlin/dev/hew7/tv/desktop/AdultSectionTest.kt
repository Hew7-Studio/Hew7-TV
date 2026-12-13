package dev.hew7.tv.desktop

import dev.hew7.tv.data.AppSettings
import dev.hew7.tv.data.PinCheck
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Adult section's opening code (*#word*#), its own PIN and its auto-lock time. */
class AdultSectionTest {
    private fun settings() = AppSettings(DesktopPrefsFiles(Files.createTempDirectory("hew7-adult")))

    @Test
    fun codeIsFourLettersBetweenMarks() {
        assertEquals("late", AppSettings.adultWordIn("*#LATE*#"))
        for (bad in listOf("*#adult*#", "*#la1e*#", "late", "#*late#*", "*#lat*#", "123456")) assertNull(AppSettings.adultWordIn(bad), bad)
    }

    @Test
    fun defaultCodeThenChangedOneOnly() {
        val s = settings()
        assertTrue(s.isAdultCode("*#late*#"))
        assertFalse(s.isAdultCode("*#nope*#"))
        assertFalse(s.setAdultWord("ab1d"))
        assertTrue(s.setAdultWord("Moon"))
        assertTrue(s.isAdultCode("*#moon*#"))
        assertFalse(s.isAdultCode("*#late*#"))
    }

    @Test
    fun pinStartsAt0000AndIsApartFromParental() {
        val s = settings()
        assertEquals(PinCheck.Ok, s.adultPin.check("0000"))
        s.adultPin.set("4321")
        assertTrue(s.adultPin.check("0000") is PinCheck.Wrong)
        assertEquals(PinCheck.Ok, s.adultPin.check("4321"))
        assertFalse(s.parentalPin.isSet)
    }

    @Test
    fun lockTimeStaysInRange() {
        val s = settings()
        assertEquals(120, s.adultLockSeconds)
        s.adultLockSeconds = 1
        assertEquals(AppSettings.MIN_ADULT_LOCK, s.adultLockSeconds)
        s.adultLockSeconds = 99_999
        assertEquals(AppSettings.MAX_ADULT_LOCK, s.adultLockSeconds)
    }
}
