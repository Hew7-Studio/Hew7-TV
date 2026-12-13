package dev.hew7.tv.desktop

import dev.hew7.tv.data.Network
import dev.hew7.tv.data.PolicyBlocked
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The only way video reaches the player on a PC. FFmpeg never goes on the network itself: it reads
 * from this relay, which listens on this PC alone (127.0.0.1) under a random 128-bit path, and fetches
 * everything through Hew7 TV's guarded client, the same rules as on the TV (https unless allowed,
 * no redirects into the home network). HLS playlists are rewritten so every segment, key and
 * sub-playlist comes through here too; an address the relay didn't hand out gets nothing.
 */
class StreamRelay(private val client: OkHttpClient) : Closeable {
    private val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val server = ServerSocket().apply { bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16) }
    private val workers: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "hew7tv-relay").apply { isDaemon = true } }

    // Addresses handed out so far, by number; the oldest are forgotten so a long live stream can't grow this forever.
    private val urls = object : LinkedHashMap<Int, HttpUrl>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, HttpUrl>) = size > MAX_URLS
    }
    private val ids = HashMap<HttpUrl, Int>()
    private var nextId = 0

    /** Why the last request was refused by the rules, for the player's message; null when none was. */
    @Volatile var blocked: PolicyBlocked? = null
        private set

    init {
        workers.execute {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                workers.execute { socket.use { runCatching { serve(it) } } }
            }
        }
    }

    /** The recording this relay serves to the player, if any (one at a time: one player, one video). */
    @Volatile private var file: java.io.File? = null

    /**
     * The relay address the player opens for a recording on this PC. Only this one file is served, and
     * only one inside the recordings folder ([Recordings.folder] checks it before it gets here).
     */
    fun fileAddress(recording: java.io.File): String {
        file = recording
        return "http://127.0.0.1:${server.localPort}/$token/$FILE_NAME"
    }

    /** The relay address the player opens for [url]. */
    fun address(url: HttpUrl): String = "http://127.0.0.1:${server.localPort}/$token/${idOf(url)}${extensionOf(url)}"

    /**
     * The original file extension (".ts", ".m3u8"…), kept on the relay address: FFmpeg checks that an
     * HLS segment's extension matches what it contains, and that check stays on.
     */
    private fun extensionOf(url: HttpUrl): String =
        url.pathSegments.lastOrNull()?.substringAfterLast('.', "")?.lowercase()?.takeIf { EXT.matches(it) }?.let { ".$it" }.orEmpty()

    private fun idOf(url: HttpUrl): Int = synchronized(urls) {
        ids[url]?.takeIf { urls.containsKey(it) } ?: nextId++.also { id ->
            urls[id] = url
            ids[url] = id
            if (ids.size > MAX_URLS * 2) ids.entries.retainAll { urls.containsKey(it.value) }
        }
    }

    private fun urlOf(path: String): HttpUrl? {
        val parts = path.removePrefix("/").split('/')
        if (parts.size != 2 || !constantTimeEquals(parts[0], token)) return null
        val id = parts[1].substringBefore('.').toIntOrNull() ?: return null
        return synchronized(urls) { urls[id] }
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 30_000
        // Bound to loopback already; checked again so nothing from another machine is ever served.
        if (!socket.inetAddress.isLoopbackAddress) return
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        val head = readHead(input) ?: return
        val lines = head.split("\r\n")
        val request = lines.first().split(' ')
        if (request.size != 3 || request[0] != "GET") return reply(out, 405, "Method Not Allowed")
        val range = lines.drop(1).firstOrNull { it.startsWith("range:", ignoreCase = true) }?.substringAfter(':')?.trim()
            // Only a plain byte range is passed on.
            ?.takeIf { RANGE.matches(it) }
        if (constantTimeEquals(request[1], "/$token/$FILE_NAME")) {
            val f = file ?: return reply(out, 404, "Not Found")
            return sendFile(out, f, range)
        }
        val url = urlOf(request[1]) ?: return reply(out, 404, "Not Found")

        val call = Request.Builder().url(url).header("User-Agent", Network.USER_AGENT)
            .apply { if (range != null) header("Range", range) }.build()
        val response = try {
            client.newCall(call).execute()
        } catch (e: IOException) {
            generateSequence(e as Throwable) { it.cause }.filterIsInstance<PolicyBlocked>().firstOrNull()?.let { blocked = it; return reply(out, 403, "Forbidden") }
            return reply(out, 502, "Bad Gateway")
        }
        response.use { send(out, it) }
    }

    private fun send(out: OutputStream, response: Response) {
        val body = response.body
        val type = response.header("Content-Type").orEmpty()
        val finalUrl = response.request.url
        if (response.isSuccessful && isPlaylist(type, finalUrl)) {
            val text = body.source().let { src ->
                if (!src.request(MAX_PLAYLIST)) src.buffer.readUtf8() else return reply(out, 502, "Bad Gateway")
            }
            val rewritten = rewrite(text, finalUrl).toByteArray()
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${rewritten.size}\r\n" +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
            out.write(rewritten)
            out.flush()
            return
        }
        val status = response.code.takeIf { it in 200..599 } ?: 502
        val headers = StringBuilder("HTTP/1.1 $status ${if (response.isSuccessful) "OK" else "Error"}\r\n")
        // Only what the player needs; nothing else from the provider is passed on.
        for (name in listOf("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges")) {
            response.header(name)?.takeIf { SAFE_HEADER.matches(it) }?.let { headers.append("$name: $it\r\n") }
        }
        headers.append("Connection: close\r\n\r\n")
        out.write(headers.toString().toByteArray())
        try {
            body.byteStream().copyTo(out, 64 * 1024)
        } catch (_: SocketException) {
            // The player closed the connection (seeking, changing channel): nothing to do.
        }
        out.flush()
    }

    /** Every address in a playlist becomes a relay address; one that isn't http(s) becomes a dead one. */
    private fun rewrite(text: String, base: HttpUrl): String = bestVariantOnly(text).lineSequence().joinToString("\n") { line ->
        val trimmed = line.trim()
        when {
            trimmed.isEmpty() -> line
            trimmed.startsWith("#") -> URI_ATTR.replace(line) { m -> "URI=\"${relayed(m.groupValues[1], base)}\"" }
            else -> relayed(trimmed, base)
        }
    }

    /**
     * A master playlist (several qualities of one channel) is cut down to its best quality and that
     * quality's main sound track. Otherwise FFmpeg fetches every quality at once, plays the first
     * (often the lowest) and spends the connection on the rest.
     */
    internal fun bestVariantOnly(text: String): String {
        val lines = text.lines()
        val variants = lines.indices.filter { lines[it].startsWith("#EXT-X-STREAM-INF:") && it + 1 < lines.size }
        if (variants.size < 2) return text
        fun attr(line: String, name: String) = Regex("(?:^|[:,])$name=(\"[^\"]*\"|[^,]*)").find(line)?.groupValues?.get(1)?.trim('"')
        val best = variants.maxBy { i ->
            val res = attr(lines[i], "RESOLUTION")?.split('x')?.mapNotNull { it.toLongOrNull() }
            val pixels = if (res != null && res.size == 2) res[0] * res[1] else 0L
            pixels * 1_000_000_000L + (attr(lines[i], "BANDWIDTH")?.toLongOrNull() ?: 0L)
        }
        val audioGroup = attr(lines[best], "AUDIO")
        val audios = lines.filter { it.startsWith("#EXT-X-MEDIA:") && attr(it, "TYPE") == "AUDIO" && attr(it, "GROUP-ID") == audioGroup }
        val audio = audios.firstOrNull { attr(it, "DEFAULT") == "YES" } ?: audios.firstOrNull()
        val out = ArrayList<String>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> { if (i == best) { out += line; out += lines[i + 1] }; i += 2; continue }
                line.startsWith("#EXT-X-I-FRAME-STREAM-INF:") -> Unit
                line.startsWith("#EXT-X-MEDIA:") -> if (line === audio) out += line
                else -> out += line
            }
            i++
        }
        return out.joinToString("\n")
    }

    private fun relayed(ref: String, base: HttpUrl): String {
        val target = base.resolve(ref)?.takeIf { it.scheme == "http" || it.scheme == "https" }
        return if (target != null) address(target) else "http://127.0.0.1:${server.localPort}/$token/none"
    }

    /**
     * A recording, from [range]'s start (so the player can seek). The file may still be growing while
     * it records, so the length is what's there now.
     */
    private fun sendFile(out: OutputStream, f: java.io.File, range: String?) {
        java.io.RandomAccessFile(f, "r").use { raf ->
            val length = raf.length()
            val from = range?.removePrefix("bytes=")?.substringBefore('-')?.toLongOrNull()?.coerceIn(0, length) ?: 0L
            val to = range?.substringAfter('-')?.toLongOrNull()?.coerceIn(from, (length - 1).coerceAtLeast(from)) ?: (length - 1)
            val count = (to - from + 1).coerceAtLeast(0)
            val head = if (range != null && length > 0) "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-$to/$length\r\n" else "HTTP/1.1 200 OK\r\n"
            val type = when (f.extension.lowercase()) { "mp4", "m4v", "mov" -> "video/mp4"; "mkv" -> "video/x-matroska"; "webm" -> "video/webm"; else -> "video/mp2t" }
            out.write((head + "Content-Type: $type\r\nAccept-Ranges: bytes\r\nContent-Length: $count\r\nConnection: close\r\n\r\n").toByteArray())
            raf.seek(from)
            val buf = ByteArray(64 * 1024)
            var left = count
            while (left > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
            out.flush()
        }
    }

    private fun isPlaylist(type: String, url: HttpUrl) =
        type.contains("mpegurl", ignoreCase = true) || url.encodedPath.endsWith(".m3u8", ignoreCase = true)

    private fun reply(out: OutputStream, code: Int, text: String) {
        out.write("HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        out.flush()
    }

    /** The request line and headers, or null if they're too long or never end. */
    private fun readHead(input: InputStream): String? {
        val buf = StringBuilder()
        while (buf.length < MAX_HEAD) {
            val b = input.read()
            if (b < 0) return null
            buf.append(b.toChar())
            if (buf.endsWith("\r\n\r\n")) return buf.substring(0, buf.length - 4)
        }
        return null
    }

    private fun constantTimeEquals(a: String, b: String) = java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    override fun close() {
        runCatching { server.close() }
        workers.shutdownNow()
    }

    companion object {
        private const val MAX_URLS = 4096
        private const val FILE_NAME = "recording.ts"
        private const val MAX_HEAD = 16 * 1024
        private const val MAX_PLAYLIST = 4L * 1024 * 1024
        private val URI_ATTR = Regex("URI=\"([^\"]*)\"")
        private val RANGE = Regex("bytes=\\d*-\\d*")
        private val EXT = Regex("[a-z0-9]{1,5}")
        private val SAFE_HEADER =Regex("[\\x20-\\x7E]{1,256}")

        fun parse(url: String): HttpUrl? = url.toHttpUrlOrNull()
    }
}
