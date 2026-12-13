package dev.hew7.tv.core.qr

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class QrCodeTest {

    @Test
    fun picksTheSmallestVersionAndDrawsTheFinders() {
        assertEquals(21, QrCode.encode("HELLO").size) // version 1
        val qr = QrCode.encode("http://192.168.100.200:54321/k3m9qx2p7z")
        assertEquals(29, qr.size) // version 3 holds 44 bytes at level M
        // Finder pattern corners: dark ring, light ring, dark centre.
        for ((cx, cy) in listOf(3 to 3, qr.size - 4 to 3, 3 to qr.size - 4)) {
            assertTrue(qr[cx, cy] && qr[cx - 3, cy - 3] && !qr[cx - 2, cy - 2])
        }
        assertFailsWith<IllegalArgumentException> { QrCode.encode("x".repeat(300)) }
    }

    /** Writes a few codes as text, for checking with a real QR reader (see build/qr-samples.txt). */
    @Test
    fun writesSamples() {
        val texts = listOf("HELLO", "http://192.168.0.20:43871/k3m9qx2p", "http://192.168.100.200:54321/" + "a".repeat(90))
        val out = texts.joinToString("\n\n") { t ->
            val qr = QrCode.encode(t)
            t + "\n" + (0 until qr.size).joinToString("\n") { y -> (0 until qr.size).joinToString("") { x -> if (qr[x, y]) "1" else "0" } }
        }
        File("build/qr-samples.txt").writeText(out)
    }
}
