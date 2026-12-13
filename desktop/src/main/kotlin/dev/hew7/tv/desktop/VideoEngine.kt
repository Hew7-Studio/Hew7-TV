package dev.hew7.tv.desktop

import dev.hew7.tv.i18n.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.hew7.tv.player.StreamQuality
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameGrabber
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ShortBuffer
import java.util.ArrayDeque
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** A sound track the viewer can pick ([stream] is FFmpeg's stream number). */
/** A sound or subtitle track: its id, what the menu calls it, and its language code if the stream gives one. */
data class SoundTrack(val stream: Int, val label: String, val lang: String? = null)

/** What a Windows player screen needs from a playback engine: libmpv ([MpvEngine]), or FFmpeg ([VideoEngine]) when libmpv is missing. */
interface PlaybackEngine : Closeable {
    val buffering: Boolean
    val playing: Boolean
    val ended: Boolean
    val failed: Throwable?
    val durationMs: Long
    val quality: StreamQuality
    val stream: Int
    val soundTracks: List<SoundTrack>
    val soundTrack: Int
    /** Subtitle tracks (same shape as sound tracks); [subtitleTrack] is -1 when they're off. */
    val subtitleTracks: List<SoundTrack> get() = emptyList()
    val subtitleTrack: Int get() = -1
    val positionMs: Long
    fun play(url: String, startMs: Long, sound: Int = -1)
    fun chooseSound(stream: Int)
    fun chooseSubtitle(stream: Int) {}
    fun setPaused(paused: Boolean)
    fun seekTo(ms: Long)

    /** Stops what's playing; the engine stays ready for the next [play]. */
    fun stop()

    /** True when this engine can change speed and move the sound and subtitles (libmpv can; the FFmpeg fallback can't). */
    val canTune: Boolean get() = false
    fun setSpeed(rate: Float) {}
    fun setAudioDelay(ms: Long) {}
    fun setSubtitleDelay(ms: Long) {}
    /** Subtitle size in the screens' units (SubtitleSize.sp). */
    fun setSubtitleSize(sp: Int) {}

    /** The song a radio stream says is playing (its "ICY" title), cleaned; null when it says none. */
    val songTitle: String? get() = null

    /** True when the stream plays sound with no picture track at all (a radio station; cover art counts as none). */
    val soundOnly: Boolean get() = false

    /** The subtitle line showing now, for the app to draw itself (null when none, or a picture subtitle). */
    val subtitleText: String? get() = null

    /** Live TV paused or rewound: how far behind live it is (0 when live, or when the engine can't). */
    val behindLiveMs: Long get() = 0
    /** Moves within live TV's rewind buffer by [deltaMs]; back to live if that goes past it. */
    fun seekLive(deltaMs: Long) {}
    /** Back to what's on now. */
    fun goLive() {}

    /** The viewer's languages (codes like "en"), tried first on every stream; null subtitles means off. */
    fun preferLanguages(audio: String?, subtitles: String?) {}
}

/** One decoded picture, waiting for its moment on screen. */
class VideoFrame(val timeUs: Long, val width: Int, val height: Int, val pixels: ByteArray)

/**
 * Plays one stream at a time with FFmpeg: decodes on its own thread, plays the sound through Java's
 * audio output, and keeps pictures queued for [takeFrame] to show in step with the sound.
 *
 * FFmpeg only ever reads from [StreamRelay] (see there): it's limited to plain http and tcp, which
 * the relay on 127.0.0.1 is, plus the HLS decryption step. No file, pipe, UDP or other protocol.
 */
class VideoEngine : PlaybackEngine {
    override var buffering by mutableStateOf(true)
        private set
    override var playing by mutableStateOf(false)
        private set
    override var ended by mutableStateOf(false)
        private set
    override var failed by mutableStateOf<Throwable?>(null)
        private set
    override var durationMs by mutableLongStateOf(0L)
        private set
    override var quality by mutableStateOf(StreamQuality.NONE)
        private set
    /** The stream's sound tracks, and the one playing (its stream number; -1 before the stream opens). */
    override var soundTracks by mutableStateOf<List<SoundTrack>>(emptyList())
        private set
    override var soundTrack by mutableStateOf(-1)
        private set

    /** Changes with every new stream, so the screen drops the last one's picture. */
    override var stream by mutableStateOf(0)
        private set

    @Volatile private var session: Session? = null

    /** Bytes of sound handed to the output so far (for checks); pictures decoded likewise. */
    internal val soundBytes = java.util.concurrent.atomic.AtomicLong()
    internal val pictures = java.util.concurrent.atomic.AtomicLong()

    private var url: String? = null

    /** Starts [url] (a relay address) from [startMs], replacing whatever was playing; [sound] picks a track. */
    override fun play(url: String, startMs: Long, sound: Int) {
        this.url = url
        session?.stop()
        buffering = true
        ended = false
        failed = null
        durationMs = 0
        quality = StreamQuality.NONE
        stream++
        session = Session(url, startMs * 1000, sound).also { it.start() }
        playing = true
    }

    /** Switches to another sound track, carrying on from the same moment. */
    override fun chooseSound(stream: Int) {
        val u = url ?: return
        if (stream == soundTrack) return
        play(u, positionMs, stream)
    }

    override fun setPaused(paused: Boolean) {
        session?.paused = paused
        playing = !paused
    }

    override fun seekTo(ms: Long) {
        session?.seekUs = ms.coerceAtLeast(0) * 1000
    }

    /** Where playback is, by the sound being heard (or the clock, for a stream without sound). */
    override val positionMs: Long get() = (session?.clockUs() ?: 0L) / 1000

    /** The picture due now, if a new one is; older ones are dropped. */
    fun takeFrame(): VideoFrame? = session?.takeFrame()

    /** Gives a frame's memory back once it's no longer on screen. */
    fun recycle(frame: VideoFrame) = session?.recycle(frame)

    override fun close() = stop()

    override fun stop() {
        session?.stop()
        session = null
        buffering = false
        playing = false
    }

    private inner class Session(private val url: String, private val startUs: Long, private val sound: Int) {
        @Volatile var running = true
        @Volatile var paused = false
        @Volatile var seekUs = -1L
        private val frames = ArrayDeque<VideoFrame>()
        private val pool = ArrayDeque<ByteArray>()
        private var line: SourceDataLine? = null
        private var sampleRate = 48_000

        // The clock: where the stream's time stood when the sound output was last at [lineBase].
        @Volatile private var baseUs = startUs
        @Volatile private var lineBase = 0L
        @Volatile private var wallBase = System.nanoTime()
        @Volatile private var hasSound = false
        // Where playback stopped for good (the sound output is gone by then); -1 while it runs.
        @Volatile private var finalUs = -1L

        private val thread = Thread({ run() }, "hew7tv-video").apply { isDaemon = true }

        fun start() = thread.start()

        fun stop() {
            running = false
            synchronized(frames) { (frames as Object).notifyAll() }
        }

        fun clockUs(): Long {
            if (finalUs >= 0) return finalUs
            val l = line
            return if (hasSound && l != null) baseUs + (l.longFramePosition - lineBase) * 1_000_000 / sampleRate
            else if (paused) baseUs else baseUs + (System.nanoTime() - wallBase) / 1000
        }

        fun takeFrame(): VideoFrame? = synchronized(frames) {
            val now = clockUs()
            var due: VideoFrame? = null
            while (frames.isNotEmpty() && frames.first().timeUs <= now + 8_000) {
                due?.let { pool.addLast(it.pixels) }
                due = frames.removeFirst()
            }
            (frames as Object).notifyAll()
            due
        }

        fun recycle(frame: VideoFrame) = synchronized(frames) { if (pool.size < POOL) pool.addLast(frame.pixels) }

        private fun run() {
            var grabber: FFmpegFrameGrabber? = null
            try {
                val g = FFmpegFrameGrabber(url)
                grabber = g
                g.setOption("protocol_whitelist", "http,tcp,crypto")
                // A stalled read gives up after 15 s instead of hanging.
                g.setOption("rw_timeout", "15000000")
                g.pixelFormat = avutil.AV_PIX_FMT_BGRA
                g.sampleFormat = avutil.AV_SAMPLE_FMT_S16
                g.audioChannels = 2
                g.sampleRate = sampleRate
                if (sound >= 0) g.audioStream = sound
                g.start()
                if (!running) return
                if (startUs > 0) g.setTimestamp(startUs)
                durationMs = (g.lengthInTime / 1000).coerceAtLeast(0)
                quality = qualityOf(g)
                soundTracks = tracksOf(g)
                soundTrack = g.audioStream
                if (g.hasAudio()) openSound()
                restartClock(if (startUs > 0) startUs else 0)
                buffering = false
                var first = true
                // After a seek while paused, one picture is decoded so the new moment shows.
                var showOne = false
                while (running) {
                    val seek = seekUs
                    if (seek >= 0) {
                        seekUs = -1
                        buffering = true
                        g.setTimestamp(seek)
                        line?.flush()
                        synchronized(frames) { frames.forEach { pool.addLast(it.pixels) }; frames.clear() }
                        restartClock(seek)
                        first = true
                        showOne = paused
                        continue
                    }
                    if (paused && !showOne) {
                        line?.stop()
                        val at = clockUs()
                        while (paused && running && seekUs < 0) Thread.sleep(20)
                        restartClock(at)
                        line?.start()
                        continue
                    }
                    val f = g.grabFrame(true, true, true, false) ?: break
                    if (first) {
                        // The stream's own time can start anywhere (live TV rarely starts at 0).
                        restartClock(f.timestamp)
                        first = false
                        buffering = false
                    }
                    val samples = f.samples?.firstOrNull() as? ShortBuffer
                    if (samples != null && hasSound && !showOne) writeSound(samples)
                    val image = f.image?.firstOrNull() as? ByteBuffer
                    if (image != null) {
                        queue(f.timestamp, f.imageWidth, f.imageHeight, f.imageStride, image)
                        showOne = false
                    }
                }
                if (running) ended = true
            } catch (e: Throwable) {
                if (running) failed = e
            } finally {
                finalUs = clockUs()
                runCatching { line?.close() }
                runCatching { grabber?.release() }
            }
        }

        private fun restartClock(atUs: Long) {
            baseUs = atUs
            lineBase = line?.longFramePosition ?: 0L
            wallBase = System.nanoTime()
        }

        private fun openSound() {
            val format = AudioFormat(sampleRate.toFloat(), 16, 2, true, false)
            val l = AudioSystem.getSourceDataLine(format)
            // About a fifth of a second of sound queued: enough not to stutter, little delay.
            l.open(format, sampleRate / 5 * 4)
            l.start()
            line = l
            hasSound = true
        }

        private var soundBytes = ByteArray(0)

        private fun writeSound(samples: ShortBuffer) {
            val n = samples.remaining()
            if (soundBytes.size < n * 2) soundBytes = ByteArray(n * 2)
            for (i in 0 until n) {
                val s = samples.get(samples.position() + i).toInt()
                soundBytes[i * 2] = s.toByte()
                soundBytes[i * 2 + 1] = (s shr 8).toByte()
            }
            // Blocks while the output is full: this is what keeps decoding in step with real time.
            line?.write(soundBytes, 0, n * 2)
            this@VideoEngine.soundBytes.addAndGet(n * 2L)
        }

        private fun queue(timeUs: Long, width: Int, height: Int, stride: Int, image: ByteBuffer) {
            val rowBytes = width * 4
            val size = rowBytes * height
            val pixels = synchronized(frames) {
                // Wait while the queue is full, or (without sound) while this picture is well ahead of time.
                while (running && seekUs < 0 && (frames.size >= QUEUE || (!hasSound && timeUs - clockUs() > 100_000))) {
                    (frames as Object).wait(10)
                }
                if (!running || seekUs >= 0) return
                pool.pollFirst()?.takeIf { it.size == size } ?: ByteArray(size)
            }
            if (stride == rowBytes) {
                image.duplicate().apply { position(0) }.get(pixels, 0, size)
            } else {
                val src = image.duplicate()
                for (y in 0 until height) {
                    src.position(y * stride)
                    src.get(pixels, y * rowBytes, rowBytes)
                }
            }
            synchronized(frames) { frames.addLast(VideoFrame(timeUs, width, height, pixels)) }
            pictures.incrementAndGet()
        }
    }

    private fun tracksOf(g: FFmpegFrameGrabber): List<SoundTrack> = runCatching {
        val fc = g.formatContext
        val audio = (0 until fc.nb_streams()).filter { fc.streams(it).codecpar().codec_type() == avutil.AVMEDIA_TYPE_AUDIO }
        audio.mapIndexed { n, i ->
            val st = fc.streams(i)
            val lang = avutil.av_dict_get(st.metadata(), "language", null, 0)?.value()?.getString()
            val title = avutil.av_dict_get(st.metadata(), "title", null, 0)?.value()?.getString()
            val channels = st.codecpar().ch_layout().nb_channels()
            val name = lang?.let(StreamQuality::languageName) ?: title?.take(40) ?: tr("Track {}", n + 1)
            val layout = when (channels) { 8 -> " · 7.1"; 6 -> " · 5.1"; 2 -> tr(" · Stereo"); 1 -> tr(" · Mono"); else -> "" }
            SoundTrack(i, name + layout)
        }
    }.getOrDefault(emptyList())

    private fun qualityOf(g: FFmpegFrameGrabber): StreamQuality {
        val video = buildList {
            val w = maxOf(g.imageWidth, g.imageHeight)
            val h = minOf(g.imageWidth, g.imageHeight)
            when {
                w >= 3800 || h >= 2000 -> add("4K")
                w >= 1900 || h >= 1000 -> add(tr("Full HD"))
                w >= 1200 || h >= 700 -> add("HD")
                h > 0 -> add("SD")
            }
            if (g.frameRate >= 49) add("${g.frameRate.toInt()} fps")
        }
        val audio = buildList {
            when (g.audioCodecName?.lowercase()) {
                "eac3" -> add(tr("Dolby Digital Plus"))
                "ac3" -> add(tr("Dolby Digital"))
                "truehd" -> add(tr("Dolby TrueHD"))
                "dts" -> add("DTS")
            }
            val channels = runCatching { g.formatContext.streams(g.audioStream).codecpar().ch_layout().nb_channels() }.getOrDefault(0)
            when (channels) {
                8 -> add("7.1")
                6 -> add("5.1")
                2 -> add(tr("Stereo"))
                1 -> add(tr("Mono"))
            }
        }
        // HLS lists the same sound once per picture quality, so tracks are counted by language.
        val languages = runCatching {
            val fc = g.formatContext
            (0 until fc.nb_streams()).map { fc.streams(it) }
                .filter { it.codecpar().codec_type() == avutil.AVMEDIA_TYPE_AUDIO }
                .map { st -> avutil.av_dict_get(st.metadata(), "language", null, 0)?.value()?.getString().orEmpty() }
        }.getOrDefault(emptyList())
        val language = languages.firstOrNull { it.isNotEmpty() && it != "und" }
        return StreamQuality(video, audio, language = language?.let(StreamQuality::languageName), audioTracks = languages.filter { it.isNotEmpty() && it != "und" }.distinct().size.coerceAtLeast(if (languages.isEmpty()) 0 else 1))
    }

    companion object {
        private const val QUEUE = 12
        private const val POOL = 16

        init {
            // FFmpeg's own messages are switched off: they can include stream addresses.
            avutil.av_log_set_level(avutil.AV_LOG_QUIET)
        }
    }
}
