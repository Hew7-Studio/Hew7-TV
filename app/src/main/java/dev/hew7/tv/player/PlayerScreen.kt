@file:OptIn(androidx.media3.common.util.UnstableApi::class) // Media3 parts marked unstable, used knowingly.

package dev.hew7.tv.player

import dev.hew7.tv.i18n.tr
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import dev.hew7.tv.core.net.YouTubeTarget
import dev.hew7.tv.core.net.YouTubeLink
import dev.hew7.tv.ui.Device
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import dev.hew7.tv.player.PlayerTouchOverlay
import dev.hew7.tv.player.rememberPlayerTouch
import dev.hew7.tv.player.playerGestures
import dev.hew7.tv.player.PlayerGestureActions
import dev.hew7.tv.player.ControlRow
import dev.hew7.tv.player.ControlButton
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.Pointer
import android.content.Context
import dev.hew7.tv.ui.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxScope
import dev.hew7.tv.ui.Motion
import dev.hew7.tv.BuildConfig
import dev.hew7.tv.ui.Clock
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.shadow
import coil3.ImageLoader
import dev.hew7.tv.live.RadioNowPlaying
import dev.hew7.tv.ui.KeyHints
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.StreamLocator
import androidx.compose.ui.text.style.TextOverflow
import dev.hew7.tv.data.GuideEntry
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.ui.GuideFormat
import dev.hew7.tv.ui.ProgressLine
import dev.hew7.tv.data.Network
import dev.hew7.tv.data.PolicyBlocked
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.ui.Tokens
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicReference


/**
 * True when the address answered with a web page (a YouTube or website page, say) instead of a
 * stream: what arrived starts like HTML.
 */
internal fun isWebPage(error: PlaybackException): Boolean =
    generateSequence(error as Throwable) { it.cause }.any { it.message?.contains("<html", ignoreCase = true) == true }

/** True when the stream arrived but this TV can't read or decode its format (or it isn't a stream). */
internal fun isUnsupportedFormat(error: PlaybackException): Boolean = isWebPage(error) || error.errorCode in setOf(
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    // Usually an old or unusual file the player's reader can't follow, rather than a damaged one.
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
)

/**
 * The stream type to try next when the address doesn't say (no ".m3u8" or ".mpd") and the player
 * couldn't recognise what arrived: many providers serve HLS from addresses like ".../live/123" or
 * ".../play.php". [tried] is the type already forced, or null; null means nothing is left to try.
 */
internal fun nextStreamType(error: PlaybackException, tried: String?): String? {
    val unrecognised = generateSequence(error as Throwable) { it.cause }.any { it is UnrecognizedInputFormatException }
    val badManifest = error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
    return when {
        tried == null && unrecognised -> MimeTypes.APPLICATION_M3U8
        tried == MimeTypes.APPLICATION_M3U8 && badManifest -> MimeTypes.APPLICATION_MPD
        else -> null
    }
}

/** The stream type from the address's ending, or [forced] when an earlier try found it. */
internal fun MediaItem.Builder.streamType(path: String, forced: String?): MediaItem.Builder = apply {
    when {
        forced != null -> setMimeType(forced)
        path.endsWith(".m3u8", ignoreCase = true) -> setMimeType(MimeTypes.APPLICATION_M3U8)
        path.endsWith(".mpd", ignoreCase = true) -> setMimeType(MimeTypes.APPLICATION_MPD)
    }
}

/**
 * A short technical reason for the "can't play" panel: what the player couldn't handle, in a few
 * words (a format name at most, never the address).
 */
internal fun technicalReason(error: PlaybackException): String {
    val format = (error as? ExoPlaybackException)?.takeIf { it.type == ExoPlaybackException.TYPE_RENDERER }?.rendererFormat?.sampleMimeType
        ?: generateSequence(error as Throwable) { it.cause }.filterIsInstance<MediaCodecRenderer.DecoderInitializationException>().firstOrNull()?.mimeType
    val what = format?.let { " (${it.substringAfter('/')})" }.orEmpty()
    if (isWebPage(error)) return tr("This link opens a web page (such as YouTube), not a video stream")
    return when (error.errorCode) {
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> tr("Stream type not recognised")
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> tr("Damaged or unusual stream")
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> tr("No decoder for this format{}", what)
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> tr("Too demanding for this {}{}", Device.noun, what)
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> tr("Decoder couldn't start{}", what)
        else -> error.errorCodeName
    }
}

/**
 * Full-screen live TV. Left/Right (or Channel up/down) change channel, digits jump to a number,
 * OK or Up/Down show the info bar, Back returns to the list.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(repo: ProviderRepository, channels: List<LiveChannel>, start: Int, images: ImageLoader, onGuide: (Int) -> Unit, onExit: (Int) -> Unit) {
    val context = LocalContext.current
    var index by remember { mutableIntStateOf(start.coerceIn(channels.indices)) }
    // Two channels at once replaces this player (and its stream) until one is picked to watch full screen.
    var multiView by remember { mutableStateOf(false) }
    if (multiView) {
        MultiView(repo, channels, index) { picked -> index = picked; multiView = false }
        return
    }
    val twoAllowed = remember { channels.size > 1 && (repo.streamLimit ?: 2) >= 2 && canShowTwo(context) }
    var showInfo by remember { mutableStateOf(true) }
    var lastInput by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var buffering by remember { mutableStateOf(true) }
    var quality by remember { mutableStateOf(StreamQuality.NONE) }
    var problem by remember { mutableStateOf<PlayProblem?>(null) }
    var numberEntry by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }
    // Bumped when the viewer allows unencrypted video, so the player is rebuilt with the new rules.
    var policyVersion by remember { mutableIntStateOf(0) }
    var liveExtension by remember { mutableStateOf("ts") }
    // A stream type found by trying (see nextStreamType), for this channel only.
    var forcedType by remember(index) { mutableStateOf<String?>(null) }
    // A channel whose link is YouTube plays in YouTube's embedded player (see YouTubePlayer).
    var youTube by remember(index) { mutableStateOf<YouTubeTarget?>(null) }
    // Set when the link turned out to be a web page: it may be YouTube, which is looked up then.
    var webPage by remember(index) { mutableStateOf(false) }
    // How far the top buttons and the info bar reach into the screen (pixels), so YouTube's player,
    // which nothing may cover, can make room for them.
    var topBand by remember { mutableIntStateOf(0) }
    var bottomBand by remember { mutableIntStateOf(0) }
    // YouTube won't play this one embedded: offer the YouTube app instead.
    var youTubeBlocked by remember(index) { mutableStateOf(false) }
    // Set once YouTube's picture is showing; until then the channel's "Loading…" shows on black.
    var youTubePlaying by remember(index) { mutableStateOf(false) }
    val youTubeControl = remember { YouTubeControl() }
    // The technical reason shown under "can't play".
    var problemDetail by remember { mutableStateOf<String?>(null) }
    // How many of a package's servers were tried since one last delivered a channel.
    var serverTries by remember { mutableIntStateOf(0) }
    // A channel the server stops sending is reopened (see Reconnects). Not keyed to the channel: the
    // player's listener outlives a channel change and must see the current one.
    val reconnects = remember { Reconnects() }
    LaunchedEffect(index) { reconnects.newChannel() }
    var reload by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Turned off for the rest of this viewing if tunnelled playback fails on a channel.
    var tunnel by remember { mutableStateOf(true) }
    // Set once the stream's first picture is on screen; see the watchdog below.
    var pictureShown by remember { mutableStateOf(false) }
    fun reconnect(): Boolean {
        // Not while the app is out of sight (Home pauses the channel; the floating window still counts as seen).
        if (paused || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return false
        // Restarting before its picture ever showed, on the TV's hardware path: that path, not the stream,
        // may be what fails, so the rest of this viewing plays the ordinary way.
        if (tunnel && !pictureShown && mayShowPicture(quality)) { tunnel = false; return true }
        if (!reconnects.allow()) return false
        reload++
        return true
    }
    val origin = remember { AtomicReference<String?>(null) }
    val focus = remember { FocusRequester() }

    var menuOpen by remember { mutableStateOf(false) }
    // The Record panel (opened from Options).
    var recordOpen by remember { mutableStateOf(false) }
    // Each channel keeps its own picture shape.
    val shapeKey = "c:" + channels.getOrNull(index)?.id
    var shape by remember(shapeKey) { mutableStateOf(PictureShape.of(repo.settings.pictureShape(shapeKey))) }
    var subtitleSize by remember { mutableStateOf(SubtitleSize.of(repo.settings.subtitleSize)) }
    // The sleep timer: when it runs out the player closes, as Back would.
    var sleep by remember { mutableStateOf(SleepTimer.OFF) }
    // Tunnelled, a new player for each channel or episode: on some TVs (this TCL's Realtek chip) the
    // tunnelled video decoder restarts without the picture's set-up data when the stream changes, so
    // the sound carried on over a frozen picture.
    val tunnelled = tunnel
    // Audio Sync and Subtitle Sync, kept for this viewing (all channels) and across player rebuilds.
    val sync = remember { AvSync() }
    // Off for the rest of this viewing once a channel never started with it (see hew7Extractors).
    var blurayDts by remember { mutableStateOf(true) }
    val player = remember(policyVersion, tunnel, if (tunnelled) index else -1, sync.on, blurayDts) { buildPlayer(context, repo, origin, tunnel, sync, blurayDts) }
    val sound = rememberSoundOutput(player)
    val speed = rememberNetworkSpeed(player, index)
    // This player is the one the phone's floating window shows when the viewer leaves the app.
    DisposableEffect(player) {
        Pip.player = player
        onDispose { if (Pip.player === player) Pip.player = null }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) serverTries = 0
                if (state == Player.STATE_ENDED) reconnect()
            }

            override fun onRenderedFirstFrame() {
                pictureShown = true
                reconnects.playing()
            }

            override fun onTracksChanged(tracks: Tracks) {
                quality = StreamQuality.of(tracks, player.audioFormat, player.videoFormat)
            }

            override fun onPlayerError(error: PlaybackException) {
                // Development builds only (AppInfo.log): what failed and what was tried, never the address.
                dev.hew7.tv.platform.AppInfo.log("Hew7Play", "error ${error.errorCodeName} ch=$index ext=$liveExtension forced=$forcedType " +
                    "played=${reconnects.played} tunnel=$tunnel tunnelled=$tunnelled player=${System.identityHashCode(player)} " +
                    "causes=${generateSequence(error as Throwable) { it.cause }.joinToString(">") { it.javaClass.simpleName }}")
                val blocked = generateSequence(error as Throwable) { it.cause }.filterIsInstance<PolicyBlocked>().firstOrNull()
                if (blocked == null && tunnel) { tunnel = false; return }
                if (blocked == null && reconnect()) return
                val isXtream = channels.getOrNull(index)?.locator is StreamLocator.Xtream
                val nextType = if (blocked == null && !(isXtream && liveExtension == "ts")) nextStreamType(error, forcedType) else null
                problemDetail = technicalReason(error)
                // A web page instead of a stream: perhaps YouTube (looked up below) before giving up.
                if (blocked == null && nextType == null && !webPage && isWebPage(error)) {
                    webPage = true
                    return
                }
                problem = when {
                    blocked?.error == ProviderError.NOT_ENCRYPTED -> PlayProblem.NOT_ENCRYPTED
                    blocked?.error == ProviderError.INVALID_ADDRESS -> PlayProblem.BAD_ADDRESS
                    blocked != null -> PlayProblem.BLOCKED
                    // Some Xtream servers only offer live channels as HLS: try that once.
                    isXtream && liveExtension == "ts" -> { liveExtension = "m3u8"; null }
                    // The address didn't say what the stream is, and it wasn't a plain file: try HLS, then DASH.
                    nextType != null -> { forcedType = nextType; null }
                    // A package moves on to its next server when this one fails to deliver the channel; not
                    // once it has played: a backup server may number channels differently (the wrong channel showed).
                    blocked == null && !reconnects.played && !isUnsupportedFormat(error) && repo.nextServer(serverTries) -> { serverTries++; liveExtension = "ts"; policyVersion++; null }
                    isUnsupportedFormat(error) -> PlayProblem.UNSUPPORTED
                    else -> PlayProblem.UNAVAILABLE
                }
            }
        }
        player.addListener(listener)
        // The sound's and picture's real formats once they reach the decoders (channels, size, HDR), for the info bar's badges.
        val audioFormats = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioInputFormatChanged(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                format: androidx.media3.common.Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
            ) { quality = StreamQuality.of(player.currentTracks, format, player.videoFormat) }

            override fun onVideoInputFormatChanged(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                format: androidx.media3.common.Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
            ) { quality = StreamQuality.of(player.currentTracks, player.audioFormat, format) }
        }
        player.addAnalyticsListener(audioFormats)
        onDispose {
            player.removeAnalyticsListener(audioFormats)
            player.removeListener(listener)
            player.release()
        }
    }

    // Keep the TV awake while watching.
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // Home, or another app, pauses the channel (it would otherwise go on playing unseen); coming
    // back plays it again from the live edge, unless it was paused before.
    DisposableEffect(lifecycle, player) {
        var leftApp = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> { leftApp = true; player.playWhenReady = false }
                Lifecycle.Event.ON_START -> if (leftApp) {
                    leftApp = false
                    if (!paused) { player.seekToDefaultPosition(); player.playWhenReady = true }
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }


    // Watchdog for tunnelled playback: sound playing but no picture a few seconds after the stream is
    // ready (the decoder stalled). Tunnelled playback then stays off for the rest of this viewing.
    LaunchedEffect(player, index, liveExtension, buffering, pictureShown, quality) {
        if (!tunnelled || buffering || pictureShown || quality.video.isEmpty() || problem != null) return@LaunchedEffect
        delay(4000)
        if (!pictureShown && player.isPlaying) {
            tunnel = false
        }
    }

    // On the TV's hardware path, no picture within a few seconds of opening: the ordinary way instead
    // (for the rest of this viewing), well before the channel would be given up on.
    LaunchedEffect(player, index, liveExtension, forcedType, reload) {
        if (!tunnelled) return@LaunchedEffect
        delay(NO_PICTURE_MS)
        if (!pictureShown && mayShowPicture(quality) && problem == null && youTube == null && !webPage) tunnel = false
    }

    LaunchedEffect(player, index, liveExtension, forcedType, reload) {
        pictureShown = false
        val channel = channels[index]
        val url = repo.streamAddress(channel.locator, liveExtension)
        problem = null
        problemDetail = null
        quality = StreamQuality.NONE
        paused = false
        if (url == null) {
            problem = PlayProblem.UNAVAILABLE
            return@LaunchedEffect
        }
        origin.set(url.host)
        repo.addRecentChannel(channel)
        if (YouTubeLink.isYouTube(url.host)) {
            repo.youTubeTarget(url)?.let {
                player.stop()
                youTube = it
                return@LaunchedEffect
            }
        }
        val item = MediaItem.Builder().setUri(url.full()).streamType(url.path, forcedType).build()
        // A stream type this app doesn't carry (Smooth Streaming, RTSP) fails here rather than in
        // the player: show the format message instead of letting the app close.
        if (!loadOrReport(player, item, 0L)) {
            problem = PlayProblem.UNSUPPORTED
            return@LaunchedEffect
        }
        player.playWhenReady = true
    }

    // The link opened a web page: if it's YouTube (directly or by a redirect), it plays there.
    LaunchedEffect(webPage) {
        if (!webPage) return@LaunchedEffect
        val url = channels.getOrNull(index)?.let { repo.streamAddress(it.locator, liveExtension) }
        val target = url?.let { repo.youTubeTarget(it) }
        if (target != null) {
            player.stop()
            problem = null
            youTube = target
        } else {
            problem = PlayProblem.UNSUPPORTED
        }
    }

    // Live pause and rewind, within the window the stream itself offers (many HLS streams keep some
    // minutes): nothing is stored on the TV. How far behind live, checked a few times a second.
    var behindMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            val offset = player.currentLiveOffset
            val target = player.currentMediaItem?.liveConfiguration?.targetOffsetMs?.takeIf { it != C.TIME_UNSET } ?: 0L
            behindMs = if (offset == C.TIME_UNSET || !player.isCurrentMediaItemDynamic) 0 else (offset - target).coerceAtLeast(0)
            delay(500)
        }
    }
    val flash = remember { SeekFlash() }
    fun seekLive(deltaMs: Long) {
        if (!player.isCurrentMediaItemSeekable) return
        val to = player.currentPosition + deltaMs
        if (deltaMs > 0 && behindMs - deltaMs <= LIVE_EDGE_MS) player.seekToDefaultPosition()
        else player.seekTo(to.coerceAtLeast(0))
    }
    fun goLive() {
        player.seekToDefaultPosition()
        if (!player.playWhenReady) player.play()
    }

    // Now and next for the channel being watched, kept current while it plays.
    var guide by remember { mutableStateOf<List<GuideEntry>>(emptyList()) }
    LaunchedEffect(index) {
        guide = emptyList()
        val channel = channels.getOrNull(index) ?: return@LaunchedEffect
        while (true) {
            guide = repo.nowAndNext(channel)
            delay(60_000)
        }
    }
    // What's on, for the launcher and the system's media controls (nothing adult, locked or private).
    val sessionChannel = channels.getOrNull(index)?.takeUnless { privateViewing(repo) || repo.isAdultGroup(ContentKind.LIVE, it.groupId) }
    val onNowSec = System.currentTimeMillis() / 1000
    val onNow = guide.firstOrNull { it.start <= onNowSec && it.stop > onNowSec }
    NowPlayingSession(player, sessionChannel?.let { NowPlaying(onNow?.title ?: it.name, "${it.name} · ${tr("Live")}", it.image, live = true, tileName = it.name) }, images)

    // A channel that never starts gets a clear message instead of an endless "Loading…". Each new try
    // (another stream type, the ordinary player, a YouTube lookup) gets its own time.
    LaunchedEffect(buffering, index, liveExtension, forcedType, player, webPage, reload) {
        if (!buffering || webPage) return@LaunchedEffect
        // A channel that was playing and stalls is reopened sooner than a new one is given up on.
        delay(if (reconnects.played) 10_000 else 20_000)
        // (YouTube's start has its own timer.)
        if (buffering && problem == null && youTube == null && !webPage && !reconnect()) {
            // Never started: once more without Blu-ray DTS (it may be waiting for a "sound" track that isn't one).
            if (blurayDts && !reconnects.played) blurayDts = false else problem = PlayProblem.UNAVAILABLE
        }
    }
    LaunchedEffect(youTube, youTubePlaying, youTubeBlocked) {
        if (youTube == null || youTubePlaying || youTubeBlocked) return@LaunchedEffect
        delay(25_000)
        if (!youTubePlaying && problem == null) problem = PlayProblem.UNAVAILABLE
    }

    // Hide the info bar a few seconds after the last button press; while paused it stays (as for films).
    LaunchedEffect(lastInput, showInfo, paused) {
        if (!showInfo || paused) return@LaunchedEffect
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
    SleepTimerEffect(sleep) { onExit(index) }
    val touch = rememberPlayerTouch()

    /** Pauses or resumes what's playing: the channel player, or YouTube's through its own player API. */
    fun togglePause() {
        // Resuming starts the info bar's countdown afresh.
        lastInput = System.currentTimeMillis()
        if (youTube != null) {
            paused = !paused
            youTubeControl.setPlaying(!paused)
        } else {
            player.playWhenReady = !player.playWhenReady
            paused = !player.playWhenReady
        }
    }
    // The floating window's play/pause does what the remote's does (it keeps the paused state right).
    DisposableEffect(player) {
        Pip.toggle = { togglePause() }
        onDispose { Pip.toggle = null }
    }

    fun zap(step: Int) {
        if (channels.isEmpty()) return
        liveExtension = "ts"
        index = (index + step + channels.size) % channels.size
        showInfo = true
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Touch (a phone): a tap shows or hides the info bar; the buttons below do what the keys do.
            .playerGestures(
                touch,
                PlayerGestureActions(
                    onTap = { lastInput = System.currentTimeMillis(); showInfo = !showInfo },
                    onPlayPause = { togglePause(); showInfo = true },
                    onStep = { zap(it) },
                    onOptions = { if (problem == null && youTube == null) menuOpen = true },
                    onBack = { onExit(index) },
                ),
                onWake = { lastInput = System.currentTimeMillis(); showInfo = true },
                onInput = { lastInput = System.currentTimeMillis() },
            )
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || problem != null || menuOpen || recordOpen) return@onKeyEvent false
                lastInput = System.currentTimeMillis()
                val ch = e.utf16CodePoint.toChar()
                when {
                    e.key == Key.Guide -> { onGuide(index); true }
                    ch in '0'..'9' -> { numberEntry = (numberEntry + ch).take(5); true }
                    e.key == Key.DirectionLeft || e.key == Key.ChannelDown -> { zap(-1); true }
                    e.key == Key.DirectionRight || e.key == Key.ChannelUp -> { zap(1); true }
                    e.key == Key.DirectionUp -> { showInfo = !showInfo; true }
                    e.key == Key.DirectionDown || e.key == Key.Menu -> { if (youTube == null) menuOpen = true; true }
                    e.key == Key.DirectionCenter || e.key == Key.Enter -> { showInfo = true; true }
                    e.key == Key.MediaPlayPause || e.key == Key.MediaPause || e.key == Key.MediaPlay -> {
                        togglePause()
                        showInfo = true
                        true
                    }
                    // The remote's ⏪ ⏩: 10 s back or on, where the stream allows.
                    // Only the slim seek bar, not the whole info card (unless that's already up).
                    e.key == Key.MediaRewind -> { seekLive(-10_000); if (!showInfo) flash.jumped(-10_000); true }
                    e.key == Key.MediaFastForward -> { seekLive(10_000); if (!showInfo) flash.jumped(10_000); true }
                    else -> false
                }
            },
    ) {
        // On a YouTube channel the channel player's picture isn't drawn: it would still hold the
        // previous channel's last frame, showing around YouTube's picture when that makes room.
        if (youTube == null) {
            VideoFrame(player, shape)
            Subtitles(player, subtitleSize, Modifier)
        }
        // Sound only (a radio station): its logo and name instead of a black screen, and the song playing
        // when the station sends it (Shoutcast/Icecast "ICY" titles, or an HLS stream's song tags).
        var audioOnly by remember(player) { mutableStateOf(false) }
        var song by remember(player, index) { mutableStateOf<String?>(null) }
        DisposableEffect(player) {
            val listener = object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    audioOnly = tracks.isTypeSelected(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
                }

                override fun onMetadata(metadata: androidx.media3.common.Metadata) {
                    songIn(metadata)?.let { song = it }
                }
            }
            player.addListener(listener)
            onDispose { player.removeListener(listener) }
        }
        if (audioOnly && youTube == null) channels.getOrNull(index)?.let { station ->
            RadioNowPlaying(station, images, song, guide, barUp = showInfo && problem == null && !menuOpen, paused = paused)
        }
        // In the phone's small floating window, only the picture (and subtitles).
        if (Pip.active) return@Box
        val osd = channels.getOrNull(index) != null && showInfo && problem == null && !menuOpen
        youTube?.takeIf { !youTubeBlocked }?.let { target ->
            val density = LocalDensity.current
            // Room for the info bar and the top row while they show (no animation: kind to budget TVs).
            val room = if (osd || numberEntry.isNotEmpty()) {
                with(density) { Modifier.padding(top = topBand.toDp(), bottom = bottomBand.toDp()) }
            } else Modifier
            YouTubePlayer(target, youTubeControl, onPlaying = { youTubePlaying = true }, onCantEmbed = { youTubeBlocked = true }, modifier = room)
        }

        val channel = channels.getOrNull(index)
        val youTubeStarting = youTube != null && !youTubePlaying && !youTubeBlocked
        if (problem == null && ((buffering && youTube == null && !audioOnly) || youTubeStarting)) {
            dev.hew7.tv.ui.LoadingGear(Modifier.align(Alignment.Center), size = 72.dp, color = androidx.compose.ui.graphics.Color(0xFFB79CFF))
        }
        val infoChannel = channel
        OsdVisibility(infoChannel != null && showInfo && problem == null && !menuOpen, Alignment.TopStart) {
            Box(Modifier.onGloballyPositioned { topBand = maxOf(topBand, it.boundsInRoot().bottom.toInt()) }) {
                if (Pointer.active) ControlRow(onBack = { onExit(index) }) {
                    ControlButton(Icons.previous, { zap(-1) })
                    if (youTube == null && player.isCurrentMediaItemSeekable) ControlButton(Icons.rewind, { seekLive(-10_000) })
                    ControlButton(if (paused) Icons.play else Icons.pause, { togglePause() })
                    if (youTube == null && player.isCurrentMediaItemSeekable) ControlButton(Icons.forward, { seekLive(10_000) })
                    ControlButton(Icons.next, { zap(1) })
                    // Options are the channel player's (sound tracks, subtitles, picture shape); YouTube sets its own.
                    if (youTube == null) ControlButton(Icons.settings, { menuOpen = true })
                    ControlButton(Icons.lock, { touch.lock(); showInfo = false })
                } else LivePill(Modifier, behindMs, ::goLive)
            }
        }
        // With the buttons at the top left, LIVE moves to the top middle.
        if (Pointer.active) OsdVisibility(infoChannel != null && showInfo && problem == null && !menuOpen, Alignment.TopCenter) {
            LivePill(Modifier.padding(end = 32.dp), behindMs, ::goLive)
        }
        OsdVisibility(infoChannel != null && showInfo && problem == null && !menuOpen, Alignment.TopEnd) { OsdClock() }
        SeekFlashBar(flash, !showInfo && problem == null && !menuOpen,
            if (behindMs >= 8_000) tr("{} behind live", clock(behindMs)) else tr("Live"), null, "")
        OsdVisibility(infoChannel != null && showInfo && problem == null && !menuOpen, Alignment.BottomCenter) {
            if (infoChannel != null) {
                val screenH = LocalWindowInfo.current.containerSize.height
                InfoBar(
                    infoChannel, guide, quality, speed, paused, images,
                    Modifier.onGloballyPositioned { bottomBand = (screenH - it.boundsInRoot().top.toInt()).coerceAtLeast(0) },
                )
            }
        }
        if (menuOpen && problem == null && youTube == null) {
            PlayerMenu(
                player, repo.settings, shape,
                onShape = { shape = it; repo.settings.setPictureShape(shapeKey, it.takeIf { s -> s != PictureShape.FIT }?.name) },
                subtitleSize = subtitleSize,
                onSubtitleSize = { subtitleSize = it },
                onClose = { menuOpen = false },
                sleep = sleep,
                onSleep = { sleep = it },
                nerd = quality.nerd + sound + (speed?.nerdLines() ?: emptyList()),
                recordState = channels.getOrNull(index)?.takeIf { dev.hew7.tv.record.Recordings.offered != null }?.let { c ->
                    dev.hew7.tv.record.Recordings.recordingOf(c.id)?.let { "● " + tr("Until {}", dev.hew7.tv.ui.GuideFormat.time(it.stop)) } ?: tr("Off")
                },
                onRecord = { menuOpen = false; recordOpen = true },
                onMultiView = if (twoAllowed) ({ menuOpen = false; multiView = true }) else null,
                sync = sync,
                // The TV's own hardware path (tunnelled) keeps sound and picture together itself: off while shifted.
                onAudioSync = { if (it != AvDelay.NONE && tunnelled) tunnel = false },
            )
        }
        // Recording this channel: from now, until the programme ends (or an hour), with quick end times.
        val recordChannel = channels.getOrNull(index)
        if (recordOpen && recordChannel != null) {
            val nowSec = System.currentTimeMillis() / 1000
            val on = guide.firstOrNull()?.takeIf { it.start <= nowSec && it.stop > nowSec }
            val quick = buildList {
                if (on != null) add(dev.hew7.tv.record.QuickEnd(tr("End of Programme"), on.stop + dev.hew7.tv.record.RECORD_LATE_S))
                add(dev.hew7.tv.record.QuickEnd(tr("30 min"), nowSec + 30 * 60))
                add(dev.hew7.tv.record.QuickEnd(tr("1 hour"), nowSec + 60 * 60))
                add(dev.hew7.tv.record.QuickEnd(tr("2 hours"), nowSec + 2 * 60 * 60))
            }
            dev.hew7.tv.record.RecordPanel(recordChannel, on?.title ?: recordChannel.name, nowSec + dev.hew7.tv.record.RECORD_EARLY_S, on?.stop ?: (nowSec + 3600),
                dev.hew7.tv.record.Recordings.recordingOf(recordChannel.id), quick, oneStream = repo.streamLimit == 1) { recordOpen = false }
        }
        if (numberEntry.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(32.dp)
                    .onGloballyPositioned { topBand = maxOf(topBand, it.boundsInRoot().bottom.toInt()) }
                    .background(Color(0xCC0A0E18), RoundedCornerShape(18.dp)).padding(horizontal = 22.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Text(tr("Channel"), color = Color(0xFFB9B9BE), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(numberEntry, color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
            }
        }
        if (youTube == null || touch.locked) PlayerTouchOverlay(touch)
        if (youTubeBlocked) youTube?.let { target ->
            var noApp by remember { mutableStateOf(false) }
            ProblemPanel(
                title = tr("This channel can't play inside Hew7 TV"),
                body = tr("It's a YouTube stream whose owner doesn't allow it to play in other apps."),
                primary = tr("Watch on YouTube") to { noApp = !openOnYouTube(context, YouTubeLink.watchUrl(target)) },
                secondary = tr("Next Channel") to { zap(1) },
                detail = if (noApp) tr("There's no YouTube app or browser on this {} to open it with.", Device.noun) else null,
            )
        }
        when (problem) {
            PlayProblem.NOT_ENCRYPTED -> ProblemPanel(
                title = tr("This channel isn't encrypted"),
                body = tr("Its video comes over plain http, so what you watch (and, with some providers, your login) ") +
                    tr("could be seen by others on the network. Allow it only if your provider offers nothing else."),
                primary = tr("Go Back") to { onExit(index) },
                secondary = tr("Allow unencrypted video for this provider") to {
                    repo.allowInsecureMedia()
                    policyVersion++
                },
            )
            PlayProblem.BLOCKED -> ProblemPanel(
                title = tr("This channel was blocked"),
                body = tr("It tried to send the {} to an address on your home network, which an internet provider never needs to do.", Device.noun),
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
                title = tr("This {} can't play this channel's format", Device.noun),
                body = tr("The channel is on air, but it's encoded in a format this {}'s player doesn't support.", Device.noun),
                detail = problemDetail,
                primary = tr("Next Channel") to { zap(1) },
                secondary = tr("Go Back") to { onExit(index) },
            )
            null -> Unit
        }
    }

    LaunchedEffect(problem, menuOpen, recordOpen) { if (problem == null && !menuOpen && !recordOpen) runCatching { focus.requestFocus() } }
}

@OptIn(UnstableApi::class)
internal fun buildPlayer(
    context: Context, repo: ProviderRepository, origin: AtomicReference<String?>, tunnel: Boolean = true, sync: AvSync? = null,
    blurayDts: Boolean = true,
): ExoPlayer {
    // Video goes through the same guarded network as everything else: the policy is checked on every
    // request and redirect, against the host of the stream being played.
    val client = Network.guarded(repo.mediaPolicy()) { origin.get() }
    // A MAG portal's streams are asked for as the MAG box Hew7 TV is to that portal (the viewer approved this).
    val portal = repo.isPortal()
    val network = OkHttpDataSource.Factory(client)
        .setUserAgent(if (portal) dev.hew7.tv.core.provider.stalker.StalkerClient.streamUserAgent else Network.USER_AGENT)
        .apply { if (portal) setDefaultRequestProperties(mapOf("X-User-Agent" to dev.hew7.tv.core.provider.stalker.StalkerClient.streamXUserAgent)) }
    // Recordings and downloads on this device are read from their files; nothing else from storage.
    val dataSources = androidx.media3.datasource.DataSource.Factory {
        RecordingOrNetwork(network.createDataSource(), androidx.media3.datasource.FileDataSource())
    }
    val settings = repo.settings
    val output = AudioOutput.entries.firstOrNull { it.name == settings.audioOutput } ?: AudioOutput.AUTO
    val renderers = hew7Renderers(context, output, sync?.takeIf { it.on })
    // Tunnelled playback hands picture and sound to the TV's own hardware path, which is what makes most
    // TVs show their Dolby and HDR badges; the languages last picked in the player menu come first.
    val tracks = DefaultTrackSelector(context).apply {
        parameters = buildUponParameters()
            .setTunnelingEnabled(tunnel)
            .setPreferredAudioLanguage(settings.audioLanguage)
            .setPreferredTextLanguage(settings.subtitleLanguage)
            .build()
    }
    // A request our rules refused is final: retrying it would only hide the reason from the viewer.
    val retries = object : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            if (generateSequence(info.exception as Throwable) { it.cause }.any { it is PolicyBlocked }) C.TIME_UNSET
            else super.getRetryDelayMsFor(info)
    }
    return ExoPlayer.Builder(context, renderers)
        .setTrackSelector(tracks)
        .setMediaSourceFactory(Hew7MediaSources(dataSources, blurayDts).setLoadErrorHandlingPolicy(retries))
        .build()
}

/**
 * How streams are read (also by the format test). [blurayDts]: DTS sound marked the Blu-ray way (stream
 * type 0x82) is played. A few streams use that number for other data, which would keep the player
 * waiting for a sound track that never comes; the players then try again without it.
 */
@OptIn(UnstableApi::class)
internal fun hew7Extractors(blurayDts: Boolean) = androidx.media3.extractor.DefaultExtractorsFactory().apply {
    setTsExtractorFlags(tsFlags(blurayDts))
}

/**
 * How MPEG-TS video is read, as MAG boxes and other players read it: a picture can start on any frame
 * marked whole, not only the strictly marked kind, which some channels never send (the picture never
 * showed, however much video arrived).
 */
@OptIn(UnstableApi::class)
private fun tsFlags(blurayDts: Boolean): Int = androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
    (if (blurayDts) androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS else 0)

/**
 * HLS read from what its segments actually carry, as a MAG box does, not only from what the playlist
 * says: some playlists name only the picture format, and the sound in the segments was then thrown
 * away (and the channel stalled waiting).
 */
@OptIn(UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)
private class Hew7HlsExtractors(blurayDts: Boolean) : androidx.media3.exoplayer.hls.HlsExtractorFactory {
    private val default = androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory(tsFlags(blurayDts), true)

    override fun createExtractor(
        uri: android.net.Uri,
        format: androidx.media3.common.Format,
        muxedCaptionFormats: List<androidx.media3.common.Format>?,
        timestampAdjuster: androidx.media3.common.util.TimestampAdjuster,
        responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: androidx.media3.extractor.ExtractorInput,
        playerId: androidx.media3.exoplayer.analytics.PlayerId,
    ) = default.createExtractor(uri, withoutSilentCodecs(format), muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId)

    // Media3's subtitle settings go to the reader too: without them, subtitles inside the segments (WebVTT)
    // reached the player unconverted and every title carrying them stopped with an error.
    override fun setSubtitleParserFactory(factory: androidx.media3.extractor.text.SubtitleParser.Factory) =
        apply { default.setSubtitleParserFactory(factory) }

    override fun experimentalParseSubtitlesDuringExtraction(parse: Boolean) =
        apply { default.experimentalParseSubtitlesDuringExtraction(parse) }

    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecs: Int) =
        apply { default.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs) }

    override fun getOutputTextFormat(sourceFormat: androidx.media3.common.Format): androidx.media3.common.Format =
        default.getOutputTextFormat(sourceFormat)
}

/**
 * [format] without its formats list ("CODECS") when that list names no sound: the player then finds the
 * sound in the stream itself. A list that does name the sound is kept (it lets the player skip versions
 * of a stream the TV can't play).
 */
@OptIn(UnstableApi::class)
private fun withoutSilentCodecs(format: androidx.media3.common.Format): androidx.media3.common.Format {
    val codecs = format.codecs ?: return format
    return if (androidx.media3.common.util.Util.getCodecsOfType(codecs, C.TRACK_TYPE_AUDIO) != null) format
    else format.buildUpon().setCodecs(null).build()
}

/**
 * HLS playlists whose formats list for a stream ("CODECS") leaves out the sound lose that list (see
 * [withoutSilentCodecs]): the player then goes by what the stream really holds, as a MAG box does. A
 * playlist naming only the picture format otherwise left a channel's sound out.
 */
@OptIn(UnstableApi::class)
private class Hew7HlsPlaylists : androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory {
    private val default = androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory()

    override fun createPlaylistParser() = withoutCodecs(default.createPlaylistParser())

    override fun createPlaylistParser(
        multivariantPlaylist: androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist,
        previousMediaPlaylist: androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist?,
    ) = withoutCodecs(default.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist))

    private fun withoutCodecs(parser: androidx.media3.exoplayer.upstream.ParsingLoadable.Parser<androidx.media3.exoplayer.hls.playlist.HlsPlaylist>) =
        androidx.media3.exoplayer.upstream.ParsingLoadable.Parser<androidx.media3.exoplayer.hls.playlist.HlsPlaylist> { uri, input ->
            val playlist = parser.parse(uri, input)
            if (playlist !is androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist) playlist
            else androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist(
                playlist.baseUri, playlist.tags,
                playlist.variants.map { it.copyWithFormat(withoutSilentCodecs(it.format)) },
                playlist.videos, playlist.audios, playlist.subtitles, playlist.closedCaptions,
                playlist.muxedAudioFormat, playlist.muxedCaptionFormats, playlist.hasIndependentSegments,
                playlist.variableDefinitions, playlist.sessionKeyDrmInitData, playlist.contentSteeringInfo,
            )
        }
}

/** Every stream type as Media3 plays it, except HLS, which is read as [Hew7HlsExtractors] says. */
@OptIn(UnstableApi::class)
private class Hew7MediaSources(dataSources: androidx.media3.datasource.DataSource.Factory, blurayDts: Boolean) : androidx.media3.exoplayer.source.MediaSource.Factory {
    private val others = DefaultMediaSourceFactory(dataSources, hew7Extractors(blurayDts))
    private val hls = androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSources)
        .setExtractorFactory(Hew7HlsExtractors(blurayDts))
        .setPlaylistParserFactory(Hew7HlsPlaylists())

    override fun createMediaSource(mediaItem: MediaItem): androidx.media3.exoplayer.source.MediaSource {
        val c = mediaItem.localConfiguration
        val isHls = c != null && androidx.media3.common.util.Util.inferContentTypeForUriAndMimeType(c.uri, c.mimeType) == C.CONTENT_TYPE_HLS
        return if (isHls) hls.createMediaSource(mediaItem) else others.createMediaSource(mediaItem)
    }

    override fun getSupportedTypes(): IntArray = others.supportedTypes

    override fun setDrmSessionManagerProvider(provider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider) =
        apply { others.setDrmSessionManagerProvider(provider); hls.setDrmSessionManagerProvider(provider) }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) =
        apply { others.setLoadErrorHandlingPolicy(policy); hls.setLoadErrorHandlingPolicy(policy) }
}

/**
 * The decoders and outputs every Hew7 TV player uses (also by the format test): the TV's own first,
 * then Hew7 TV's FFmpeg sound decoder; [shift] only when Audio or Subtitle Sync is chosen.
 */
@OptIn(UnstableApi::class)
internal fun hew7Renderers(context: Context, output: AudioOutput, shift: AvSync?): DefaultRenderersFactory {
    return object : DefaultRenderersFactory(context) {
        // Automatic: Dolby and DTS go to the TV or an HDMI soundbar untouched whenever it reports support
        // for them (the default sink asks the connected device); otherwise the TV decodes them.
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? =
            when (output) {
                AudioOutput.AUTO -> super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
                AudioOutput.PASSTHROUGH -> DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput)
                    .setAudioCapabilities(AudioCapabilities(PASSTHROUGH_ENCODINGS, 8)).build()
                AudioOutput.DECODE -> DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput)
                    .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES).build()
            }

        // Audio Sync and Subtitle Sync (Options): the picture and the subtitles are drawn ahead of or behind the sound.
        override fun buildVideoRenderers(
            context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
            enableDecoderFallback: Boolean, eventHandler: android.os.Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
            allowedVideoJoiningTimeMs: Long, out: ArrayList<androidx.media3.exoplayer.Renderer>,
        ) {
            val built = ArrayList<androidx.media3.exoplayer.Renderer>()
            super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs, built)
            if (shift == null) out.addAll(built) else built.mapTo(out) { Shifted(it) { shift.videoShiftUs } }
        }

        override fun buildTextRenderers(
            context: Context, output: androidx.media3.exoplayer.text.TextOutput, outputLooper: android.os.Looper,
            extensionRendererMode: Int, out: ArrayList<androidx.media3.exoplayer.Renderer>,
        ) {
            val built = ArrayList<androidx.media3.exoplayer.Renderer>()
            super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, built)
            if (shift == null) out.addAll(built) else built.mapTo(out) { Shifted(it) { shift.textShiftUs } }
        }
    }
        // Hew7 TV's own FFmpeg decoder (DTS, TrueHD, Dolby) comes after the TV's: it plays only sound
        // that neither the TV nor the soundbar can.
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        // If the TV's preferred decoder fails, try the next one instead of stopping.
        .setEnableDecoderFallback(true)
}

private val PASSTHROUGH_ENCODINGS = intArrayOf(
    C.ENCODING_PCM_16BIT, C.ENCODING_AC3, C.ENCODING_E_AC3, C.ENCODING_E_AC3_JOC,
    C.ENCODING_DTS, C.ENCODING_DTS_HD, C.ENCODING_DOLBY_TRUEHD,
)

/** The canvas's live info card: channel, programme, what the stream carries, and the keys. */
@Composable
private fun InfoBar(channel: LiveChannel, guide: List<GuideEntry>, quality: StreamQuality, speed: NetworkSpeed?, paused: Boolean, images: ImageLoader, modifier: Modifier) {
    LiveInfoCard(channel, guide, quality, dev.hew7.tv.record.Recordings.recordingOf(channel.id) != null, images, modifier, speed = speed) {
        OsdKeys(paused, "◀ ▶" to "Change Channel", "0–9" to "Number", "▲" to "Hide Info", "▼" to "Options", "Back" to "Channel List")
    }
}

/**
 * Hands [item] to the player. Returns false when the player has no reader for its stream type
 * (Media3 then throws instead of reporting an error), so the caller shows the format message.
 */
@OptIn(UnstableApi::class)
internal fun loadOrReport(player: ExoPlayer, item: MediaItem, startMs: Long): Boolean = try {
    player.setMediaItem(item, startMs)
    player.prepare()
    true
} catch (e: IllegalStateException) {
    if (BuildConfig.DEBUG) android.util.Log.d("Hew7TV.play", "no reader for this stream type: ${e.cause?.javaClass?.simpleName}")
    false
}

/** This close to live counts as live (back to the default live position). */
private const val LIVE_EDGE_MS = 5_000L

/**
 * The network for everything, except a file URI inside the recordings folder, which is read from
 * storage. Any other file (or a path leading out of the folder) is refused.
 */
@OptIn(UnstableApi::class)
private class RecordingOrNetwork(
    private val network: androidx.media3.datasource.DataSource,
    private val file: androidx.media3.datasource.DataSource,
) : androidx.media3.datasource.DataSource {
    private var current: androidx.media3.datasource.DataSource? = null

    override fun addTransferListener(listener: androidx.media3.datasource.TransferListener) {
        network.addTransferListener(listener)
        file.addTransferListener(listener)
    }

    override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
        val uri = dataSpec.uri
        current = if (uri.scheme == "file") {
            val path = uri.path ?: throw java.io.IOException("no file")
            val folder = dev.hew7.tv.record.FileRecorder.folder.canonicalFile
            if (java.io.File(path).canonicalFile.parentFile != folder) throw java.io.IOException("not a recording")
            file
        } else network
        return current!!.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = current!!.read(buffer, offset, length)
    override fun getUri(): android.net.Uri? = current?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
    override fun close() { current?.close(); current = null }
}


/** True unless the stream is known to have no picture (a radio station): only then is a missing picture a fault. */
internal fun mayShowPicture(quality: StreamQuality) = quality == StreamQuality.NONE || quality.video.isNotEmpty()

/** How long the TV's hardware path (tunnelled playback) gets to show a picture before the ordinary way is used. */
internal const val NO_PICTURE_MS = 8_000L

/**
 * The song a radio stream says is playing, cleaned for showing: a Shoutcast/Icecast title, or an HLS
 * stream's title (and artist) tags. Null when it says nothing (or only empty text).
 */
@OptIn(UnstableApi::class)
internal fun songIn(metadata: androidx.media3.common.Metadata): String? {
    var title: String? = null
    var artist: String? = null
    for (i in 0 until metadata.length()) {
        when (val e = metadata[i]) {
            is androidx.media3.extractor.metadata.icy.IcyInfo -> e.title?.let { title = it }
            is androidx.media3.extractor.metadata.id3.TextInformationFrame -> when (e.id) {
                "TIT2" -> title = e.values.firstOrNull()
                "TPE1" -> artist = e.values.firstOrNull()
            }
        }
    }
    // A title given as "X - X", or an artist the same as the title, is said once.
    val parts = (listOfNotNull(artist) + (title?.split(" - ").orEmpty())).map { it.trim() }.filter { it.isNotEmpty() }
    val text = parts.distinctBy { it.lowercase() }.joinToString(" – ").ifBlank { null } ?: return null
    return dev.hew7.tv.core.security.cleanText(text, 120)
}

