package dev.hew7.tv.record

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.Network
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.platform.JSONArray
import dev.hew7.tv.platform.JSONObject
import dev.hew7.tv.record.Recording.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

/**
 * Records live TV and downloads films and episodes, into the folder each system chooses ([start]),
 * while Hew7 TV runs (on Android, its recording service keeps it running). Each recording copies the channel exactly as it arrives ([StreamCopier]), through the
 * guarded client with the player's rules: so recording reaches nothing the player couldn't, and
 * nothing is re-encoded or rewritten.
 *
 * File names are made here from the channel and programme (unsafe characters removed); nothing from
 * the provider ever chooses where a file goes. The list of recordings is kept in the app's folder.
 */
object FileRecorder : Recorder {
    private const val MAX_AT_ONCE = 2
    private const val MAX_ITEMS = 300
    /** Below this much free space recordings stop, so the PC never fills up. */
    private const val MIN_FREE = 2L * 1024 * 1024 * 1024

    internal class Entry(val rec: Recording, val file: String)

    private lateinit var repo: ProviderRepository
    private lateinit var store: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val captures = ConcurrentHashMap<String, Capture>()
    private val lock = Any()
    private var entries: List<Entry> = emptyList()

    override var items by mutableStateOf<List<Recording>>(emptyList())
        private set

    /** Where recordings and downloads go (chosen by each system: Videos\Hew7 TV on a PC). */
    lateinit var folder: File
        private set

    @Volatile private var started = false

    override val canOpenFolder: Boolean get() = showFolder != null

    /** Shows [folder] in the system's file manager, where there is one. */
    private var showFolder: ((File) -> Unit)? = null

    /**
     * Told when something starts or stops needing the system to stay up (a recording or download
     * under way, or one due soon), so Android can keep its recording service running for it.
     */
    var onBusy: (Boolean) -> Unit = {}

    /** Starts the recorder: the list kept in [home], files saved into [saveTo]. */
    fun start(repository: ProviderRepository, home: File, saveTo: File, show: ((File) -> Unit)? = null) {
        if (started) return
        started = true
        repo = repository
        store = File(home, "recordings.json")
        folder = saveTo.apply { mkdirs() }
        showFolder = show
        synchronized(lock) {
            // A recording that was under way when Hew7 TV closed keeps what it got.
            entries = load().map { e ->
                when {
                    // A download can't carry on after Hew7 TV closed (what to fetch isn't kept).
                    e.rec.download && e.rec.state in ACTIVE -> Entry(e.rec.copy(state = State.FAILED), e.file)
                    e.rec.state != State.RECORDING -> e
                    else -> Entry(e.rec.copy(state = if (fileIn(e.file)?.isFile == true) State.DONE else State.FAILED), e.file)
                }
            }
            publish()
        }
        scope.launch { while (true) { runCatching { tick() }; delay(10_000) } }
        Runtime.getRuntime().addShutdownHook(Thread { captures.values.forEach { it.finish() } })
    }

    override fun recordNow(channel: LiveChannel, title: String?, stopAt: Long): Boolean {
        val now = System.currentTimeMillis() / 1000
        val name = title?.takeIf { it.isNotBlank() } ?: channel.name
        val entry = add(channel, name, now, stopAt.coerceAtLeast(now + 60)) ?: return false
        return begin(entry)
    }

    override fun schedule(channel: LiveChannel, title: String, start: Long, stop: Long): Boolean {
        val now = System.currentTimeMillis() / 1000
        if (stop <= now || stop <= start) return false
        val e = add(channel, title, start.coerceAtLeast(now), stop) ?: return false
        if (e.rec.start <= now) return begin(e)
        scope.launch { tick() }
        return true
    }

    override fun extend(id: String, stop: Long): Boolean = synchronized(lock) {
        val now = System.currentTimeMillis() / 1000
        if (stop <= now) return false
        entries = entries.map { if (it.rec.id == id) Entry(it.rec.copy(stop = stop), it.file) else it }
        save(); publish()
        true
    }

    /** A recording's end time as it is now (it can be moved while recording). */
    private fun stopOf(id: String, fallback: Long): Long = synchronized(lock) { entries.firstOrNull { it.rec.id == id }?.rec?.stop ?: fallback }

    override val folderName: String get() = folder.absolutePath

    override fun openFolder() {
        val show = showFolder ?: return
        scope.launch { runCatching { show(folder) } }
    }

    /** Films and episodes waiting or downloading (what to fetch isn't kept once Hew7 TV closes). */
    private val pending = ConcurrentHashMap<String, dev.hew7.tv.player.PlayItem>()

    override fun download(item: dev.hew7.tv.player.PlayItem): Boolean {
        if (item.locator is StreamLocator.Recorded) return false
        val now = System.currentTimeMillis() / 1000
        val e = synchronized(lock) {
            entries.firstOrNull { it.rec.download && it.rec.channelId == item.key && it.rec.state in ACTIVE }?.let { return true }
            if (entries.size >= MAX_ITEMS) return false
            val id = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val ext = extensionOf(item.locator)
            val base = clean(item.title + (item.subtitle?.let { " - $it" } ?: "")).ifEmpty { "Download" }
            var file = "$base.$ext"
            var n = 2
            while (File(folder, file).exists() || entries.any { it.file == file }) file = "$base ($n).$ext".also { n++ }
            Entry(Recording(id, item.key.take(200), item.subtitle.orEmpty().take(120), item.title.take(200), now, FOREVER, State.SCHEDULED, download = true), file)
                .also { entries = listOf(it) + entries; save(); publish() }
        }
        pending[e.rec.id] = item
        scope.launch { tick() }
        return true
    }

    /** The file type a film or episode is saved as: its own, from a list of video types; HLS becomes .ts. */
    private fun extensionOf(locator: StreamLocator): String {
        val ext = when (locator) {
            is StreamLocator.Xtream -> locator.extension
            is StreamLocator.Direct -> locator.url.full().substringBefore('?').substringAfterLast('/').substringAfterLast('.', "")
            else -> null
        }?.lowercase()
        return ext?.takeIf { it in VIDEO_EXT } ?: "ts"
    }

    override fun stop(id: String) {
        captures[id]?.finish()
    }

    override fun delete(id: String) {
        captures[id]?.finish()
        synchronized(lock) {
            val e = entries.firstOrNull { it.rec.id == id } ?: return
            fileIn(e.file)?.delete()
            entries = entries - e
            save(); publish()
        }
    }

    /** The file of a recording that can be played, or null. Only ever a file inside [folder]. */
    fun fileOf(id: String): File? = synchronized(lock) { entries.firstOrNull { it.rec.id == id } }?.let { fileIn(it.file) }?.takeIf { it.isFile }

    private fun fileIn(name: String): File? {
        if (!SAFE_FILE.matches(name)) return null
        val f = File(folder, name)
        return f.takeIf { it.canonicalFile.parentFile == folder.canonicalFile }
    }

    private fun add(channel: LiveChannel, title: String, start: Long, stop: Long): Entry? = synchronized(lock) {
        if (entries.size >= MAX_ITEMS) return null
        // The same programme isn't recorded twice.
        entries.firstOrNull { it.rec.channelId == channel.id && it.rec.state in ACTIVE && start < it.rec.stop && stop > it.rec.start }?.let { return it }
        val id = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val stamp = SimpleDateFormat("yyyy-MM-dd HHmm").format(Date(start * 1000))
        val base = clean("${channel.name} - $title - $stamp").ifEmpty { "Recording $stamp" }
        var file = "$base.ts"
        var n = 2
        while (File(folder, file).exists() || entries.any { it.file == file }) file = "$base ($n).ts".also { n++ }
        val e = Entry(Recording(id, channel.id, channel.name.take(120), title.take(200), start, stop, State.SCHEDULED), file)
        entries = listOf(e) + entries
        save(); publish()
        e
    }

    /** Starts due recordings, ends finished ones, and stops everything if the disk is nearly full. */
    private fun tick() {
        val now = System.currentTimeMillis() / 1000
        val lowSpace = folder.usableSpace in 1 until MIN_FREE
        val due = synchronized(lock) {
            entries.filter { it.rec.state == State.SCHEDULED && it.rec.start <= now }
        }
        for (e in due) {
            when {
                e.rec.stop <= now -> setState(e.rec.id, State.FAILED) // missed (Hew7 TV wasn't open)
                lowSpace || captures.size >= MAX_AT_ONCE -> if (e.rec.stop <= now) setState(e.rec.id, State.FAILED)
                else -> begin(e)
            }
        }
        captures.values.forEach { c -> if (lowSpace || stopOf(c.entry.rec.id, c.entry.rec.stop) <= now) c.finish() }
        synchronized(lock) {
            if (captures.isNotEmpty()) {
                entries = entries.map { e ->
                    val c = captures[e.rec.id] ?: return@map e
                    Entry(e.rec.copy(bytes = c.bytes(), total = c.total().takeIf { it > 0 } ?: e.rec.total), e.file)
                }
                publish()
            }
        }
    }

    private fun begin(e: Entry): Boolean {
        if (captures.size >= MAX_AT_ONCE || captures.containsKey(e.rec.id)) return captures.containsKey(e.rec.id)
        if (folder.usableSpace in 1 until MIN_FREE) return false
        val target = fileIn(e.file) ?: return false
        val capture = Capture(e, target)
        captures[e.rec.id] = capture
        setState(e.rec.id, State.RECORDING)
        Thread({ capture.run() }, "hew7tv-recording").apply { isDaemon = true; start() }
        return true
    }

    private fun ended(e: Entry, file: File, complete: Boolean) {
        captures.remove(e.rec.id)
        pending.remove(e.rec.id)
        // A download only counts when the whole film arrived; a part of one is removed.
        val ok = if (e.rec.download) complete && file.length() > 0 else file.length() > 0
        if (e.rec.download && !ok) file.delete()
        synchronized(lock) {
            entries = entries.map { x ->
                if (x.rec.id != e.rec.id) x
                else Entry(x.rec.copy(state = if (ok) State.DONE else State.FAILED, bytes = file.length()), x.file)
            }
            save(); publish()
        }
    }

    private fun setState(id: String, state: State) = synchronized(lock) {
        entries = entries.map { if (it.rec.id == id) Entry(it.rec.copy(state = state), it.file) else it }
        save(); publish()
    }

    private fun publish() {
        items = entries.map { it.rec }
        // Busy while something records or downloads, or a recording is due within the next day.
        val soon = System.currentTimeMillis() / 1000 + 24 * 3600
        onBusy(entries.any { it.rec.state == State.RECORDING || (it.rec.state == State.SCHEDULED && it.rec.start < soon) })
    }

    /**
     * One recording under way. A dropped stream is opened again (a new part each time) until the end
     * time; the parts are joined into the one file at the end (.ts parts join end to end).
     */
    private class Capture(val entry: Entry, val target: File) {
        @Volatile private var stopping = false
        @Volatile private var copier: StreamCopier? = null
        private val parts = ArrayList<File>()
        /** A download that arrived whole. */
        @Volatile private var complete = false

        fun total(): Long = copier?.expected ?: -1

        fun bytes(): Long = synchronized(parts) { parts.sumOf { it.length() } }

        fun finish() {
            stopping = true
            copier?.cancel()
        }

        fun run() {
            if (entry.rec.download) return runDownload()
            try {
                var tries = 0
                var extension = "ts"
                while (!stopping && System.currentTimeMillis() / 1000 < stopOf(entry.rec.id, entry.rec.stop) && tries < 30) {
                    val channel = runBlocking { repo.liveChannel(entry.rec.channelId) } ?: break
                    val url = runBlocking { repo.streamAddress(channel.locator, extension) } ?: break
                    val part = partFile(target, parts.size + 1)
                    synchronized(parts) { parts += part }
                    val gotData = once(url.full(), url.host, part)
                    if (stopping) break
                    // As the player does: an Xtream channel that won't come as .ts is tried as HLS.
                    if (!gotData && channel.locator is StreamLocator.Xtream && extension == "ts") extension = "m3u8"
                    tries++
                    Thread.sleep(if (gotData) 2_000 else 8_000)
                }
            } catch (_: Throwable) {
            } finally {
                join()
                ended(entry, target, complete = true)
            }
        }

        /** A film or episode: copied whole (up to three tries, each from the start). */
        private fun runDownload() {
            try {
                val item = pending[entry.rec.id] ?: return
                repeat(3) {
                    if (stopping || complete) return
                    val url = runBlocking { repo.streamAddress(item.locator, "ts") } ?: return
                    val part = partFile(target, 1)
                    synchronized(parts) { if (part !in parts) parts += part }
                    val parsed = StreamCopier.parse(url.full()) ?: return
                    val c = StreamCopier(Network.guarded(repo.mediaPolicy()) { url.host }) { !stopping }
                    copier = c
                    complete = try {
                        part.outputStream().buffered(256 * 1024).use { c.copy(parsed, it) }
                        !stopping && (c.expected <= 0 || part.length() >= c.expected)
                    } catch (_: java.io.IOException) {
                        false
                    }
                    if (!complete && !stopping) Thread.sleep(3_000)
                }
            } catch (_: Throwable) {
            } finally {
                join()
                ended(entry, target, complete)
            }
        }

        /** Copies [url] into [part] until the stream ends or the recording stops; true if anything was written. */
        private fun once(url: String, host: String, part: File): Boolean {
            val parsed = StreamCopier.parse(url) ?: return false
            val c = StreamCopier(Network.guarded(repo.mediaPolicy()) { host }) {
                !stopping && System.currentTimeMillis() / 1000 < stopOf(entry.rec.id, entry.rec.stop)
            }
            copier = c
            return try {
                part.outputStream().buffered(256 * 1024).use { c.copy(parsed, it) }
                part.length() > 0
            } catch (e: StreamCopier.Unsupported) {
                // A stream that can't be copied as one file won't become one by trying again.
                stopping = true
                part.length() > 0
            } catch (_: java.io.IOException) {
                part.length() > 0
            } finally {
                copier = null
            }
        }

        /** The parts, end to end, into the recording's file; the parts are then removed. Nothing recorded: no file. */
        private fun join() {
            val done = synchronized(parts) { parts.filter { it.isFile && it.length() > 0 } }
            if (done.isEmpty()) {
                synchronized(parts) { parts.forEach { it.delete() } }
                return
            }
            runCatching {
                // One part (the usual case) is simply renamed; several are copied end to end.
                if (done.size == 1 && done[0].renameTo(target)) return@runCatching
                target.outputStream().use { out -> done.forEach { p -> p.inputStream().use { it.copyTo(out, 256 * 1024) } } }
            }
            synchronized(parts) { parts.forEach { it.delete() } }
        }
    }

    /** A recording's [n]th part while it records: "Name.part1.ts". */
    fun partFile(target: File, n: Int) = File(target.parentFile, target.name.removeSuffix(".ts") + ".part$n.ts")

    // ---- The list, kept in the app's folder ----

    private fun save() {
        val list = JSONArray()
        entries.forEach { e ->
            list.put(JSONObject().put("id", e.rec.id).put("channel", e.rec.channelId).put("channelName", e.rec.channelName)
                .put("title", e.rec.title).put("start", e.rec.start.toString()).put("stop", e.rec.stop.toString())
                .put("state", e.rec.state.name).put("bytes", e.rec.bytes.toString()).put("file", e.file)
                .put("download", e.rec.download.toString()).put("total", e.rec.total.toString()))
        }
        runCatching {
            val part = File(store.parentFile, store.name + ".part")
            part.writeText(list.toString())
            java.nio.file.Files.move(part.toPath(), store.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
    }

    private fun load(): List<Entry> = runCatching {
        if (!store.isFile || store.length() > 1_000_000) return emptyList()
        val list = JSONArray(store.readText())
        (0 until minOf(list.length(), MAX_ITEMS)).mapNotNull { i ->
            runCatching {
                val o = list.getJSONObject(i)
                val file = o.getString("file").takeIf { SAFE_FILE.matches(it) } ?: return@runCatching null
                val id = o.getString("id").takeIf { ID.matches(it) } ?: return@runCatching null
                Entry(
                    Recording(
                        id, o.getString("channel").take(200), o.optString("channelName").take(120), o.optString("title").take(200),
                        o.getString("start").toLong(), o.getString("stop").toLong(),
                        State.valueOf(o.getString("state")), o.optString("bytes").toLongOrNull() ?: 0,
                        download = o.optString("download") == "true", total = o.optString("total").toLongOrNull() ?: 0,
                    ),
                    file,
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    /** A name Windows accepts and that can't point anywhere else: letters, digits, spaces and a few marks. */
    /** A title made safe as a file name (also used by the tests). */
    fun clean(s: String): String =
        s.filter { it.isLetterOrDigit() || it in " -_.,()&'" }.replace(Regex(" {2,}"), " ").trim().trim('.').take(120)
            // Windows treats these names as devices, whatever comes after them ("CON.ts" can't be saved).
            .let { if (WINDOWS_DEVICE.containsMatchIn(it)) "_$it" else it }

    private val WINDOWS_DEVICE = Regex("^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\.| |\$)", RegexOption.IGNORE_CASE)

    private val VIDEO_EXT = setOf("ts", "mp4", "mkv", "avi", "m4v", "mov", "webm", "mpg", "mpeg", "flv", "wmv")
    private val SAFE_FILE = Regex("""[\p{L}\p{N} \-_.,()&']{1,140}\.(ts|mp4|mkv|avi|m4v|mov|webm|mpg|mpeg|flv|wmv)""")
    /** A download has no end time. */
    private const val FOREVER = Long.MAX_VALUE / 4
    private val ID = Regex("[0-9a-f]{16}")
    private val ACTIVE = setOf(State.SCHEDULED, State.RECORDING)
}
