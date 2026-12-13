package dev.hew7.tv.desktop

import okhttp3.OkHttpClient
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** A recording reaches the player only through the relay: the one file it was given, with seeking. */
class RecordingRelayTest {
    private fun get(url: String, range: String? = null): Pair<Int, ByteArray> {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        if (range != null) c.setRequestProperty("Range", range)
        val code = c.responseCode
        val body = runCatching { (if (code < 400) c.inputStream else c.errorStream)?.readBytes() }.getOrNull() ?: ByteArray(0)
        return code to body
    }

    @Test
    fun partsKeepTheTsExtension() {
        // libmpv chooses how to write from the extension: a part without .ts records nothing.
        val part = dev.hew7.tv.record.FileRecorder.partFile(File("C:/Videos/Hew7 TV/News - Late - 2026-11-21 2307.ts"), 2)
        assertEquals("News - Late - 2026-11-21 2307.part2.ts", part.name)
    }

    @Test
    fun servesTheRecordingWithRanges() {
        val file = File.createTempFile("hew7-rec", ".ts").apply { deleteOnExit() }
        val data = ByteArray(300_000) { (it % 251).toByte() }
        file.writeBytes(data)
        StreamRelay(OkHttpClient()).use { relay ->
            val address = relay.fileAddress(file)
            assertContentEquals(data, get(address).second)
            val (code, part) = get(address, "bytes=1000-1999")
            assertEquals(206, code)
            assertContentEquals(data.copyOfRange(1000, 2000), part)
            assertContentEquals(data.copyOfRange(299_000, 300_000), get(address, "bytes=299000-").second)
            // Without the relay's secret part of the address, nothing.
            val other = address.replaceAfterLast('/', "").dropLast(1).replaceAfterLast('/', "") + "0" + "/recording.ts"
            assertEquals(404, get(other).first)
        }
    }
}
