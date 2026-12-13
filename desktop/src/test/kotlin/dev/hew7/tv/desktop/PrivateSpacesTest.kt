package dev.hew7.tv.desktop

import dev.hew7.tv.data.PinCheck
import dev.hew7.tv.data.PinStore
import dev.hew7.tv.data.PrivateSpaces
import dev.hew7.tv.data.Profile
import dev.hew7.tv.platform.Sealer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Private spaces: only their code opens them, and nothing stored shows whether one is in use. */
class PrivateSpacesTest {
    /** Stands in for the device key: a fixed XOR, with the purpose checked like the real one. */
    private val sealer = object : Sealer {
        override fun seal(plain: ByteArray, aad: ByteArray) = aad.size.toByte().let { n -> byteArrayOf(n) + aad + plain.map { (it.toInt() xor 0x5a).toByte() } }
        override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
            require(sealed[0].toInt() == aad.size && sealed.copyOfRange(1, 1 + aad.size).contentEquals(aad))
            return sealed.copyOfRange(1 + aad.size, sealed.size).map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        }
    }

    private fun spaces(dir: Path) = PrivateSpaces(DesktopPrefsFiles(dir), sealer)
    private val provider = Profile("pabcdefghij", "Secret TV", Profile.Kind.LOGIN)

    @Test
    fun onlyItsCodeOpensASpace() {
        val dir = Files.createTempDirectory("hew7-ps")
        val s = spaces(dir)
        assertNull(s.open("123456"), "nothing opens before a space exists")
        val made = assertNotNull(s.create("123456"))
        s.save(made, listOf(provider))
        // A fresh start (nothing kept in memory) opens it again, and only with its code.
        val again = spaces(dir)
        assertEquals(listOf(provider), again.open("123456")?.providers)
        assertNull(again.open("123457"))
        assertNull(again.open("12345"), "too short")
        assertNull(again.open("1234567"), "too long")
        assertNull(again.open("abcdef"))
    }

    @Test
    fun eachCodeHasItsOwnSpace() {
        val s = spaces(Files.createTempDirectory("hew7-ps"))
        val a = assertNotNull(s.create("111111"))
        s.save(a, listOf(provider))
        val b = assertNotNull(s.create("222222"))
        assertTrue(b.providers.isEmpty(), "a second code never sees the first space")
        // Making a space with a code already in use just opens that space; nothing is overwritten.
        assertEquals(listOf(provider), s.create("111111")?.providers)
        // A code can't be changed to one another space has.
        assertNull(s.changeCode(b, "111111"))
        val moved = assertNotNull(s.changeCode(b, "333333"))
        assertNull(s.open("222222"))
        assertNotNull(s.open("333333"))
        s.delete(moved)
        assertNull(s.open("333333"))
        assertEquals(listOf(provider), s.open("111111")?.providers)
    }

    @Test
    fun storageLooksTheSameWithOrWithoutASpace() {
        val empty = Files.createTempDirectory("hew7-ps")
        val used = Files.createTempDirectory("hew7-ps")
        spaces(empty)
        spaces(used).let { s -> s.save(s.create("123456")!!, listOf(provider)) }
        fun shape(dir: Path) = Files.list(dir).use { files -> files.map { it.fileName.toString() to Files.size(it) / 512 }.sorted(compareBy { it.first }).toList() }
        assertEquals(shape(empty), shape(used), "same files, about the same size")
        Files.list(used).use { files -> files.forEach { f -> assertFalse("Secret TV" in Files.readString(f), "the name isn't stored as it is") } }
    }

    @Test
    fun tooManyWrongCodesAreIgnoredSilently() {
        val s = spaces(Files.createTempDirectory("hew7-ps"))
        s.create("123456")
        repeat(PrivateSpaces.MAX_TRIES) { assertNull(s.open("00000$it".takeLast(6))) }
        assertNull(s.open("123456"), "the right code too, until the pause ends")
    }

    @Test
    fun privateChoicesAreKeptPerProvider() {
        val dir = Files.createTempDirectory("hew7-ps")
        spaces(dir).editChoices("main") { it.hiddenGroups += "0:12"; it.lockedChannels += "c9" }
        spaces(dir).setProviderLocked("pabcdefghij", true)
        val s = spaces(dir)
        assertEquals(setOf("0:12"), s.choices("main").hiddenGroups)
        assertEquals(setOf("c9"), s.choices("main").lockedChannels)
        assertTrue(s.choices("pabcdefghij").isEmpty)
        assertEquals(setOf("pabcdefghij"), s.lockedProviders())
        s.forget("pabcdefghij")
        assertTrue(s.lockedProviders().isEmpty())
    }

    @Test
    fun lockPinIsSeparateFromTheParentalPin() {
        val prefs = DesktopPrefsFiles(Files.createTempDirectory("hew7-pin")).open("settings")
        val parental = PinStore(prefs, "pin_")
        val lock = PinStore(prefs, "lockpin_")
        parental.set("1111")
        lock.set("2222")
        assertEquals(PinCheck.Ok, parental.check("1111"))
        assertTrue(lock.check("1111") is PinCheck.Wrong)
        assertEquals(PinCheck.Ok, lock.check("2222"))
    }
}
