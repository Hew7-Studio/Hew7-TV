package dev.hew7.tv.player

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.Device
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import dev.hew7.tv.player.PlayerTouchOverlay
import dev.hew7.tv.player.rememberPlayerTouch
import dev.hew7.tv.player.playerGestures
import dev.hew7.tv.player.SeekActions
import dev.hew7.tv.player.PlayerGestureActions
import dev.hew7.tv.player.SeekLine
import dev.hew7.tv.player.ControlRow
import dev.hew7.tv.player.ControlButton
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.Pointer
import android.util.Log
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.BuildConfig
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import coil3.ImageLoader
import dev.hew7.tv.vod.Poster
import dev.hew7.tv.ui.Tokens
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import dev.hew7.tv.ui.Text
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.data.PolicyBlocked
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.WatchProgress
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicReference


/**
 * Movies and episodes. OK pauses, ◀ ▶ skip back 10 s / ahead 30 s, ▲ ▼ show the bar, Back returns.
 * Where the viewer stopped is saved every few seconds and on leaving; an episode that ends moves
 * on to the next one.
 */
@OptIn(UnstableApi::class)
@Composable
fun VodPlayerScreen(repo: ProviderRepository, items: List<PlayItem>, start: Int, startPositionMs: Long, images: ImageLoader, onExit: () -> Unit) {
    val context = LocalContext.current
    var index by remember { mutableIntStateOf(start.coerceIn(items.indices)) }
    var resumeAt by remember { mutableLongStateOf(startPositionMs) }
    var showBar by remember { mutableStateOf(true) }
    var lastInput by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var buffering by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var quality by remember { mutableStateOf(StreamQuality.NONE) }
    var problem by remember { mutableStateOf<PlayProblem?>(null) }
    var policyVersion by remember { mutableIntStateOf(0) }
    // How many of a package's servers were tried since one last delivered the video.
    var serverTries by remember { mutableIntStateOf(0) }
    // A stream type found by trying (see nextStreamType), for this video only.
    var forcedType by remember(index) { mutableStateOf<String?>(null) }
    // The technical reason shown under "can't play".
    var problemDetail by remember { mutableStateOf<String?>(null) }
    val origin = remember { AtomicReference<String?>(null) }
    val focus = remember { FocusRequester() }
    val item = items[index]
    // Skip Intro and Next Episode (episodes only).
    val assist = remember(index) { EpisodeAssist(repo.settings, item, index < items.size - 1) }
    var menuOpen by remember { mutableStateOf(false) }
    // A series keeps one picture shape for all its episodes.
    val shapeKey = if (item.kind == ContentKind.SERIES) "s:${item.itemId}" else item.key
    var shape by remember(shapeKey) { mutableStateOf(PictureShape.of(repo.settings.pictureShape(shapeKey))) }
    var subtitleSize by remember { mutableStateOf(SubtitleSize.of(repo.settings.subtitleSize)) }
    // Playback speed and the sleep timer, for as long as the player is open.
    var playSpeed by remember { mutableStateOf(PlaySpeed.NORMAL) }
    var sleep by remember { mutableStateOf(SleepTimer.OFF) }
    // Films start on the player's own path: tunnelled, the TV's chip started the sound before the first
    // picture and rushed the picture to catch up. Live TV stays tunnelled.
    var tunnel by remember { mutableStateOf(false) }

    // Tunnelled, a new player for each channel or episode: on some TVs (this TCL's Realtek chip) the
    // tunnelled video decoder restarts without the picture's set-up data when the stream changes, so
    // the sound carried on over a frozen picture.
    val tunnelled = tunnel
    // Audio Sync and Subtitle Sync, kept for this viewing and across player rebuilds.
    val sync = remember { AvSync() }
    // Off for the rest of this viewing once a video never started with it (see hew7Extractors).
    var blurayDts by remember { mutableStateOf(true) }
    val player = remember(policyVersion, tunnel, if (tunnelled) index else -1, sync.on, blurayDts) { buildPlayer(context, repo, origin, tunnel, sync, blurayDts) }
    // What's on, for the launcher and the system's media controls (adult and private viewing say only the app's name).
    NowPlayingSession(player, NowPlaying(item.title, item.subtitle, item.image, live = false).takeUnless { privateViewing(repo) }, images)
    // Set once the stream's first picture is on screen; see the watchdog below.
    var pictureShown by remember { mutableStateOf(false) }
    // Smart Auto: this title's versions best first (empty when it has one), the one playing, whether the
    // viewer picked it, and how often it stalled since its picture first showed.
    var versions by remember(index) { mutableStateOf<List<dev.hew7.tv.core.provider.TitleVersion>>(emptyList()) }
    var versionAt by remember(index) { mutableIntStateOf(0) }
    var versionPicked by remember(index) { mutableStateOf(false) }
    var stalls by remember(index) { mutableIntStateOf(0) }
    var firstPictureAt by remember(index) { mutableLongStateOf(0L) }

    /** The version playing failed or kept stalling: the next best, from the same spot, remembered for next time. */
    fun nextVersion(): Boolean {
        if (versionAt >= versions.lastIndex || versionPicked) return false
        repo.noteVersion(versions[versionAt], -1)
        resumeAt = player.currentPosition.coerceAtLeast(resumeAt)
        stalls = 0
        versionAt++
        return true
    }
    val sound = rememberSoundOutput(player)
    val speed = rememberNetworkSpeed(player, index)
    val currentSpeed by androidx.compose.runtime.rememberUpdatedState(speed)

    // Reads the current index each time: the listener below outlives a change of episode.
    fun record() {
        val now = items[index]
        val pos = player.currentPosition
        val dur = player.duration.takeIf { it > 0 } ?: 0L
        // Recordings and downloads aren't kept in Continue Watching (they're on this device only, and may be deleted).
        if (pos <= 0 || now.locator is dev.hew7.tv.core.provider.StreamLocator.Recorded) return
        repo.recordProgress(
            WatchProgress(now.key, now.kind, now.itemId, now.episodeId, now.title, now.image, pos, dur, System.currentTimeMillis()),
        )
    }

    // This player is the one the phone's floating window shows when the viewer leaves the app; its
    // pause saves the place, as the on-screen one does.
    DisposableEffect(player) {
        Pip.player = player
        Pip.toggle = {
            player.playWhenReady = !player.playWhenReady
            playing = player.playWhenReady
            if (!playing) record()
        }
        onDispose {
            if (Pip.player === player) Pip.player = null
            Pip.toggle = null
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                // Smart Auto: stalling twice in the first minute of picture is a version too heavy for now.
                if (state == Player.STATE_BUFFERING && firstPictureAt > 0 && System.currentTimeMillis() - firstPictureAt < STALL_WINDOW_MS && ++stalls >= 2) nextVersion()
                if (state == Player.STATE_READY) duration = player.duration.coerceAtLeast(0)
                if (state == Player.STATE_READY) serverTries = 0
                if (state == Player.STATE_ENDED) {
                    record()
                    if (index < items.size - 1) {
                        resumeAt = 0
                        index++
                        showBar = true
                    } else onExit()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = player.playWhenReady
            }

            override fun onRenderedFirstFrame() {
                pictureShown = true
                if (firstPictureAt == 0L) firstPictureAt = System.currentTimeMillis()
            }

            override fun onTracksChanged(tracks: Tracks) {
                quality = StreamQuality.of(tracks, player.audioFormat, player.videoFormat)
            }

            override fun onPlayerError(error: PlaybackException) {
                // Debug builds only (release builds strip logging): the error type, never the address.
                if (BuildConfig.DEBUG) Log.d("Hew7TV.play", "error ${error.errorCodeName} ${error.cause?.javaClass?.simpleName}")
                val blocked = generateSequence(error as Throwable) { it.cause }.filterIsInstance<PolicyBlocked>().firstOrNull()
                if (blocked == null && tunnel) {
                    // Some streams don't work tunnelled on some TVs: try once more the ordinary way.
                    resumeAt = player.currentPosition
                    tunnel = false
                    return
                }
                // Smart Auto: another version of the title, before giving up.
                if (blocked == null && nextVersion()) return
                // The address didn't say what the stream is, and it wasn't a plain file: try HLS, then DASH.
                val nextType = if (blocked == null) nextStreamType(error, forcedType) else null
                if (nextType != null) {
                    forcedType = nextType
                    resumeAt = player.currentPosition
                    return
                }
                problemDetail = technicalReason(error)
                if (blocked == null && !isUnsupportedFormat(error) && repo.nextServer(serverTries)) {
                    // A package moves on to its next server and carries on from the same moment.
                    serverTries++
                    resumeAt = player.currentPosition
                    policyVersion++
                    return
                }
                problem = when {
                    blocked?.error == ProviderError.NOT_ENCRYPTED -> PlayProblem.NOT_ENCRYPTED
                    blocked?.error == ProviderError.INVALID_ADDRESS -> PlayProblem.BAD_ADDRESS
                    blocked != null -> PlayProblem.BLOCKED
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
            record()
            player.removeAnalyticsListener(audioFormats)
            player.removeListener(listener)
            player.release()
        }
    }

    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // Home, or another app, pauses the film where it is and saves the place; coming back finds it
    // paused there, with the bar showing.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && player.playWhenReady) {
                record()
                player.playWhenReady = false
                playing = false
                showBar = true
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }


    // Watchdog for tunnelled playback: sound playing but no picture a few seconds after the stream is
    // ready (the decoder stalled). Tunnelled playback then stays off for the rest of this viewing.
    LaunchedEffect(player, index, buffering, pictureShown, quality) {
        if (!tunnelled || buffering || pictureShown || quality.video.isEmpty() || problem != null) return@LaunchedEffect
        delay(4000)
        if (!pictureShown && player.isPlaying) {
            resumeAt = player.currentPosition
            tunnel = false
        }
    }

    LaunchedEffect(player, index, forcedType, versionAt) {
        pictureShown = false
        // A recording or download on this device plays from its file.
        (item.locator as? dev.hew7.tv.core.provider.StreamLocator.Recorded)?.let { rec ->
            problem = null
            val file = dev.hew7.tv.record.FileRecorder.fileOf(rec.id)
            if (file == null) { problem = PlayProblem.UNAVAILABLE; return@LaunchedEffect }
            if (!loadOrReport(player, MediaItem.fromUri(android.net.Uri.fromFile(file)), resumeAt.coerceAtLeast(0))) { problem = PlayProblem.UNSUPPORTED; return@LaunchedEffect }
            player.playWhenReady = true
            return@LaunchedEffect
        }
        // A title with several versions (a portal's files): the best one for this TV and connection first.
        if (versions.isEmpty() && versionAt == 0) {
            val found = repo.versions(item.locator)
            if (found.size > 1) versions = repo.orderVersions(found, DeviceAbilities.of(context))
        }
        val url = versions.getOrNull(versionAt)?.let { repo.versionAddress(it) } ?: repo.streamAddress(item.locator, "ts")
        problem = null
        problemDetail = null
        quality = StreamQuality.NONE
        position = 0
        duration = 0
        if (url == null) {
            problem = PlayProblem.UNAVAILABLE
            return@LaunchedEffect
        }
        origin.set(url.host)
        val media = MediaItem.Builder().setUri(url.full()).streamType(url.path, forcedType).build()
        if (!loadOrReport(player, media, resumeAt.coerceAtLeast(0))) {
            problem = PlayProblem.UNSUPPORTED
            return@LaunchedEffect
        }
        player.playWhenReady = true
    }

    // Position for the bar, and a resume point every 15 seconds.
    LaunchedEffect(player) {
        var ticks = 0
        while (true) {
            delay(500)
            position = player.currentPosition.coerceAtLeast(0)
            if (player.duration > 0) duration = player.duration
            assist.tick(position, System.currentTimeMillis())
            if (++ticks % 30 == 0 && player.isPlaying) {
                record()
                // How fast video arrives from this provider, for Smart Auto's next choice.
                currentSpeed?.downloadBps?.let(repo::noteSpeed)
            }
        }
    }

    // On the TV's hardware path, no picture within a few seconds of starting: the ordinary way instead
    // (for the rest of this viewing), well before the video would be given up on.
    LaunchedEffect(player, index, forcedType) {
        if (!tunnelled) return@LaunchedEffect
        delay(NO_PICTURE_MS)
        if (!pictureShown && mayShowPicture(quality) && problem == null) { resumeAt = player.currentPosition; tunnel = false }
    }

    // Smart Auto: a version that shows no picture soon is skipped for the next best.
    LaunchedEffect(player, index, forcedType, versionAt) {
        if (versions.size < 2) return@LaunchedEffect
        delay(VERSION_START_MS)
        if (!pictureShown && problem == null) nextVersion()
    }

    LaunchedEffect(buffering, index) {
        if (!buffering) return@LaunchedEffect
        delay(30_000)
        // Never started: another version, else once more without Blu-ray DTS (it may be waiting for a
        // "sound" track that isn't one).
        if (buffering && problem == null && !nextVersion()) { if (blurayDts) blurayDts = false else problem = PlayProblem.UNAVAILABLE }
    }

    LaunchedEffect(lastInput, showBar, playing) {
        if (!showBar || !playing) return@LaunchedEffect
        val hide = osdHideMs()
        delay(hide)
        if (System.currentTimeMillis() - lastInput >= hide - 100) showBar = false
    }

    BackHandler { onExit() }
    SleepTimerEffect(sleep) { onExit() }
    // Kept when the player is rebuilt (another episode, a retry).
    LaunchedEffect(player, playSpeed) { player.setPlaybackSpeed(playSpeed.rate) }
    val touch = rememberPlayerTouch()

    // A direct skip shows only the slim seek bar, not the whole info card (unless that's already up).
    val flash = remember { SeekFlash() }

    val offer = assist.offer(position, duration)
    fun takeOffer() {
        when (assist.offer(position, duration)) {
            EpisodeAssist.Offer.SKIP_INTRO -> assist.introEndMs?.let { player.seekTo(it); position = it }
            EpisodeAssist.Offer.NEXT -> { record(); resumeAt = 0; index++; showBar = true }
            null -> Unit
        }
    }

    fun seekBy(ms: Long) {
        val target = (player.currentPosition + ms).coerceIn(0, (player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE) - 1000)
        assist.jumped(player.currentPosition, target, System.currentTimeMillis())
        player.seekTo(target)
        position = target
        if (!showBar) flash.jumped(ms)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Touch (a phone): a tap shows or hides the bar; the buttons and timeline do what the keys do.
            .playerGestures(
                touch,
                PlayerGestureActions(
                    onTap = { lastInput = System.currentTimeMillis(); showBar = !showBar },
                    onPlayPause = {
                        player.playWhenReady = !player.playWhenReady
                        playing = player.playWhenReady
                        if (!playing) record()
                        showBar = true
                    },
                    onStep = { seekBy(it * 10_000L) },
                    onOptions = { if (problem == null) menuOpen = true },
                    onBack = onExit,
                    seek = SeekActions(
                        position = { player.currentPosition.coerceAtLeast(0) },
                        duration = { player.duration.takeIf { it > 0 } ?: 0L },
                        seekTo = { target ->
                            val jump = target - player.currentPosition
                            player.seekTo(target)
                            position = target
                            if (!showBar) flash.jumped(jump)
                        },
                        preview = { jump, at -> if (!showBar) flash.preview(jump, at) },
                    ),
                ),
                onWake = { lastInput = System.currentTimeMillis(); showBar = true },
                onInput = { lastInput = System.currentTimeMillis() },
            )
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || problem != null || menuOpen) return@onKeyEvent false
                lastInput = System.currentTimeMillis()
                when (e.key) {
                    Key.DirectionLeft, Key.MediaRewind -> { seekBy(-10_000); true }
                    Key.DirectionRight, Key.MediaFastForward -> { seekBy(30_000); true }
                    Key.DirectionUp -> { showBar = !showBar; true }
                    Key.DirectionDown, Key.Menu -> { menuOpen = true; true }
                    // With the bar hidden, OK presses Skip Intro / Next Episode when it shows.
                    Key.DirectionCenter, Key.Enter -> if (!showBar && playing && offer != null) { takeOffer(); true } else {
                        player.playWhenReady = !player.playWhenReady
                        playing = player.playWhenReady
                        if (!playing) record()
                        showBar = true
                        true
                    }
                    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> {
                        player.playWhenReady = !player.playWhenReady
                        playing = player.playWhenReady
                        if (!playing) record()
                        showBar = true
                        true
                    }
                    else -> false
                }
            },
    ) {
        VideoFrame(player, shape)
        Subtitles(player, subtitleSize, Modifier)
        // In the phone's small floating window, only the picture (and subtitles).
        if (Pip.active) return@Box
        if (buffering && problem == null) {
            dev.hew7.tv.ui.LoadingGear(Modifier.align(Alignment.Center), size = 72.dp, color = androidx.compose.ui.graphics.Color(0xFFB79CFF))
        }
        OsdVisibility((showBar || !playing) && problem == null && !menuOpen, Alignment.TopEnd) { OsdClock() }
        if (Pointer.active) OsdVisibility((showBar || !playing) && problem == null && !menuOpen, Alignment.TopStart) {
            ControlRow(onBack = onExit) {
                ControlButton(Icons.previous, { seekBy(-10_000) })
                ControlButton(if (playing) Icons.pause else Icons.play, {
                    player.playWhenReady = !player.playWhenReady
                    playing = player.playWhenReady
                    if (!playing) record()
                })
                ControlButton(Icons.next, { seekBy(30_000) })
                ControlButton(Icons.settings, { menuOpen = true })
                ControlButton(Icons.lock, { touch.lock(); showBar = false })
            }
        }
        OsdVisibility((showBar || !playing) && problem == null && !menuOpen, Alignment.BottomCenter) {
            SeekBar(item, position, duration, playing, quality, speed, images, Modifier) { target ->
                lastInput = System.currentTimeMillis()
                player.seekTo(target)
                position = target
            }
        }
        offer?.takeIf { !showBar && playing && problem == null && !menuOpen }?.let {
            EpisodePill(it, ((duration - position) / 1000).coerceAtLeast(0), Modifier.align(Alignment.BottomEnd), ::takeOffer)
        }
        val shownAt = flash.at ?: position
        SeekFlashBar(flash, !(showBar || !playing) && problem == null && !menuOpen, clock(shownAt),
            if (duration > 0) shownAt.toFloat() / duration else null, if (duration > 0) clock(duration) else "")
        if (menuOpen && problem == null) {
            PlayerMenu(
                player, repo.settings, shape,
                onShape = { shape = it; repo.settings.setPictureShape(shapeKey, it.takeIf { s -> s != PictureShape.FIT }?.name) },
                subtitleSize = subtitleSize,
                onSubtitleSize = { subtitleSize = it },
                onClose = { menuOpen = false },
                speed = playSpeed,
                onSpeed = { playSpeed = it },
                sleep = sleep,
                onSleep = { sleep = it },
                nerd = quality.nerd + sound + (speed?.nerdLines() ?: emptyList()),
                sync = sync,
                // The TV's own hardware path (tunnelled) keeps sound and picture together itself: off while
                // shifted, carrying on from the same place.
                onAudioSync = { if (it != AvDelay.NONE && tunnelled) { resumeAt = player.currentPosition; tunnel = false } },
                // Turning sync on or off rebuilds the player: it carries on from the same place.
                onSyncRebuild = { resumeAt = player.currentPosition },
                versions = versions.map { it.label },
                versionAt = versionAt,
                versionAuto = !versionPicked,
                onVersion = { i ->
                    if (i != versionAt) {
                        // Picked by hand: this kind of version comes first next time with this provider.
                        repo.noteVersion(versions[i], +1)
                        versionPicked = true
                        resumeAt = player.currentPosition
                        stalls = 0
                        versionAt = i
                    }
                },
            )
        }
        PlayerTouchOverlay(touch)
        when (problem) {
            PlayProblem.NOT_ENCRYPTED -> ProblemPanel(
                title = tr("This video isn't encrypted"),
                body = tr("It comes over plain http, so what you watch (and, with some providers, your login) ") +
                    tr("could be seen by others on the network. Allow it only if your provider offers nothing else."),
                primary = tr("Go Back") to onExit,
                secondary = tr("Allow unencrypted video for this provider") to {
                    repo.allowInsecureMedia()
                    resumeAt = position
                    policyVersion++
                },
            )
            PlayProblem.BLOCKED -> ProblemPanel(
                title = tr("This video was blocked"),
                body = tr("It tried to send the {} to an address on your home network, which an internet provider never needs to do.", Device.noun),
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
                title = tr("This {} can't play this video's format", Device.noun),
                body = tr("The video arrived, but it's encoded in a format this {}'s player doesn't support. ", Device.noun) +
                    tr("Your provider may offer another version of it."),
                detail = problemDetail,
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

@Composable
private fun SeekBar(item: PlayItem, position: Long, duration: Long, playing: Boolean, quality: StreamQuality, speed: NetworkSpeed?, images: ImageLoader, modifier: Modifier, onSeek: (Long) -> Unit) {
    OsdCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Poster(item.title, item.image, images, Modifier.size(width = 32.dp, height = 48.dp))
            Column(Modifier.weight(1f)) {
                item.subtitle?.let { Text(it, color = Tokens.Muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Text(item.title, color = Tokens.Text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (duration > 0) Text(clock((duration - position).coerceAtLeast(0)) + " left", color = Tokens.Muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Badges(quality, speed)
        // With touch, the timeline jumps where it's tapped.
        if (Pointer.active) SeekLine(position, duration, onSeek)
        else OsdProgress(clock(position), if (duration > 0) position.toFloat() / duration else 0f, if (duration > 0) clock(duration) else "–:–")
        OsdKeys(!playing, "OK" to "Pause", "◀ ▶" to "−10 s / +30 s", "▼" to "Options", "Back" to "Leave")
    }
}


/** Smart Auto: how long a version gets to show its picture, and how long after it a stall counts. */
private const val VERSION_START_MS = 12_000L
private const val STALL_WINDOW_MS = 60_000L
