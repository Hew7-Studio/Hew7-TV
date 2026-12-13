package dev.hew7.tv.record

import dev.hew7.tv.data.Network
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Copies a live channel into a file exactly as it arrives, nothing rewritten (so nothing can be
 * damaged on the way): a plain MPEG-TS stream byte for byte, and an HLS one segment by segment, in
 * order, decrypting AES-128 segments with their key. MPEG-TS pieces join end to end, so the file
 * plays like the channel.
 *
 * Every request goes through [client], the guarded client with the player's rules (https unless
 * allowed, nothing into the home network). What comes back is only ever copied or decrypted, never
 * interpreted beyond the playlist's lines, and each piece is capped in size.
 *
 * Not copied (they'd make a broken file): HLS with fMP4 segments, sound in a separate track, or
 * SAMPLE-AES encryption. Those end with [Unsupported].
 */
class StreamCopier(private val client: OkHttpClient, private val keepGoing: () -> Boolean) {
    class Unsupported(why: String) : IOException(why)

    /** How big the file being copied is, when the provider says (plain files only); -1 when unknown. */
    @Volatile var expected: Long = -1
        private set

    /** The request under way, so [cancel] can end a stream that has gone quiet. */
    @Volatile private var current: okhttp3.Call? = null

    /** Ends the copy now (what's written so far stays). */
    fun cancel() { current?.cancel() }

    private fun call(url: HttpUrl): okhttp3.Response {
        val c = client.newCall(Request.Builder().url(url).header("User-Agent", Network.USER_AGENT).build())
        current = c
        return c.execute()
    }

    /** Copies [url] into [out] until the stream ends or [keepGoing] turns false; the bytes written. */
    fun copy(url: HttpUrl, out: OutputStream): Long {
        call(url).use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            val type = response.header("Content-Type").orEmpty()
            val finalUrl = response.request.url
            if (type.contains("mpegurl", ignoreCase = true) || finalUrl.encodedPath.endsWith(".m3u8", ignoreCase = true)) {
                val text = readCapped(body.byteStream(), MAX_PLAYLIST).toString(Charsets.UTF_8)
                return hls(text, finalUrl, out)
            }
            // A plain stream: byte for byte.
            expected = body.contentLength()
            var total = 0L
            val buf = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                while (keepGoing()) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    total += n
                }
            }
            return total
        }
    }

    private fun hls(first: String, firstUrl: HttpUrl, out: OutputStream): Long {
        var playlistUrl = firstUrl
        var text = first
        if (text.contains("#EXT-X-STREAM-INF:")) {
            val (variant, audioSeparate) = bestVariant(text) ?: throw Unsupported("no variant")
            if (audioSeparate) throw Unsupported("separate audio")
            playlistUrl = firstUrl.resolve(variant) ?: throw IOException("bad variant")
            text = fetchText(playlistUrl)
        }
        var lastSeq = -1L
        var total = 0L
        var firstRound = true
        val keys = HashMap<String, ByteArray>()
        while (keepGoing()) {
            val media = parseMedia(text, playlistUrl)
            if (media.fmp4) throw Unsupported("fMP4 segments")
            // A live channel starts at its newest segments (the recording begins now); a finished one from its start.
            val pending = media.segments.filter { it.seq > lastSeq }
                .let { if (firstRound && !media.ended) it.takeLast(2) else it }
            firstRound = false
            for (seg in pending) {
                if (!keepGoing()) break
                var data = fetchBytes(seg.url, MAX_SEGMENT)
                seg.key?.let { k ->
                    if (k.method != "AES-128") throw Unsupported("encryption ${k.method}")
                    val key = keys.getOrPut(k.uri.toString()) { fetchBytes(k.uri, 64).also { if (it.size != 16) throw IOException("bad key") } }
                    val iv = k.iv ?: ByteArray(16).also { b -> for (i in 0 until 8) b[15 - i] = (seg.seq shr (8 * i)).toByte() }
                    data = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
                        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
                        doFinal(data)
                    }
                }
                out.write(data)
                total += data.size
                lastSeq = seg.seq
            }
            if (media.ended) break
            // A live playlist grows: look again in about half a segment's time.
            val wait = (media.target * 500L).coerceIn(1_000L, 6_000L)
            var waited = 0L
            while (waited < wait && keepGoing()) { Thread.sleep(250); waited += 250 }
            text = fetchText(playlistUrl)
        }
        return total
    }

    private class Key(val method: String, val uri: HttpUrl, val iv: ByteArray?)
    private class Segment(val seq: Long, val url: HttpUrl, val key: Key?)
    private class Media(val segments: List<Segment>, val target: Long, val ended: Boolean, val fmp4: Boolean)

    private fun parseMedia(text: String, base: HttpUrl): Media {
        var seq = 0L
        var target = 6L
        var ended = false
        var fmp4 = false
        var key: Key? = null
        val out = ArrayList<Segment>()
        var lines = 0
        for (raw in text.lineSequence()) {
            if (++lines > MAX_LINES) break
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = line.substringAfter(':').toLongOrNull() ?: 0L
                line.startsWith("#EXT-X-TARGETDURATION:") -> target = line.substringAfter(':').toLongOrNull()?.coerceIn(1, 60) ?: 6L
                line.startsWith("#EXT-X-ENDLIST") -> ended = true
                line.startsWith("#EXT-X-MAP:") -> fmp4 = true
                line.startsWith("#EXT-X-KEY:") -> {
                    val method = attr(line, "METHOD") ?: "NONE"
                    key = if (method == "NONE") null else {
                        val uri = attr(line, "URI")?.let { base.resolve(it) } ?: throw IOException("key without address")
                        val iv = attr(line, "IV")?.removePrefix("0x")?.removePrefix("0X")?.takeIf { it.length == 32 }
                            ?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray()
                        Key(method, uri, iv)
                    }
                }
                line.isEmpty() || line.startsWith("#") -> Unit
                else -> {
                    val url = base.resolve(line) ?: continue
                    if (url.scheme == "http" || url.scheme == "https") out += Segment(seq, url, key)
                    seq++
                }
            }
        }
        return Media(out, target, ended, fmp4)
    }

    /** The best variant's address, and whether its sound comes separately (then it can't be copied as one file). */
    private fun bestVariant(text: String): Pair<String, Boolean>? {
        val lines = text.lines()
        val variants = lines.indices.filter { lines[it].startsWith("#EXT-X-STREAM-INF:") && it + 1 < lines.size && !lines[it + 1].startsWith("#") }
        val best = variants.maxByOrNull { i ->
            val res = attr(lines[i], "RESOLUTION")?.split('x')?.mapNotNull { it.toLongOrNull() }
            val pixels = if (res != null && res.size == 2) res[0] * res[1] else 0L
            pixels * 1_000_000_000L + (attr(lines[i], "BANDWIDTH")?.toLongOrNull() ?: 0L)
        } ?: return null
        val group = attr(lines[best], "AUDIO")
        val separate = group != null && lines.any { it.startsWith("#EXT-X-MEDIA:") && attr(it, "TYPE") == "AUDIO" && attr(it, "GROUP-ID") == group && attr(it, "URI") != null }
        return lines[best + 1].trim() to separate
    }

    private fun attr(line: String, name: String) =
        Regex("(?:^|[:,])$name=(\"[^\"]*\"|[^,]*)").find(line)?.groupValues?.get(1)?.trim('"')

    private fun fetchText(url: HttpUrl) = fetchBytes(url, MAX_PLAYLIST).toString(Charsets.UTF_8)

    private fun fetchBytes(url: HttpUrl, cap: Int): ByteArray {
        call(url).use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return readCapped(response.body.byteStream(), cap)
        }
    }

    private fun readCapped(input: java.io.InputStream, cap: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        input.use {
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > cap) throw IOException("too big")
            }
        }
        return out.toByteArray()
    }

    companion object {
        private const val MAX_PLAYLIST = 4 * 1024 * 1024
        private const val MAX_SEGMENT = 64 * 1024 * 1024
        private const val MAX_LINES = 100_000

        fun parse(url: String): HttpUrl? = url.toHttpUrlOrNull()
    }
}
