package dev.hew7.tv.desktop

import com.sun.net.httpserver.HttpServer
import dev.hew7.tv.record.StreamCopier
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Recordings and downloads are exact copies: a plain file byte for byte, HLS segment by segment (decrypted). */
class StreamCopierTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { start() }
    private val base = "http://127.0.0.1:${server.address.port}"

    @AfterTest
    fun stop() = server.stop(0)

    private fun serve(path: String, type: String, body: ByteArray) = server.createContext(path) { ex ->
        ex.responseHeaders.add("Content-Type", type)
        ex.sendResponseHeaders(200, body.size.toLong())
        ex.responseBody.use { it.write(body) }
    }

    private fun copy(path: String): Pair<ByteArray, StreamCopier> {
        val out = ByteArrayOutputStream()
        val c = StreamCopier(OkHttpClient()) { true }
        c.copy(StreamCopier.parse(base + path)!!, out)
        return out.toByteArray() to c
    }

    @Test
    fun plainFileIsCopiedWhole() {
        val film = ByteArray(500_000) { (it * 7 % 256).toByte() }
        serve("/film.mp4", "video/mp4", film)
        val (got, c) = copy("/film.mp4")
        assertContentEquals(film, got)
        assertEquals(film.size.toLong(), c.expected)
    }

    @Test
    fun encryptedHlsIsJoinedAndDecrypted() {
        val key = ByteArray(16) { it.toByte() }
        val parts = (0 until 3).map { n -> ByteArray(188 * 50) { (n * 31 + it).toByte() } }
        parts.forEachIndexed { n, plain ->
            val iv = ByteArray(16).also { it[15] = n.toByte() } // the segment's number, as HLS says when no IV is given
            val enc = Cipher.getInstance("AES/CBC/PKCS5Padding").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)); doFinal(plain) }
            serve("/seg$n.ts", "video/mp2t", enc)
        }
        serve("/key", "application/octet-stream", key)
        val playlist = buildString {
            append("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n")
            for (n in 0 until 3) append("#EXTINF:2,\nseg$n.ts\n")
            append("#EXT-X-ENDLIST\n")
        }
        serve("/film.m3u8", "application/vnd.apple.mpegurl", playlist.toByteArray())
        val (got, _) = copy("/film.m3u8")
        assertContentEquals(parts.reduce { a, b -> a + b }, got)
    }

    @Test
    fun separateSoundIsRefusedRatherThanSavedSilent() {
        val master = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"en\",URI=\"audio.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1000,AUDIO=\"a\"\nvideo.m3u8\n"
        serve("/master.m3u8", "application/vnd.apple.mpegurl", master.toByteArray())
        assertFailsWith<StreamCopier.Unsupported> { copy("/master.m3u8") }
    }
}
