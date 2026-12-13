package dev.hew7.tv.player

import kotlinx.coroutines.launch
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.focusable
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.data.AppSettings
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.KeyHints
import dev.hew7.tv.ui.LineIcon
import dev.hew7.tv.ui.SidePanel
import dev.hew7.tv.ui.Tokens

/** The video, sized to [shape]. (A surface view stretches frames to its own size, so its size is the shape.) */
@OptIn(UnstableApi::class)
@Composable
fun VideoFrame(player: Player, shape: PictureShape) {
    var ratio by remember(player) { mutableFloatStateOf(ratioOf(player.videoSize)) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) { ratio = ratioOf(videoSize) }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val screen = maxWidth / maxHeight
        val target = when (shape) {
            PictureShape.FIT -> ratio
            PictureShape.WIDE -> 16f / 9f
            PictureShape.STANDARD -> 4f / 3f
            PictureShape.FILL, PictureShape.STRETCH -> 0f
        }
        val (w, h) = when {
            shape == PictureShape.FILL && ratio > 0f ->
                // Covers the screen; the overflow is cut off at the screen's edges.
                if (ratio > screen) maxHeight * ratio to maxHeight else maxWidth to maxWidth / ratio
            target > 0f -> if (target > screen) maxWidth to maxWidth / target else maxHeight * target to maxHeight
            else -> maxWidth to maxHeight
        }
        PlayerSurface(player = player, surfaceType = SURFACE_TYPE_SURFACE_VIEW, modifier = Modifier.requiredSize(w, h))
    }
}

private fun ratioOf(v: VideoSize): Float = if (v.width > 0 && v.height > 0) v.width * v.pixelWidthHeightRatio / v.height else 0f

/** Subtitles, drawn here from the player's cues: text in a dark box, picture subtitles as they come. */
@OptIn(UnstableApi::class)
@Composable
fun Subtitles(player: Player, size: SubtitleSize, modifier: Modifier) {
    var cues by remember(player) { mutableStateOf<List<Cue>>(emptyList()) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) { cues = cueGroup.cues }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    if (cues.isEmpty()) return
    BoxWithConstraints(modifier.fillMaxSize()) {
        val screenWidth = maxWidth
        Column(Modifier.align(Alignment.BottomCenter).then(SubtitlePadding), horizontalAlignment = Alignment.CenterHorizontally) {
            for (cue in cues.take(MAX_CUES)) {
                val bitmap = cue.bitmap
                val text = cue.text
                when {
                    bitmap != null -> {
                        val width = screenWidth * (if (cue.size > 0f && cue.size <= 1f) cue.size else 0.6f)
                        Image(bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.width(width))
                    }
                    !text.isNullOrBlank() -> SubtitleCue(text.toString(), size)
                }
            }
        }
    }
}

private const val MAX_CUES = 4

/**
 * What actually happens to the sound, reported by the player once its audio output is set up:
 * Dolby or DTS sent on untouched, or decoded to normal sound on this TV.
 */
@OptIn(UnstableApi::class)
@Composable
fun rememberSoundOutput(player: ExoPlayer): List<NerdLine> {
    var lines by remember(player) { mutableStateOf<List<NerdLine>>(emptyList()) }
    DisposableEffect(player) {
        // Set when Hew7 TV's own FFmpeg decoder handles the sound (the TV and soundbar couldn't).
        var software = false
        var videoDecoder: String? = null
        var audioDecoder: String? = null
        var output: String? = null
        var tunnelled = false
        var dropped = 0
        fun publish() {
            lines = buildList {
                videoDecoder?.let { add(NerdLine("Playback", "Video decoder", it)) }
                audioDecoder?.let { add(NerdLine("Playback", "Audio decoder", it)) }
                output?.let { add(NerdLine("Playback", "Sound output", it)) }
                add(NerdLine("Playback", "Playback path", if (tunnelled) tr("Tunnelled (TV hardware)") else tr("Standard")))
                add(NerdLine("Playback", "Dropped frames", dropped.toString()))
            }
        }
        val listener = object : AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                videoDecoder = decoderName.take(80); publish()
            }

            override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                software = decoderName.startsWith("ffmpeg", ignoreCase = true)
                audioDecoder = decoderName.take(80); publish()
            }

            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                dropped += droppedFrames; publish()
            }

            override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, config: AudioSink.AudioTrackConfig) {
                output = when {
                    !Util.isEncodingLinearPcm(config.encoding) -> tr("Passthrough to TV or soundbar")
                    software -> tr("Decoded by Hew7 TV")
                    else -> tr("Decoded by this TV")
                }
                tunnelled = config.tunneling
                publish()
            }
        }
        player.addAnalyticsListener(listener)
        onDispose { player.removeAnalyticsListener(listener) }
    }
    return lines
}

/** A choice in the menu; [playable] is false for a track the TV can't decode (listed, so you know it's there). */
private class Option(val label: String, val selected: Boolean, val playable: Boolean = true, val pick: () -> Unit)

private enum class MenuPage(private val titleEn: String) { MAIN("Options"), AUDIO("Audio"), AUDIO_SYNC("Audio Sync"), SUBTITLES("Subtitles"), SUBTITLE_SYNC("Subtitle Sync"), SIZE("Subtitle Size"), SHAPE("Picture Shape"), QUALITY("Quality"), VERSION("Version"), SPEED("Playback Speed"), SLEEP("Sleep Timer"), RECORD("Record"), MULTI("Multi-view"), STATS("Stats for Nerds");

    val title: String get() = tr(titleEn)
}

/**
 * The player's options: audio track, subtitles and their size, picture shape and quality. Picked
 * languages become the preferred ones for later videos; the shape is kept for this title.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerMenu(
    player: ExoPlayer,
    settings: AppSettings,
    shape: PictureShape,
    onShape: (PictureShape) -> Unit,
    subtitleSize: SubtitleSize,
    onSubtitleSize: (SubtitleSize) -> Unit,
    onClose: () -> Unit,
    /** Films and episodes only (null for live TV, which plays at its own pace). */
    speed: PlaySpeed? = null,
    onSpeed: (PlaySpeed) -> Unit = {},
    sleep: SleepTimer = SleepTimer.OFF,
    onSleep: (SleepTimer) -> Unit = {},
    /** Every detail of what's playing, for Stats for Nerds. */
    nerd: List<NerdLine> = emptyList(),
    /** Live TV where this device records: what the Record row says, and what opens the Record panel. */
    recordState: String? = null,
    onRecord: () -> Unit = {},
    /** Two channels at once, where this device and the provider's plan allow it. */
    onMultiView: (() -> Unit)? = null,
    /** Audio Sync and Subtitle Sync; [onAudioSync] is told of a new Audio Sync choice. */
    sync: AvSync? = null,
    onAudioSync: (AvDelay) -> Unit = {},
    /** Called just before a choice turns sync on or off, which rebuilds the player. */
    onSyncRebuild: () -> Unit = {},
    /** A title's versions (Smart Auto), the one playing, whether Auto chose it, and how to pick another. */
    versions: List<String> = emptyList(),
    versionAt: Int = 0,
    versionAuto: Boolean = true,
    onVersion: (Int) -> Unit = {},
) {
    var page by remember { mutableStateOf(MenuPage.MAIN) }
    var last by remember { mutableStateOf(MenuPage.AUDIO) }
    // Bumped when tracks change, so the lists follow what the player now plays.
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { version++ }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val rows = remember { MenuPage.entries.associateWith { FocusRequester() } }
    val list = remember { FocusRequester() }
    LaunchedEffect(page) {
        kotlinx.coroutines.delay(60)
        runCatching { if (page == MenuPage.MAIN) rows.getValue(last).requestFocus() else list.requestFocus() }
    }
    BackHandler { if (page == MenuPage.MAIN) onClose() else page = MenuPage.MAIN }

    val tracks = if (version >= 0) player.currentTracks else player.currentTracks
    fun options(type: Int): List<Option> = buildList {
        for (group in tracks.groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) {
                // Audio the TV can't play is still listed (marked), so a "multi audio" file never looks like it has one track.
                val playable = group.isTrackSupported(i)
                if (!playable && type != C.TRACK_TYPE_AUDIO) continue
                val f = group.getTrackFormat(i)
                val name = f.language?.let(StreamQuality::languageName) ?: f.label ?: tr("Track {}", size + 1)
                val label = when (type) {
                    C.TRACK_TYPE_AUDIO -> (listOf(name) + StreamQuality.describeAudio(f) + listOfNotNull(tr("this TV can't play it").takeIf { !playable })).joinToString(" · ")
                    C.TRACK_TYPE_TEXT -> name + if (f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) " · forced" else ""
                    else -> (if (f.height > 0) "${f.height}p" else name) + if (f.bitrate > 0) tr(" · %.1f Mbps").format(f.bitrate / 1_000_000f) else ""
                }
                add(Option(label, group.isTrackSelected(i), playable) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(type, false)
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                        .build()
                    when (type) {
                        C.TRACK_TYPE_AUDIO -> settings.audioLanguage = f.language
                        C.TRACK_TYPE_TEXT -> settings.subtitleLanguage = f.language ?: "und"
                    }
                })
            }
        }
    }
    val audio = options(C.TRACK_TYPE_AUDIO)
    val textTracks = options(C.TRACK_TYPE_TEXT)
    val textOff = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) || textTracks.none { it.selected }
    val subtitles = listOf(Option(tr("Off"), textOff) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        settings.subtitleLanguage = null
    }) + textTracks.map { Option(it.label, it.selected && !textOff, pick = it.pick) }
    val videoTracks = options(C.TRACK_TYPE_VIDEO)
    val autoQuality = player.trackSelectionParameters.overrides.keys.none { it.type == C.TRACK_TYPE_VIDEO }
    val quality = listOf(Option(tr("Automatic"), autoQuality) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
    }) + videoTracks.map { Option(it.label, it.selected && !autoQuality, pick = it.pick) }

    SidePanel(page.title, onDismiss = onClose) {
        when (page) {
            MenuPage.MAIN -> {
                // Scrolls when the rows don't all fit; the padding leaves room for a highlighted row's grow.
                Column(
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MenuRow(rows, MenuPage.AUDIO, audio.firstOrNull { it.selected }?.label ?: if (audio.isEmpty()) tr("None") else "—") { last = it; page = it }
                    if (sync != null && audio.isNotEmpty()) MenuRow(rows, MenuPage.AUDIO_SYNC, sync.audio.label) { last = it; page = it }
                    MenuRow(rows, MenuPage.SUBTITLES, (subtitles.firstOrNull { it.selected }?.label ?: tr("Off")) +
                        if (textTracks.isEmpty()) tr(" · none in this video") else "") { last = it; page = it }
                    if (sync != null && !textOff) MenuRow(rows, MenuPage.SUBTITLE_SYNC, sync.subtitles.label) { last = it; page = it }
                    MenuRow(rows, MenuPage.SIZE, subtitleSize.label) { last = it; page = it }
                    MenuRow(rows, MenuPage.SHAPE, shape.label) { last = it; page = it }
                    MenuRow(rows, MenuPage.QUALITY, if (videoTracks.size <= 1) tr("Only one version") else quality.first { it.selected }.label) { last = it; page = it }
                    if (versions.size > 1) MenuRow(rows, MenuPage.VERSION, (if (versionAuto) tr("Auto · ") else "") + versions.getOrElse(versionAt) { "" }) { last = it; page = it }
                    if (speed != null) MenuRow(rows, MenuPage.SPEED, speed.label) { last = it; page = it }
                    MenuRow(rows, MenuPage.SLEEP, if (sleep == SleepTimer.OFF) tr("Off") else tr("Stops after ") + sleep.label) { last = it; page = it }
                    if (recordState != null) MenuRow(rows, MenuPage.RECORD, recordState) { onRecord() }
                    if (onMultiView != null) MenuRow(rows, MenuPage.MULTI, tr("Two channels side by side")) { onMultiView() }
                    MenuRow(rows, MenuPage.STATS, tr("Every detail of what's playing")) { last = it; page = it }
                }
                Spacer(Modifier.height(10.dp))
                KeyHints("OK" to "Change", "Back" to "Close")
            }
            MenuPage.STATS -> {
                // Plain lines, read only: ▲ ▼ scroll them; room at the end so the last line clears the hint below.
                val scroll = rememberScrollState()
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                Column(
                    Modifier.fillMaxWidth().weight(1f).focusRequester(list).focusable()
                        .onKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                            when (e.key) {
                                Key.DirectionDown -> { scope.launch { scroll.animateScrollBy(160f) }; true }
                                Key.DirectionUp -> { scope.launch { scroll.animateScrollBy(-160f) }; true }
                                else -> false
                            }
                        }
                        .verticalScroll(scroll),
                ) {
                    NerdList(nerd)
                    Spacer(Modifier.height(16.dp))
                }
                Spacer(Modifier.height(10.dp))
                KeyHints("Back" to "Options")
            }
            else -> {
                val choices = when (page) {
                    MenuPage.AUDIO -> audio
                    MenuPage.SUBTITLES -> subtitles
                    MenuPage.SIZE -> SubtitleSize.entries.map { s -> Option(s.label, s == subtitleSize) { onSubtitleSize(s); settings.subtitleSize = s.name } }
                    MenuPage.SHAPE -> PictureShape.entries.map { s -> Option(s.label, s == shape) { onShape(s) } }
                    MenuPage.QUALITY -> quality
                    MenuPage.VERSION -> versions.mapIndexed { i, label -> Option(label, i == versionAt) { onVersion(i) } }
                    MenuPage.SPEED -> PlaySpeed.entries.map { s -> Option(s.label, s == speed) { onSpeed(s) } }
                    MenuPage.SLEEP -> SleepTimer.entries.map { t -> Option(t.label, t == sleep) { onSleep(t) } }
                    MenuPage.AUDIO_SYNC -> AvDelay.entries.map { d -> Option(d.label, d == sync?.audio) {
                        sync?.let { s -> if (s.on != (d != AvDelay.NONE || s.subtitles != AvDelay.NONE)) onSyncRebuild(); s.audio = d }
                        onAudioSync(d)
                    } }
                    MenuPage.SUBTITLE_SYNC -> AvDelay.entries.map { d -> Option(d.label, d == sync?.subtitles) {
                        sync?.let { s -> if (s.on != (d != AvDelay.NONE || s.audio != AvDelay.NONE)) onSyncRebuild(); s.subtitles = d }
                    } }
                    MenuPage.MAIN, MenuPage.STATS, MenuPage.RECORD, MenuPage.MULTI -> emptyList()
                }
                if (choices.isEmpty()) Text(tr("This video has none."), color = Tokens.Muted, fontSize = 11.sp)
                LazyColumn(Modifier.fillMaxWidth().weight(1f).focusRequester(list).focusGroup(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    itemsIndexed(choices) { _, o -> ChoiceRow(o) { if (o.playable) { o.pick(); page = MenuPage.MAIN } } }
                }
                KeyHints("OK" to "Choose", "Back" to "Options")
            }
        }
    }
}

@Composable
private fun MenuRow(rows: Map<MenuPage, FocusRequester>, page: MenuPage, value: String, open: (MenuPage) -> Unit) {
    Surface(
        onClick = { open(page) },
        modifier = Modifier.fillMaxWidth().height(46.dp).focusRequester(rows.getValue(page)),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(13.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface2, contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 13.dp), verticalArrangement = Arrangement.Center) {
            Text(page.title, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            Text(value, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(0.72f))
        }
    }
}

@Composable
private fun ChoiceRow(o: Option, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(38.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(11.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (o.selected) Tokens.Surface2 else Color.Transparent, contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(o.label, fontSize = 12.sp, fontWeight = if (o.selected) FontWeight.ExtraBold else FontWeight.SemiBold, color = if (o.playable) Color.Unspecified else Tokens.Muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (o.selected) Box(Modifier.padding(start = 8.dp)) { LineIcon(Icons.check, 13.dp) }
        }
    }
}
