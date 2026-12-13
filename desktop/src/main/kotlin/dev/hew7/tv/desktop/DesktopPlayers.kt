package dev.hew7.tv.desktop

import dev.hew7.tv.live.RadioNowPlaying
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.player.Reconnects
import dev.hew7.tv.player.SubtitlePadding
import dev.hew7.tv.player.SubtitleCue
import dev.hew7.tv.player.SubtitleSize
import dev.hew7.tv.player.PlayerTouchOverlay
import dev.hew7.tv.player.rememberPlayerTouch
import dev.hew7.tv.player.playerGestures
import dev.hew7.tv.player.SeekActions
import dev.hew7.tv.player.SeekFlash
import dev.hew7.tv.player.SeekFlashBar
import dev.hew7.tv.player.EpisodeAssist
import dev.hew7.tv.player.EpisodePill
import dev.hew7.tv.player.PlayerGestureActions
import androidx.compose.foundation.Image
import dev.hew7.tv.ui.Pointer
import dev.hew7.tv.ui.Icons
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.data.GuideEntry
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.Network
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.WatchProgress
import dev.hew7.tv.live.Logo
import dev.hew7.tv.player.Badges
import dev.hew7.tv.player.ControlButton
import dev.hew7.tv.player.ControlRow
import dev.hew7.tv.player.SeekLine
import dev.hew7.tv.player.osdHideMs
import dev.hew7.tv.player.LivePill
import dev.hew7.tv.record.Recordings
import dev.hew7.tv.player.OsdCard
import dev.hew7.tv.player.OsdClock
import dev.hew7.tv.player.OsdKeys
import dev.hew7.tv.player.OsdProgress
import dev.hew7.tv.player.OsdVisibility
import dev.hew7.tv.player.PictureShape
import dev.hew7.tv.player.PlayItem
import dev.hew7.tv.player.PlayProblem
import dev.hew7.tv.player.ProblemPanel
import dev.hew7.tv.player.StreamQuality
import dev.hew7.tv.player.clock
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.Device
import dev.hew7.tv.ui.GuideFormat
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.vod.Poster
import kotlinx.coroutines.delay
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.atomic.AtomicReference

/*
 * The Windows players, laid out like the TV's. Keys: arrows as on the remote, Enter for OK, Space to
 * pause, G for the guide, digits for a channel number, Esc for Back.
 */

/**
 * One player screen's relay and engine, rebuilt when the provider's rules change. The guarded client
 * checks every request against the host of the stream being played ([origin]), as on the TV.
 */
internal class Playback(repo: ProviderRepository) {
    private val origin = AtomicReference<String?>(null)
    val relay = StreamRelay(Network.guarded(repo.mediaPolicy()) { origin.get() })
    // libmpv when it's there (smooth, graphics-card decoding); otherwise the FFmpeg player.
    val engine: PlaybackEngine = MpvEngine.create() ?: VideoEngine()

    /** Starts [url] from [startMs]; false if it isn't an address the relay can carry. */
    fun start(url: String, host: String, startMs: Long): Boolean {
        val parsed = StreamRelay.parse(url) ?: return false
        origin.set(host)
        engine.play(relay.address(parsed), startMs)
        return true
    }

    /** Starts a recording on this PC from [startMs]; false if it isn't one of Hew7 TV's recordings. */
    fun startRecording(id: String, startMs: Long): Boolean {
        val file = dev.hew7.tv.record.FileRecorder.fileOf(id) ?: return false
        engine.play(relay.fileAddress(file), startMs)
        return true
    }

    /** What went wrong, in the words the problem panels use. */
    fun problemOf(error: Throwable): PlayProblem {
        val blocked = relay.blocked
        val message = error.message.orEmpty()
        return when {
            blocked?.error == ProviderError.NOT_ENCRYPTED -> PlayProblem.NOT_ENCRYPTED
            blocked?.error == ProviderError.INVALID_ADDRESS -> PlayProblem.BAD_ADDRESS
            blocked != null -> PlayProblem.BLOCKED
            // The stream arrived but FFmpeg couldn't read it.
            "find_stream_info" in message || message.contains("codec", ignoreCase = true) -> PlayProblem.UNSUPPORTED
            // libmpv: -17 unknown format, -16 nothing playable in it.
            error is MpvFailure && (error.code == -17 || error.code == -16) -> PlayProblem.UNSUPPORTED
            else -> PlayProblem.UNAVAILABLE
        }
    }

    fun close() {
        engine.close()
        relay.close()
    }
}

@Composable
private fun rememberPlayback(repo: ProviderRepository, policyVersion: Int): Playback {
    val playback = remember(policyVersion) { Playback(repo) }
    DisposableEffect(playback) { onDispose { playback.close() } }
    return playback
}

/** Keeps Windows from sleeping or turning the screen off while something plays. */
@Composable
internal fun KeepAwake() {
    DisposableEffect(Unit) {
        stayAwake(true)
        onDispose { stayAwake(false) }
    }
}

/** Keeps Windows and the screen awake (true), or lets them sleep again (false); called on the UI thread. */
internal fun stayAwake(on: Boolean) {
    val state = if (on) WinBase.ES_CONTINUOUS or WinBase.ES_DISPLAY_REQUIRED or WinBase.ES_SYSTEM_REQUIRED else WinBase.ES_CONTINUOUS
    runCatching { Kernel32.INSTANCE.SetThreadExecutionState(state) }
}

/** The pictures, shown as they fall due, in the chosen shape. */
@Composable
private fun VideoSurface(engine: PlaybackEngine, shape: PictureShape) {
    if (engine is MpvEngine) return MpvVideo(engine, shape)
    if (engine !is VideoEngine) return
    FfmpegVideo(engine, shape)
}

/** libmpv draws in its own window behind this one; here the picture shape is passed on and the window placed. */
@Composable
private fun MpvVideo(engine: MpvEngine, shape: PictureShape) {
    val window = PlayerWindow.window
    DisposableEffect(engine, window) {
        engine.attach(window)
        onDispose {
            PlayerWindow.videoBehind = false
            engine.attach(null)
        }
    }
    LaunchedEffect(engine, shape) { engine.shape(shape) }
    // See-through only while mpv's picture is actually there behind the window.
    LaunchedEffect(engine.showingPicture) { PlayerWindow.videoBehind = engine.showingPicture }
}

@Composable
private fun FfmpegVideo(engine: VideoEngine, shape: PictureShape) {
    var shown by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(engine, engine.stream) {
        shown = null
        // The last few pictures stay alive until the screen can no longer be drawing them; when the
        // stream changes, those few are left to the garbage collector rather than freed under the screen.
        val recent = ArrayDeque<Pair<Bitmap, VideoFrame>>()
        while (true) {
            withFrameNanos { }
            val f = engine.takeFrame() ?: continue
            val bitmap = Bitmap()
            bitmap.installPixels(ImageInfo(f.width, f.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), f.pixels, f.width * 4)
            bitmap.setImmutable()
            shown = bitmap.asComposeImageBitmap()
            recent.addLast(bitmap to f)
            while (recent.size > 3) recent.removeFirst().let { (b, fr) -> b.close(); engine.recycle(fr) }
        }
    }
    val image = shown ?: return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (shape) {
            PictureShape.FIT -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            PictureShape.FILL -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            PictureShape.STRETCH -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            PictureShape.WIDE -> Image(image, null, Modifier.aspectRatio(16f / 9f), contentScale = ContentScale.FillBounds)
            PictureShape.STANDARD -> Image(image, null, Modifier.aspectRatio(4f / 3f), contentScale = ContentScale.FillBounds)
        }
    }
}


@Composable
fun DesktopLivePlayer(repo: ProviderRepository, channels: List<LiveChannel>, start: Int, images: ImageLoader, onGuide: (Int) -> Unit, onExit: (Int) -> Unit) {
    var index by remember { mutableIntStateOf(start.coerceIn(channels.indices)) }
    var showInfo by remember { mutableStateOf(true) }
    var lastInput by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var problem by remember { mutableStateOf<PlayProblem?>(null) }
    var numberEntry by remember { mutableStateOf("") }
    var policyVersion by remember { mutableIntStateOf(0) }
    var liveExtension by remember { mutableStateOf("ts") }
    var customRecord by remember { mutableStateOf(false) }
    // Multi-view replaces this player (and its stream) until a channel is picked to watch full screen.
    var multiView by remember { mutableStateOf(false) }
    if (multiView) {
        DesktopMultiView(repo, channels, index, images, repo.streamLimit) { picked -> index = picked; multiView = false }
        return
    }
    var serverTries by remember { mutableIntStateOf(0) }
    // A YouTube channel: mpv doesn't fetch from YouTube (on purpose), so it opens in the browser instead.
    var youTube by remember(index) { mutableStateOf<dev.hew7.tv.core.net.YouTubeTarget?>(null) }
    // A channel the server stops sending is reopened (see Reconnects).
    val reconnects = remember { Reconnects() }
    LaunchedEffect(index) { reconnects.newChannel() }
    var reload by remember { mutableIntStateOf(0) }
    fun reconnect(): Boolean {
        if (!reconnects.allow()) return false
        reload++
        return true
    }
    val focus = remember { FocusRequester() }
    val shapeKey = "c:" + channels.getOrNull(index)?.id
    var shape by remember(shapeKey) { mutableStateOf(PictureShape.of(repo.settings.pictureShape(shapeKey))) }
    val playback = rememberPlayback(repo, policyVersion)
    val engine = playback.engine
    KeepAwake()
    // The languages last picked (here or on the TV), tried first, before the stream loads.
    LaunchedEffect(engine) { engine.preferLanguages(repo.settings.audioLanguage, repo.settings.subtitleLanguage) }

    LaunchedEffect(playback, index, liveExtension, reload) {
        val channel = channels[index]
        problem = null
        val url = repo.streamAddress(channel.locator, liveExtension)
        if (url != null && dev.hew7.tv.core.net.YouTubeLink.isYouTube(url.host)) {
            repo.youTubeTarget(url)?.let {
                engine.stop()
                youTube = it
                return@LaunchedEffect
            }
        }
        if (url == null || !playback.start(url.full(), url.host, 0)) {
            problem = if (url == null) PlayProblem.UNAVAILABLE else PlayProblem.BAD_ADDRESS
            return@LaunchedEffect
        }
        repo.addRecentChannel(channel)
    }

    // A failure moves on as on the TV: HLS for Xtream, then a package's next server, then a message.
    LaunchedEffect(engine.failed, engine.ended) {
        val error = engine.failed ?: if (engine.ended) IllegalStateException("ended") else return@LaunchedEffect
        val p = playback.problemOf(error)
        if (p == PlayProblem.UNAVAILABLE && reconnect()) return@LaunchedEffect
        // A link that never played may lead to YouTube by a redirect (as on the TV): offered in the browser then.
        if (!reconnects.played) channels.getOrNull(index)?.let { repo.streamAddress(it.locator, liveExtension) }?.let { repo.youTubeTarget(it) }?.let {
            engine.stop()
            youTube = it
            return@LaunchedEffect
        }
        val isXtream = channels.getOrNull(index)?.locator is StreamLocator.Xtream
        problem = when {
            // Once a channel has played, the stream type and the server are right: neither changes.
            p == PlayProblem.UNAVAILABLE && !reconnects.played && isXtream && liveExtension == "ts" -> { liveExtension = "m3u8"; null }
            // Not once it has played: a backup server may number channels differently (the wrong channel showed).
            p == PlayProblem.UNAVAILABLE && !reconnects.played && repo.nextServer(serverTries) -> { serverTries++; liveExtension = "ts"; policyVersion++; null }
            else -> p
        }
    }
    LaunchedEffect(engine.buffering, engine.playing) {
        if (engine.buffering) return@LaunchedEffect
        serverTries = 0
        if (engine.playing) reconnects.playing()
    }

    var guide by remember { mutableStateOf<List<GuideEntry>>(emptyList()) }
    LaunchedEffect(index) {
        guide = emptyList()
        val channel = channels.getOrNull(index) ?: return@LaunchedEffect
        while (true) {
            guide = repo.nowAndNext(channel)
            delay(60_000)
        }
    }
    LaunchedEffect(engine.buffering, index, liveExtension, reload) {
        if (!engine.buffering) return@LaunchedEffect
        // A channel that was playing and stalls is reopened sooner than a new one is given up on.
        delay(if (reconnects.played) 10_000 else 20_000)
        if (engine.buffering && problem == null && !reconnect()) problem = PlayProblem.UNAVAILABLE
    }
    LaunchedEffect(lastInput, showInfo) {
        if (!showInfo) return@LaunchedEffect
        val hide = osdHideMs()
        delay(hide)
        if (System.currentTimeMillis() - lastInput >= hide - 100) showInfo = false
    }
    LaunchedEffect(numberEntry) {
        if (numberEntry.isEmpty()) return@LaunchedEffect
        delay(1200)
        val wanted = numberEntry.toIntOrNull()
        numberEntry = ""
        val target = channels.indexOfFirst { it.number == wanted }
        if (target >= 0) {
            liveExtension = "ts"
            index = target
            showInfo = true
        }
    }

    BackHandler { onExit(index) }
    // Timing and the sleep timer (which closes the player, as Back would).
    val tuning = rememberTuning(engine, vod = false, SubtitleSize.of(repo.settings.subtitleSize), { repo.settings.subtitleSize = it.name }) { onExit(index) }
    tuning.saveAudio = { repo.settings.audioLanguage = it }
    tuning.saveSubtitles = { repo.settings.subtitleLanguage = it }
    val touch = rememberPlayerTouch()
    var menuOpen by remember { mutableStateOf(false) }
    PlayerFullScreen()

    fun zap(step: Int) {
        if (channels.isEmpty()) return
        liveExtension = "ts"
        index = (index + step + channels.size) % channels.size
        showInfo = true
    }

    val liveOsd = showInfo || problem != null || menuOpen
    Box(
        Modifier.fillMaxSize().background(if (engine is MpvEngine && engine.showingPicture && problem == null) VideoHole else Color.Black)
            .pointerHoverIcon(if (liveOsd) PointerIcon.Default else HiddenPointer)
            .playerGestures(
                touch,
                PlayerGestureActions(
                    onTap = { lastInput = System.currentTimeMillis(); if (menuOpen) menuOpen = false else showInfo = !showInfo },
                    onPlayPause = { engine.setPaused(engine.playing); showInfo = true },
                    onStep = { zap(it) },
                    onOptions = { if (problem == null) menuOpen = true },
                    onBack = { onExit(index) },
                ),
                onWake = { lastInput = System.currentTimeMillis(); showInfo = true },
                onInput = { lastInput = System.currentTimeMillis() },
            )
            .focusRequester(focus).focusable().onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || problem != null || menuOpen || customRecord) return@onKeyEvent false
            lastInput = System.currentTimeMillis()
            val ch = e.utf16CodePoint.toChar()
            when {
                e.key == Key.G || e.key == Key.Guide -> { onGuide(index); true }
                ch in '0'..'9' -> { numberEntry = (numberEntry + ch).take(5); true }
                e.key == Key.DirectionLeft || e.key == Key.PageDown -> { zap(-1); true }
                e.key == Key.DirectionRight || e.key == Key.PageUp -> { zap(1); true }
                e.key == Key.DirectionUp -> { showInfo = !showInfo; true }
                e.key == Key.DirectionDown -> { menuOpen = true; true }
                e.key == Key.Enter || e.key == Key.NumPadEnter -> { showInfo = true; true }
                e.key == Key.Spacebar || e.key == Key.K -> { engine.setPaused(engine.playing); showInfo = true; true }
                // Live pause and rewind: J back 10 s, L forward 10 s, Home back to live.
                e.key == Key.J || e.key == Key.MediaRewind -> { engine.seekLive(-10_000); showInfo = true; true }
                e.key == Key.L || e.key == Key.MediaFastForward -> { engine.seekLive(10_000); showInfo = true; true }
                e.key == Key.MoveHome -> { engine.goLive(); showInfo = true; true }
                else -> false
            }
        },
    ) {
        VideoSurface(engine, shape)
        val channel = channels.getOrNull(index)
        if (engine.buffering && problem == null && !engine.soundOnly) dev.hew7.tv.ui.LoadingGear(Modifier.align(Alignment.Center), size = 72.dp, color = androidx.compose.ui.graphics.Color(0xFFB79CFF))
        val visible = channel != null && showInfo && problem == null
        // Sound only (a radio station): its record, name and song instead of a black screen.
        if (channel != null && engine.soundOnly) {
            RadioNowPlaying(channel, images, engine.songTitle, guide, barUp = visible && !menuOpen, paused = !engine.playing && !engine.buffering)
        }
        OsdVisibility(visible || (menuOpen && problem == null), Alignment.TopStart) {
            if (Pointer.active) ControlRow(onBack = { onExit(index) }) {
                ControlButton(Icons.previous, { zap(-1) })
                ControlButton(Icons.rewind, { engine.seekLive(-10_000) })
                ControlButton(if (engine.playing) Icons.pause else Icons.play, { engine.setPaused(engine.playing) })
                ControlButton(Icons.forward, { engine.seekLive(10_000) })
                ControlButton(Icons.next, { zap(1) })
                ControlButton(Icons.settings, { menuOpen = true })
                ControlButton(Icons.lock, { touch.lock(); showInfo = false })
            } else LivePill(Modifier, engine.behindLiveMs, engine::goLive)
        }
        // With the buttons at the top left, LIVE moves to the top middle.
        if (Pointer.active) OsdVisibility(visible, Alignment.TopCenter) { LivePill(Modifier.padding(end = 32.dp), engine.behindLiveMs, engine::goLive) }
        OsdVisibility(visible, Alignment.TopEnd) { OsdClock() }
        OsdVisibility(visible && !menuOpen, Alignment.BottomCenter) {
            if (channel != null) LiveInfo(channel, guide, engine.quality, !engine.playing, shape, images, Recordings.recordingOf(channel.id) != null)
        }
        if (numberEntry.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(32.dp).background(Color(0xCC0A0E18), RoundedCornerShape(18.dp)).padding(horizontal = 22.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Text(tr("Channel"), color = Color(0xFFB9B9BE), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(numberEntry, color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
            }
        }
        // Text subtitles, drawn exactly as on the TV and phone (libmpv draws only picture subtitles).
        engine.subtitleText?.let { line -> SubtitleCue(line, tuning.subtitleSize, Modifier.align(Alignment.BottomCenter).then(SubtitlePadding)) }
        PlayerTouchOverlay(touch)
        if (menuOpen && problem == null) PlayerOptions(engine, shape, onShape = {
            shape = it
            repo.settings.setPictureShape(shapeKey, it.takeIf { s -> s != PictureShape.FIT }?.name)
        }, tuning = tuning, vod = false, onClose = { menuOpen = false }, record = channel?.let { recordChoices(it) { menuOpen = false; customRecord = true } },
            // Only when the provider's plan allows more than one stream at once (or doesn't say).
            onMultiView = if (Mpv.lib != null && channels.size > 1 && (repo.streamLimit ?: 2) >= 2) ({ menuOpen = false; multiView = true }) else null)
        // The Record panel: from now, until the programme ends (or an hour), with quick end times.
        if (customRecord && channel != null) {
            val nowSec = System.currentTimeMillis() / 1000
            val on = guide.firstOrNull()?.takeIf { it.start <= nowSec && it.stop > nowSec }
            val quick = buildList {
                if (on != null) add(dev.hew7.tv.record.QuickEnd(tr("End of Programme"), on.stop + dev.hew7.tv.record.RECORD_LATE_S))
                add(dev.hew7.tv.record.QuickEnd(tr("30 min"), nowSec + 30 * 60))
                add(dev.hew7.tv.record.QuickEnd(tr("1 hour"), nowSec + 60 * 60))
                add(dev.hew7.tv.record.QuickEnd(tr("2 hours"), nowSec + 2 * 60 * 60))
            }
            dev.hew7.tv.record.RecordPanel(channel, on?.title ?: channel.name, nowSec + dev.hew7.tv.record.RECORD_EARLY_S, on?.stop ?: (nowSec + 3600),
                Recordings.recordingOf(channel.id), quick, oneStream = repo.streamLimit == 1) { customRecord = false }
        }
        when (problem) {
            PlayProblem.NOT_ENCRYPTED -> ProblemPanel(
                title = tr("This channel isn't encrypted"),
                body = tr("Its video comes over plain http, so what you watch (and, with some providers, your login) ") +
                    tr("could be seen by others on the network. Allow it only if your provider offers nothing else."),
                primary = tr("Go Back") to { onExit(index) },
                secondary = tr("Allow unencrypted video for this provider") to { repo.allowInsecureMedia(); policyVersion++ },
            )
            PlayProblem.BLOCKED -> ProblemPanel(
                title = tr("This channel was blocked"),
                body = tr("It tried to send this PC to an address on your home network, which an internet provider never needs to do."),
                primary = tr("Go Back") to { onExit(index) },
                secondary = tr("Next Channel") to { zap(1) },
            )
            PlayProblem.BAD_ADDRESS -> ProblemPanel(
                title = tr("This channel uses an address Hew7 TV doesn't accept"),
                body = tr("Its video address is unusual or malformed (for example not http or https), so Hew7 TV didn't open it."),
                primary = tr("Next Channel") to { zap(1) },
                secondary = tr("Go Back") to { onExit(index) },
            )
            PlayProblem.UNAVAILABLE -> ProblemPanel(
                title = tr("This channel isn't available right now"),
                body = tr("The provider didn't send a playable stream. It may be off air or temporarily down."),
                primary = tr("Next Channel") to { zap(1) },
                secondary = tr("Go Back") to { onExit(index) },
            )
            PlayProblem.UNSUPPORTED -> ProblemPanel(
                title = tr("Hew7 TV can't play this channel's format"),
                body = tr("The channel is on air, but it's encoded in a format the player doesn't support."),
                primary = tr("Next Channel") to { zap(1) },
                secondary = tr("Go Back") to { onExit(index) },
            )
            null -> youTube?.let { target ->
                var noBrowser by remember(target) { mutableStateOf(false) }
                ProblemPanel(
                    title = tr("This is a YouTube channel"),
                    body = tr("On a PC, YouTube channels open in your web browser."),
                    // Only an address built here from the video or channel id (YouTubeLink), never the provider's.
                    primary = tr("Watch on YouTube") to {
                        noBrowser = runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(dev.hew7.tv.core.net.YouTubeLink.watchUrl(target))); true }.getOrDefault(false)
                    },
                    secondary = tr("Next Channel") to { zap(1) },
                    detail = if (noBrowser) tr("There's no YouTube app or browser on this {} to open it with.", Device.noun) else null,
                )
            }
        }
    }
    LaunchedEffect(problem, menuOpen, customRecord) { if (problem == null && !menuOpen && !customRecord) runCatching { focus.requestFocus() } }
}

/**
 * The live player's Record choices: until the programme on now ends, or for a while; or, while this
 * channel records, stopping it. Null when this PC can't record.
 */
private fun recordChoices(channel: LiveChannel, onOpen: () -> Unit): RecordChoices? {
    if (Recordings.offered == null) return null
    val running = Recordings.recordingOf(channel.id)
    return RecordChoices(if (running != null) "● " + tr("Until {}", GuideFormat.time(running.stop)) else tr("Off"), onOpen)
}

@Composable
private fun LiveInfo(channel: LiveChannel, guide: List<GuideEntry>, quality: StreamQuality, paused: Boolean, shape: PictureShape, images: ImageLoader, recording: Boolean) {
    dev.hew7.tv.player.LiveInfoCard(channel, guide, quality, recording, images) {
        OsdKeys(paused, "◀ ▶" to "Change Channel", "0–9" to "Number", "▼" to "Options", "G" to "Guide", "Esc" to "Channel List")
    }
}

@Composable
fun DesktopVodPlayer(repo: ProviderRepository, items: List<PlayItem>, start: Int, startPositionMs: Long, images: ImageLoader, onExit: () -> Unit) {
    var index by remember { mutableIntStateOf(start.coerceIn(items.indices)) }
    var resumeAt by remember { mutableLongStateOf(startPositionMs) }
    var showBar by remember { mutableStateOf(true) }
    var lastInput by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var position by remember { mutableLongStateOf(0L) }
    var problem by remember { mutableStateOf<PlayProblem?>(null) }
    var policyVersion by remember { mutableIntStateOf(0) }
    var serverTries by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val item = items[index]
    // Skip Intro and Next Episode (episodes only).
    val assist = remember(index) { EpisodeAssist(repo.settings, item, index < items.size - 1) }
    val shapeKey = if (item.kind == ContentKind.SERIES) "s:${item.itemId}" else item.key
    var shape by remember(shapeKey) { mutableStateOf(PictureShape.of(repo.settings.pictureShape(shapeKey))) }
    val playback = rememberPlayback(repo, policyVersion)
    val engine = playback.engine
    KeepAwake()
    // The languages last picked (here or on the TV), tried first, before the stream loads.
    LaunchedEffect(engine) { engine.preferLanguages(repo.settings.audioLanguage, repo.settings.subtitleLanguage) }

    fun record() {
        val now = items[index]
        val pos = engine.positionMs
        // Recordings aren't kept in Continue Watching (they're on this PC only, and may be deleted).
        if (pos <= 0 || engine.buffering || now.locator is StreamLocator.Recorded) return
        repo.recordProgress(WatchProgress(now.key, now.kind, now.itemId, now.episodeId, now.title, now.image, pos, engine.durationMs, System.currentTimeMillis()))
    }
    DisposableEffect(engine) { onDispose { record() } }

    // Smart Auto: this title's versions best first (empty when it has one) and the one playing.
    var versions by remember(index) { mutableStateOf<List<dev.hew7.tv.core.provider.TitleVersion>>(emptyList()) }
    var versionAt by remember(index) { mutableIntStateOf(0) }
    var versionPicked by remember(index) { mutableStateOf(false) }

    /** The version playing failed or never started: the next best, from the same spot, remembered for next time. */
    fun nextVersion(): Boolean {
        if (versionAt >= versions.lastIndex || versionPicked) return false
        repo.noteVersion(versions[versionAt], -1)
        resumeAt = position.coerceAtLeast(resumeAt)
        versionAt++
        return true
    }

    LaunchedEffect(playback, index, versionAt) {
        problem = null
        position = 0
        val recorded = item.locator as? StreamLocator.Recorded
        if (recorded != null) {
            if (!playback.startRecording(recorded.id, resumeAt.coerceAtLeast(0))) problem = PlayProblem.UNAVAILABLE
            return@LaunchedEffect
        }
        // A title with several versions (a portal's files): the best one for this screen and connection first.
        if (versions.isEmpty() && versionAt == 0) {
            val found = repo.versions(item.locator)
            if (found.size > 1) versions = repo.orderVersions(found, pcAbility())
        }
        val url = versions.getOrNull(versionAt)?.let { repo.versionAddress(it) } ?: repo.streamAddress(item.locator, "ts")
        if (url == null || !playback.start(url.full(), url.host, resumeAt.coerceAtLeast(0))) {
            if (!nextVersion()) problem = if (url == null) PlayProblem.UNAVAILABLE else PlayProblem.BAD_ADDRESS
        }
    }

    LaunchedEffect(engine.ended) {
        if (!engine.ended) return@LaunchedEffect
        record()
        if (index < items.size - 1) { resumeAt = 0; index++; showBar = true } else onExit()
    }
    LaunchedEffect(engine.failed) {
        val error = engine.failed ?: return@LaunchedEffect
        val p = playback.problemOf(error)
        if (nextVersion()) return@LaunchedEffect
        if (p == PlayProblem.UNAVAILABLE && repo.nextServer(serverTries)) {
            serverTries++
            resumeAt = position
            policyVersion++
        } else problem = p
    }

    // Position for the bar, and a resume point every 15 seconds.
    LaunchedEffect(engine) {
        var ticks = 0
        while (true) {
            delay(500)
            if (!engine.buffering) position = engine.positionMs
            assist.tick(position, System.currentTimeMillis())
            if (++ticks % 30 == 0 && engine.playing) record()
        }
    }
    LaunchedEffect(engine.buffering, index, versionAt) {
        if (!engine.buffering) return@LaunchedEffect
        // Smart Auto: a version that doesn't start soon gives way to the next best.
        if (versions.size > 1) {
            delay(12_000)
            if (engine.buffering && problem == null && position == 0L && nextVersion()) return@LaunchedEffect
            delay(18_000)
        } else delay(30_000)
        if (engine.buffering && problem == null) problem = PlayProblem.UNAVAILABLE
    }
    LaunchedEffect(lastInput, showBar, engine.playing) {
        if (!showBar || !engine.playing) return@LaunchedEffect
        val hide = osdHideMs()
        delay(hide)
        if (System.currentTimeMillis() - lastInput >= hide - 100) showBar = false
    }

    BackHandler { onExit() }
    // Speed, timing and the sleep timer (which closes the player, as Back would).
    val tuning = rememberTuning(engine, vod = true, SubtitleSize.of(repo.settings.subtitleSize), { repo.settings.subtitleSize = it.name }) { onExit() }
    tuning.saveAudio = { repo.settings.audioLanguage = it }
    tuning.saveSubtitles = { repo.settings.subtitleLanguage = it }
    val touch = rememberPlayerTouch()
    var menuOpen by remember { mutableStateOf(false) }
    PlayerFullScreen()

    // A direct skip shows only the slim seek bar, not the whole info card (unless that's already up).
    val flash = remember { SeekFlash() }

    val offer = assist.offer(position, engine.durationMs)
    fun takeOffer() {
        when (assist.offer(position, engine.durationMs)) {
            EpisodeAssist.Offer.SKIP_INTRO -> assist.introEndMs?.let { engine.seekTo(it); position = it }
            EpisodeAssist.Offer.NEXT -> { record(); resumeAt = 0; index++; showBar = true }
            null -> Unit
        }
    }

    fun seekBy(ms: Long) {
        val duration = engine.durationMs
        val target = (position + ms).coerceIn(0, if (duration > 0) duration - 1000 else Long.MAX_VALUE)
        assist.jumped(position, target, System.currentTimeMillis())
        engine.seekTo(target)
        position = target
        if (!showBar) flash.jumped(ms)
    }

    val vodOsd = showBar || !engine.playing || problem != null || menuOpen
    Box(
        Modifier.fillMaxSize().background(if (engine is MpvEngine && engine.showingPicture && problem == null) VideoHole else Color.Black)
            .pointerHoverIcon(if (vodOsd) PointerIcon.Default else HiddenPointer)
            .playerGestures(
                touch,
                PlayerGestureActions(
                    onTap = { lastInput = System.currentTimeMillis(); if (menuOpen) menuOpen = false else showBar = !showBar },
                    onPlayPause = {
                        engine.setPaused(engine.playing)
                        if (!engine.playing) record()
                        showBar = true
                    },
                    onStep = { seekBy(it * 10_000L) },
                    onOptions = { if (problem == null) menuOpen = true },
                    onBack = onExit,
                    seek = SeekActions(
                        position = { position },
                        duration = { engine.durationMs },
                        seekTo = { target ->
                            val jump = target - position
                            engine.seekTo(target)
                            position = target
                            if (!showBar) flash.jumped(jump)
                        },
                        preview = { jump, at -> if (!showBar) flash.preview(jump, at) },
                    ),
                ),
                onWake = { lastInput = System.currentTimeMillis(); showBar = true },
                onInput = { lastInput = System.currentTimeMillis() },
            )
            .focusRequester(focus).focusable().onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || problem != null || menuOpen) return@onKeyEvent false
            lastInput = System.currentTimeMillis()
            when (e.key) {
                Key.DirectionLeft, Key.MediaRewind -> { seekBy(-10_000); true }
                Key.DirectionRight, Key.MediaFastForward -> { seekBy(30_000); true }
                Key.DirectionUp -> { showBar = !showBar; true }
                Key.DirectionDown -> { menuOpen = true; true }
                // With the bar hidden, Enter presses Skip Intro / Next Episode when it shows.
                Key.Enter, Key.NumPadEnter -> if (!showBar && engine.playing && offer != null) { takeOffer(); true } else {
                    engine.setPaused(engine.playing)
                    if (!engine.playing) record()
                    showBar = true
                    true
                }
                Key.Spacebar, Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> {
                    engine.setPaused(engine.playing)
                    if (!engine.playing) record()
                    showBar = true
                    true
                }
                else -> false
            }
        },
    ) {
        VideoSurface(engine, shape)
        if (engine.buffering && problem == null) dev.hew7.tv.ui.LoadingGear(Modifier.align(Alignment.Center), size = 72.dp, color = androidx.compose.ui.graphics.Color(0xFFB79CFF))
        val visible = (showBar || !engine.playing) && problem == null
        OsdVisibility(visible, Alignment.TopEnd) { OsdClock() }
        if (Pointer.active) OsdVisibility(visible || (menuOpen && problem == null), Alignment.TopStart) {
            ControlRow(onBack = onExit) {
                ControlButton(Icons.previous, { seekBy(-10_000) })
                ControlButton(if (engine.playing) Icons.pause else Icons.play, {
                    engine.setPaused(engine.playing)
                    if (!engine.playing) record()
                })
                ControlButton(Icons.next, { seekBy(30_000) })
                ControlButton(Icons.settings, { menuOpen = true })
                ControlButton(Icons.lock, { touch.lock(); showBar = false })
            }
        }
        OsdVisibility(visible && !menuOpen, Alignment.BottomCenter) {
            val duration = engine.durationMs
            OsdCard(Modifier) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Poster(item.title, item.image, images, Modifier.size(width = 32.dp, height = 48.dp))
                    Column(Modifier.weight(1f)) {
                        item.subtitle?.let { Text(it, color = Tokens.Muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Text(item.title, color = Tokens.Text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (duration > 0) Text(clock((duration - position).coerceAtLeast(0)) + " left", color = Tokens.Muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Badges(engine.quality)
                SeekLine(position, duration) { target ->
                    lastInput = System.currentTimeMillis()
                    engine.seekTo(target)
                    position = target
                }
                OsdKeys(!engine.playing, "Space" to "Pause", "◀ ▶" to "−10 s / +30 s", "▼" to "Options", "Esc" to "Leave")
            }
        }
        offer?.takeIf { !visible && problem == null && !menuOpen }?.let {
            EpisodePill(it, ((engine.durationMs - position) / 1000).coerceAtLeast(0), Modifier.align(Alignment.BottomEnd), ::takeOffer)
        }
        engine.durationMs.let { duration ->
            val shownAt = flash.at ?: position
            SeekFlashBar(flash, !visible && problem == null && !menuOpen, clock(shownAt),
                if (duration > 0) shownAt.toFloat() / duration else null, if (duration > 0) clock(duration) else "")
        }
        // Text subtitles, drawn exactly as on the TV and phone (libmpv draws only picture subtitles).
        engine.subtitleText?.let { line -> SubtitleCue(line, tuning.subtitleSize, Modifier.align(Alignment.BottomCenter).then(SubtitlePadding)) }
        PlayerTouchOverlay(touch)
        if (menuOpen && problem == null) PlayerOptions(engine, shape, onShape = {
            shape = it
            repo.settings.setPictureShape(shapeKey, it.takeIf { s -> s != PictureShape.FIT }?.name)
        }, tuning = tuning, vod = true, onClose = { menuOpen = false },
            versions = VersionChoices(versions.map { it.label }, versionAt, !versionPicked) { i ->
                if (i != versionAt) {
                    // Picked by hand: this kind of version comes first next time with this provider.
                    repo.noteVersion(versions[i], +1)
                    versionPicked = true
                    resumeAt = position
                    versionAt = i
                }
            })
        when (problem) {
            PlayProblem.NOT_ENCRYPTED -> ProblemPanel(
                title = tr("This video isn't encrypted"),
                body = tr("It comes over plain http, so what you watch (and, with some providers, your login) ") +
                    tr("could be seen by others on the network. Allow it only if your provider offers nothing else."),
                primary = tr("Go Back") to onExit,
                secondary = tr("Allow unencrypted video for this provider") to { repo.allowInsecureMedia(); resumeAt = position; policyVersion++ },
            )
            PlayProblem.BLOCKED -> ProblemPanel(
                title = tr("This video was blocked"),
                body = tr("It tried to send this PC to an address on your home network, which an internet provider never needs to do."),
                primary = tr("Go Back") to onExit,
                secondary = tr("Try Again") to { resumeAt = position; policyVersion++ },
            )
            PlayProblem.BAD_ADDRESS -> ProblemPanel(
                title = tr("This video uses an address Hew7 TV doesn't accept"),
                body = tr("Its address is unusual or malformed (for example not http or https), so Hew7 TV didn't open it."),
                primary = tr("Go Back") to onExit,
                secondary = tr("Try Again") to { resumeAt = position; policyVersion++ },
            )
            PlayProblem.UNAVAILABLE -> ProblemPanel(
                title = tr("This video isn't available right now"),
                body = tr("The provider didn't send a playable video. It may have been removed or be temporarily down."),
                primary = tr("Go Back") to onExit,
                secondary = tr("Try Again") to { resumeAt = position; policyVersion++ },
            )
            PlayProblem.UNSUPPORTED -> ProblemPanel(
                title = tr("Hew7 TV can't play this video's format"),
                body = tr("The video arrived, but it's encoded in a format the player doesn't support. Your provider may offer another version of it."),
                primary = tr("Go Back") to onExit,
                secondary = (if (index < items.size - 1) tr("Next Episode") else tr("Try Again")) to {
                    if (index < items.size - 1) { resumeAt = 0; index++ } else { resumeAt = position; policyVersion++ }
                    problem = null
                },
            )
            null -> Unit
        }
    }
    LaunchedEffect(problem, menuOpen) { if (problem == null && !menuOpen) runCatching { focus.requestFocus() } }
}

/** What this PC shows, for Smart Auto: its screen's height; mpv decodes HEVC itself, HDR isn't passed through. */
private fun pcAbility(): dev.hew7.tv.core.provider.DeviceAbility {
    val height = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.displayMode.height }.getOrNull()?.takeIf { it > 0 } ?: 1080
    return dev.hew7.tv.core.provider.DeviceAbility(screenHeight = height, hevc = true, hdr = false)
}
