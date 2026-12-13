package dev.hew7.tv.desktop

import dev.hew7.tv.player.NerdLine
import dev.hew7.tv.i18n.tr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import dev.hew7.tv.player.StreamQuality
import java.awt.Color
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.util.Locale

/**
 * Plays through libmpv: decoding on the graphics card where it can, drawing with Direct3D 11 into a
 * borderless window kept exactly behind Hew7 TV's own (which turns see-through while a video plays,
 * so the controls sit on top). Smooth at 4K, with HDR, subtitles and every sound track.
 *
 * Locked down like the FFmpeg player: mpv reads only relay addresses (FFmpeg inside it knows just
 * http, tcp and crypto, and the relay serves only what it handed out), and loads no config, scripts,
 * youtube-dl, or other files beside the video.
 */
class MpvEngine private constructor(private val lib: MpvLib, private val ctx: Pointer, private val video: VideoWindow) : PlaybackEngine {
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
    override var stream by mutableStateOf(0)
        private set
    override var soundTracks by mutableStateOf<List<SoundTrack>>(emptyList())
        private set
    override var soundTrack by mutableStateOf(-1)
        private set
    override var subtitleTracks by mutableStateOf<List<SoundTrack>>(emptyList())
        private set
    override var subtitleTrack by mutableStateOf(-1)
        private set

    /**
     * True once mpv has a picture on screen. Until then (loading, a new channel, an error) the app's
     * window stays solid, so nothing behind it on the desktop ever shows through.
     */
    var showingPicture by mutableStateOf(false)
        private set

    @Volatile private var open = true
    @Volatile private var lastUrl: String? = null

    private val events = Thread({ eventLoop() }, "hew7tv-mpv-events").apply { isDaemon = true; start() }
    private val watcher = Thread({ watchLoop() }, "hew7tv-mpv-state").apply { isDaemon = true; start() }
    private val subtitles = Thread({ subtitleLoop() }, "hew7tv-mpv-subtitles").apply { isDaemon = true; start() }

    override val positionMs: Long get() = (prop("time-pos")?.toDoubleOrNull()?.times(1000))?.toLong() ?: 0L

    override fun play(url: String, startMs: Long, sound: Int) {
        lastUrl = url
        songTitle = null
        soundOnly = false
        shifted = false
        behindLiveMs = 0
        buffering = true
        ended = false
        failed = null
        durationMs = 0
        quality = StreamQuality.NONE
        showingPicture = false
        stream++
        val options = buildList {
            if (startMs > 0) add("start=" + String.format(Locale.ROOT, "%.3f", startMs / 1000.0))
            if (sound >= 0) add("aid=$sound")
        }.joinToString(",")
        command("loadfile", url, "replace", "-1", options)
        set("pause", "no")
        playing = true
    }

    // An ordinary stop ends the file without "ended" or "failed" (only those count as the stream stopping).
    override fun stop() {
        command("stop")
        playing = false
        buffering = false
    }

    override fun chooseSound(stream: Int) {
        set("aid", stream.toString())
        soundTrack = stream
    }

    override fun chooseSubtitle(stream: Int) {
        set("sid", if (stream < 0) "no" else stream.toString())
        subtitleTrack = stream
        showSubtitles(stream)
    }

    /** Picture subtitles (DVD, Blu-ray, broadcast) are drawn by libmpv; text ones by the app, from [subtitleText]. */
    private fun showSubtitles(stream: Int) {
        set("sub-visibility", if (stream in pictureSubs) "yes" else "no")
        if (stream !in textSubs()) subtitleText = null
    }

    private fun textSubs(): Set<Int> = subtitleTracks.mapTo(HashSet()) { it.stream } - pictureSubs

    /** The ids of picture subtitle tracks in the stream playing. */
    @Volatile private var pictureSubs: Set<Int> = emptySet()

    override var subtitleText by mutableStateOf<String?>(null)

    override var songTitle by mutableStateOf<String?>(null)
    override var soundOnly by mutableStateOf(false)
        private set

    override fun preferLanguages(audio: String?, subtitles: String?) {
        // Language codes only (letters and dashes), never anything else into libmpv's options.
        fun code(s: String?) = s?.takeIf { it.length in 2..12 && it.all { c -> c.isLetter() || c == '-' } }
        code(audio)?.let { set("alang", it) }
        val sub = code(subtitles)
        if (sub != null) { set("slang", sub); set("sid", "auto") } else set("sid", "no")
    }

    override val canTune: Boolean get() = true

    // Values come only from the app's own fixed choices (PlaySpeed, AvDelay), formatted here: never typed text.
    override fun setSpeed(rate: Float) = set("speed", "%.2f".format(java.util.Locale.ROOT, rate.coerceIn(0.25f, 4f)))

    override fun setAudioDelay(ms: Long) = set("audio-delay", "%.3f".format(java.util.Locale.ROOT, ms.coerceIn(-10_000, 10_000) / 1000.0))

    override fun setSubtitleDelay(ms: Long) = set("sub-delay", "%.3f".format(java.util.Locale.ROOT, ms.coerceIn(-10_000, 10_000) / 1000.0))

    override fun setPaused(paused: Boolean) {
        set("pause", if (paused) "yes" else "no")
        playing = !paused
        if (paused) shifted = true
    }

    /** True once live TV was paused or rewound (until it's back at live); then [behindLiveMs] counts. */
    @Volatile private var shifted = false

    override var behindLiveMs by mutableStateOf(0L)
        private set

    /** The end of what's been received so far, in the stream's time (seconds), or null. */
    private fun cacheEnd(): Double? = prop("demuxer-cache-time")?.toDoubleOrNull()

    override fun seekLive(deltaMs: Long) {
        val pos = prop("time-pos")?.toDoubleOrNull() ?: return
        val end = cacheEnd() ?: return
        val target = pos + deltaMs / 1000.0
        if (deltaMs > 0 && target >= end - LIVE_EDGE_S) return goLive()
        shifted = true
        command("seek", String.format(Locale.ROOT, "%.3f", target.coerceAtLeast(0.0)), "absolute")
    }

    override fun goLive() {
        val end = cacheEnd() ?: return
        command("seek", String.format(Locale.ROOT, "%.3f", (end - LIVE_EDGE_S).coerceAtLeast(0.0)), "absolute")
        shifted = false
        behindLiveMs = 0
        if (!playing) setPaused(false)
    }

    override fun seekTo(ms: Long) {
        command("seek", String.format(Locale.ROOT, "%.3f", ms.coerceAtLeast(0) / 1000.0), "absolute")
    }

    /** The picture shape, as mpv's aspect and pan-and-scan settings. */
    fun shape(shape: dev.hew7.tv.player.PictureShape) {
        set("keepaspect", if (shape == dev.hew7.tv.player.PictureShape.STRETCH) "no" else "yes")
        set("panscan", if (shape == dev.hew7.tv.player.PictureShape.FILL) "1.0" else "0.0")
        set("video-aspect-override", when (shape) {
            dev.hew7.tv.player.PictureShape.WIDE -> "16:9"
            dev.hew7.tv.player.PictureShape.STANDARD -> "4:3"
            else -> "no"
        })
    }

    /** Shows the video window behind [over] and keeps it there; hides it again with null. */
    fun attach(over: Window?) = video.follow(over)

    /** For multi-view: the part of Hew7 TV's window this picture fills (window units), or null for all of it. */
    fun setArea(area: java.awt.Rectangle?) = video.place(area)

    /** Multi-view plays only the chosen tile's sound. */
    fun setMuted(muted: Boolean) = set("mute", if (muted) "yes" else "no")

    override fun close() {
        if (!open) return
        open = false
        video.follow(null)
        lib.mpv_wakeup(ctx)
        runCatching { events.join(2000) }
        lib.mpv_terminate_destroy(ctx)
        video.dispose()
    }

    /** A property's value, for the automated playback checks. */
    internal fun stat(name: String): String? = prop(name)

    private fun set(name: String, value: String) { if (open) lib.mpv_set_property_string(ctx, name, value) }

    private fun command(vararg args: String) { if (open) lib.mpv_command(ctx, arrayOf(*args, null)) }

    private fun prop(name: String): String? {
        if (!open) return null
        val p = lib.mpv_get_property_string(ctx, name) ?: return null
        return try { p.getString(0, "UTF-8") } finally { lib.mpv_free(p) }
    }

    private fun eventLoop() {
        while (open) {
            val e = lib.mpv_wait_event(ctx, 0.5)
            when (e.getInt(0)) {
                Mpv.EVENT_SHUTDOWN -> return
                Mpv.EVENT_FILE_LOADED -> {
                    buffering = false
                    readTracks()
                }
                // Playback has (re)started: once the video has a size, its first picture is being shown.
                Mpv.EVENT_PLAYBACK_RESTART, Mpv.EVENT_VIDEO_RECONFIG ->
                    if ((prop("video-params/w")?.toIntOrNull() ?: 0) > 0) showingPicture = true
                Mpv.EVENT_END_FILE -> {
                    val data = e.getPointer(16) ?: continue
                    when (data.getInt(0)) {
                        Mpv.END_EOF -> ended = true
                        Mpv.END_ERROR -> { showingPicture = false; failed = MpvFailure(data.getInt(4)) }
                    }
                }
            }
        }
    }

    /**
     * The text subtitle line showing now, read 20 times a second while a text subtitle track is on
     * (the app draws it, as on the TV). Plain text only, capped in length.
     */
    private fun subtitleLoop() {
        while (open) {
            Thread.sleep(50)
            if (!open) return
            val on = subtitleTrack >= 0 && subtitleTrack !in pictureSubs
            val text = if (on) prop("sub-text")?.replace("\r", "")?.trim()?.take(dev.hew7.tv.player.MAX_CUE_CHARS)?.ifEmpty { null } else null
            if (text != subtitleText) subtitleText = text
        }
    }

    /** The bar's position, buffering, length and stream details, a few times a second. */
    private fun watchLoop() {
        while (open) {
            Thread.sleep(250)
            if (!open || lastUrl == null) continue
            buffering = prop("paused-for-cache") == "yes" || prop("seeking") == "yes" && prop("time-pos") == null
            // A radio stream's song, as Shoutcast/Icecast send it (cleaned like all provider text).
            val song = prop("metadata/by-key/icy-title")?.let { dev.hew7.tv.core.security.cleanText(it, 120) }
            if (song != songTitle) songTitle = song
            // Sound only: a sound track picked and no picture track (a TV channel's picture track exists before its first frame).
            val radio = prop("current-tracks/audio/id") != null &&
                (prop("current-tracks/video/id") == null || prop("current-tracks/video/albumart") == "yes")
            if (radio != soundOnly) soundOnly = radio
            prop("duration")?.toDoubleOrNull()?.let { durationMs = (it * 1000).toLong() }
            prop("aid")?.toIntOrNull()?.let { soundTrack = it }
            // How far behind live, once paused or rewound (what's received keeps coming meanwhile).
            behindLiveMs = if (shifted) {
                val pos = prop("time-pos")?.toDoubleOrNull()
                val end = cacheEnd()
                if (pos != null && end != null) ((end - pos) * 1000).toLong().coerceAtLeast(0) else behindLiveMs
            } else 0
            val sid = prop("sid")?.toIntOrNull() ?: -1
            if (sid != subtitleTrack) { subtitleTrack = sid; showSubtitles(sid) }
            quality = readQuality()
        }
    }

    private fun readTracks() {
        val count = prop("track-list/count")?.toIntOrNull() ?: 0
        val sounds = ArrayList<SoundTrack>()
        val subs = ArrayList<SoundTrack>()
        val pictures = HashSet<Int>()
        for (i in 0 until count) {
            val type = prop("track-list/$i/type")
            val id = prop("track-list/$i/id")?.toIntOrNull() ?: continue
            val code = prop("track-list/$i/lang")?.takeIf { it.length in 2..12 && it.all { c -> c.isLetter() || c == '-' } }
            val lang = code?.let(StreamQuality::languageName)
            val title = prop("track-list/$i/title")?.take(40)
            val name = lang ?: title ?: "Track ${(if (type == "audio") sounds else subs).size + 1}"
            when (type) {
                "audio" -> {
                    val layout = when (prop("track-list/$i/demux-channel-count")?.toIntOrNull()) {
                        8 -> " · 7.1"; 6 -> " · 5.1"; 2 -> " · Stereo"; 1 -> " · Mono"; else -> ""
                    }
                    sounds += SoundTrack(id, name + layout, code)
                }
                "sub" -> {
                    subs += SoundTrack(id, name, code)
                    if (prop("track-list/$i/codec") in PICTURE_SUBTITLE_CODECS) pictures += id
                }
            }
        }
        soundTracks = sounds
        subtitleTracks = subs
        pictureSubs = pictures
        showSubtitles(subtitleTrack)
    }

    private fun readQuality(): StreamQuality {
        val w = prop("video-params/w")?.toIntOrNull() ?: 0
        val h = prop("video-params/h")?.toIntOrNull() ?: 0
        val video = buildList {
            val long = maxOf(w, h)
            val short = minOf(w, h)
            when {
                long >= 3800 || short >= 2000 -> add("4K")
                long >= 1900 || short >= 1000 -> add("Full HD")
                long >= 1200 || short >= 700 -> add("HD")
                short > 0 -> add("SD")
            }
            when (prop("video-params/gamma")) {
                "pq" -> add("HDR10")
                "hlg" -> add("HLG")
            }
            prop("container-fps")?.toDoubleOrNull()?.takeIf { it >= 49 }?.let { add("${it.toInt()} fps") }
        }
        val audio = buildList {
            when (prop("audio-codec-name")) {
                "eac3" -> add("Dolby Digital Plus")
                "ac3" -> add("Dolby Digital")
                "truehd" -> add("Dolby TrueHD")
                "dts" -> add("DTS")
            }
            when (prop("audio-params/channel-count")?.toIntOrNull()) {
                8 -> add("7.1"); 6 -> add("5.1"); 2 -> add("Stereo"); 1 -> add("Mono")
            }
        }
        val language = soundTracks.firstOrNull { it.stream == soundTrack }?.label?.substringBefore(" · ")?.takeIf { !it.startsWith("Track ") }
        val code = soundTracks.firstOrNull { it.stream == soundTrack }?.lang?.takeIf { it.length in 2..3 && !it.equals("und", true) }?.uppercase()
        return StreamQuality(video, audio, language = language, audioTracks = soundTracks.size, subtitleTracks = subtitleTracks.size,
            languageCode = code, nerd = nerdLines(w, h), network = network())
    }

    private fun network(): dev.hew7.tv.player.NetworkSpeed? {
        val ahead = prop("demuxer-cache-duration")?.toDoubleOrNull() ?: return null
        val arrives = prop("cache-speed")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { (it * 8).toLong() }
        val needs = listOfNotNull(prop("video-bitrate")?.toDoubleOrNull(), prop("audio-bitrate")?.toDoubleOrNull()).sum().takeIf { it > 0 }?.toLong()
        return dev.hew7.tv.player.NetworkSpeed(arrives, needs, (ahead * 1000).toLong())
    }

    /** Every detail libmpv reports about what's playing, for Stats for Nerds. */
    private fun nerdLines(w: Int, h: Int): List<NerdLine> = buildList {
        fun p(name: String) = prop(name)?.takeIf { it.isNotBlank() }?.take(80)
        fun mbps(bits: String?) = bits?.toDoubleOrNull()?.takeIf { it > 0 }?.let { String.format(java.util.Locale.ROOT, "%.1f Mb/s", it / 1e6) }
        p("video-codec")?.let { add(NerdLine("Picture", "Video", it)) }
        if (w > 0) add(NerdLine("Picture", "Resolution", "$w × $h"))
        p("container-fps")?.toDoubleOrNull()?.let { add(NerdLine("Picture", "Frame rate", String.format(java.util.Locale.ROOT, "%.3g fps", it))) }
        listOfNotNull(p("video-params/gamma"), p("video-params/primaries"), p("video-params/colormatrix")).takeIf { it.isNotEmpty() }
            ?.let { add(NerdLine("Picture", "Colour", it.joinToString(" · "))) }
        p("video-params/pixelformat")?.let { add(NerdLine("Picture", "Pixel format", it)) }
        mbps(p("video-bitrate"))?.let { add(NerdLine("Picture", "Bitrate", it)) }
        p("audio-codec")?.let { add(NerdLine("Sound", "Audio", it)) }
        p("audio-params/channel-count")?.let { add(NerdLine("Sound", "Channels", it)) }
        p("audio-params/samplerate")?.toIntOrNull()?.let { add(NerdLine("Sound", "Sample rate", "${it / 1000.0} kHz")) }
        mbps(p("audio-bitrate"))?.let { add(NerdLine("Sound", "Bitrate", it)) }
        add(NerdLine("Playback", "Video decoder", p("hwdec-current")?.takeIf { it != "no" }?.let { tr("Graphics card") + " ($it)" } ?: tr("Processor (software)")))
        add(NerdLine("Playback", "Dropped frames", ((p("frame-drop-count")?.toIntOrNull() ?: 0) + (p("decoder-frame-drop-count")?.toIntOrNull() ?: 0)).toString()))
        p("estimated-vf-fps")?.toDoubleOrNull()?.let { add(NerdLine("Playback", "Shown frame rate", String.format(java.util.Locale.ROOT, "%.1f fps", it))) }
        p("cache-speed")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { add(NerdLine("Network", "Arriving", String.format(java.util.Locale.ROOT, "%.1f Mb/s", it * 8 / 1e6))) }
        p("demuxer-cache-duration")?.toDoubleOrNull()?.let { add(NerdLine("Network", "Buffered ahead", "${it.toInt()} s")) }
    }

    companion object {
        /** A new engine, or null when libmpv isn't available. */
        fun create(): MpvEngine? = create(null)

        /**
         * What every libmpv in Hew7 TV is set up with (the player and each recording), before anything else.
         * Nothing from outside the app: no config files, scripts, youtube-dl, input handling or console.
         * Only the address given and what it refers to, all through the relay: HLS opens its segments as
         * further addresses, which the relay serves only if it handed them out (from playlists it rewrote).
         * FFmpeg inside mpv knows nothing but http, tcp and crypto, so nothing can go around the relay.
         */
        internal fun lockDown(opt: (String, String) -> Int) {
            opt("config", "no")
            opt("load-scripts", "no")
            opt("ytdl", "no")
            opt("input-default-bindings", "no")
            opt("input-vo-keyboard", "no")
            opt("input-cursor", "no")
            opt("input-media-keys", "no")
            opt("terminal", "no")
            opt("access-references", "yes")
            opt("load-unsafe-playlists", "no")
            opt("sub-auto", "no")
            opt("audio-file-auto", "no")
            opt("cover-art-auto", "no")
            opt("stream-lavf-o", "protocol_whitelist=[http,tcp,crypto]")
            opt("demuxer-lavf-o", "protocol_whitelist=[http,tcp,crypto]")
        }

        /** [logFile]: for the automated playback checks only; the app itself never logs. */
        internal fun create(logFile: String?): MpvEngine? {
            val lib = Mpv.lib ?: return null
            val ctx = lib.mpv_create() ?: return null
            val video = VideoWindow()
            fun opt(name: String, value: String) = lib.mpv_set_option_string(ctx, name, value)
            lockDown(::opt)
            if (logFile == null) opt("msg-level", "all=no") else { opt("log-file", logFile); opt("msg-level", "all=v") }
            // Picture and sound: graphics-card decoding and drawing, timed to the display.
            opt("wid", video.handle.toString())
            opt("vo", "gpu-next")
            opt("gpu-api", "d3d11")
            opt("hwdec", "auto-safe")
            // mpv's standard scaling: sharp at full resolution, and light enough for a laptop's built-in
            // graphics with 4K streams (the "high-quality" profile and frame blending made frames late on
            // those, freezing the picture every second or so). Video follows the sound clock, which suits
            // live streams' uneven timing best.
            opt("video-sync", "audio")
            opt("interpolation", "no")
            opt("keep-open", "no")
            opt("idle", "yes")
            opt("cache", "yes")
            // Live pause and rewind: up to 1 GB of the stream (about 30 minutes of HD) kept on disk, in the
            // app's own folder, ahead of and behind what's showing; libmpv deletes it when the player closes.
            liveCacheDir()?.let { dir ->
                opt("cache-on-disk", "yes")
                opt("demuxer-cache-dir", dir)
                opt("demuxer-max-bytes", "1024MiB")
                opt("demuxer-max-back-bytes", "1024MiB")
            } ?: opt("demuxer-max-bytes", "150MiB")
            opt("force-seekable", "yes")
            // Text subtitles are drawn by the app (the TV's look); libmpv draws only picture subtitles.
            opt("sub-visibility", "no")
            opt("sid", "no")
            if (lib.mpv_initialize(ctx) < 0) {
                lib.mpv_terminate_destroy(ctx)
                video.dispose()
                return null
            }
            return MpvEngine(lib, ctx, video)
        }
    }
}

class MpvFailure(val code: Int) : Exception("playback failed ($code)")

/** The window mpv draws into: borderless, black, never focused, kept exactly behind Hew7 TV's window. */
internal class VideoWindow {
    private val window = Window(null).apply {
        background = Color.BLACK
        focusableWindowState = false
        isAutoRequestFocus = false
        type = Window.Type.UTILITY // no taskbar button
        addNotify() // creates the native window, so mpv has a handle before it's shown
    }
    val handle: Long = Native.getComponentID(window)

    private var over: Window? = null
    /** Where in [over] the picture goes (multi-view), or null for the whole window. */
    @Volatile private var area: java.awt.Rectangle? = null
    private val listener = object : ComponentAdapter() {
        override fun componentMoved(e: ComponentEvent) = place()
        override fun componentResized(e: ComponentEvent) = place()
    }
    private val activation = object : java.awt.event.WindowAdapter() {
        override fun windowActivated(e: java.awt.event.WindowEvent) = place()
        override fun windowDeiconified(e: java.awt.event.WindowEvent) = place()
    }

    fun follow(target: Window?) {
        over?.removeComponentListener(listener)
        over?.removeWindowListener(activation)
        over = target
        if (target == null) {
            window.isVisible = false
            return
        }
        target.addComponentListener(listener)
        target.addWindowListener(activation)
        window.isVisible = true
        place()
    }

    /** Moves the picture to [newArea] of the window it follows. */
    fun place(newArea: java.awt.Rectangle?) {
        area = newArea
        javax.swing.SwingUtilities.invokeLater { place() }
    }

    private fun place() {
        val o = over ?: return
        val a = area
        window.bounds = if (a == null) o.bounds else java.awt.Rectangle(o.x + a.x, o.y + a.y, a.width.coerceAtLeast(1), a.height.coerceAtLeast(1))
        // Directly behind Hew7 TV's window, without taking focus.
        User32.INSTANCE.SetWindowPos(
            WinDef.HWND(Pointer.createConstant(handle)), WinDef.HWND(Native.getComponentPointer(o)),
            0, 0, 0, 0, WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_NOACTIVATE,
        )
    }

    fun dispose() = window.dispose()
}

/** Subtitle formats that are pictures, not text: libmpv draws these itself. */
private val PICTURE_SUBTITLE_CODECS = setOf("hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "xsub", "dvb_teletext")

/** How close to the end of what's received counts as live (a little room, so playback doesn't stall). */
private const val LIVE_EDGE_S = 3.0

/**
 * Where live TV's rewind buffer goes: a "cache" folder in the app's own data folder (only this
 * Windows user can read it). Null when it can't be made; live TV then keeps a small buffer in memory.
 */
private fun liveCacheDir(): String? = runCatching {
    val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: return null
    java.nio.file.Paths.get(base, "Hew7 Studio", if (BuildInfo.DEBUG) "Hew7 TV (dev)" else "Hew7 TV", "cache")
        .also { java.nio.file.Files.createDirectories(it) }.toString()
}.getOrNull()
