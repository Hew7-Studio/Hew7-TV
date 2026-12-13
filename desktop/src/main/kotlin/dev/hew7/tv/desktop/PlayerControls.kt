package dev.hew7.tv.desktop

import androidx.compose.foundation.focusable
import dev.hew7.tv.player.NerdList
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.player.ControlButton
import dev.hew7.tv.player.ControlRow
import dev.hew7.tv.player.SeekLine

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import dev.hew7.tv.ui.KeyHints
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.SidePanel
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.player.PictureShape
import dev.hew7.tv.player.AvDelay
import dev.hew7.tv.player.PlaySpeed
import dev.hew7.tv.player.SleepTimer
import dev.hew7.tv.player.SleepTimerEffect
import dev.hew7.tv.player.SubtitleSize
import dev.hew7.tv.player.StreamQuality
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.LineIcon
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

/*
 * What the Windows players add for a mouse or touch: the pointer wakes the info bar, a click or tap on
 * the picture shows or hides it, a right-click opens the options; buttons for everything the keys do;
 * the picture covers the whole screen (taskbar too) and the pointer hides with the bar.
 */

/**
 * Almost-clear: libmpv's picture shows through, but the window still takes the pointer (a fully clear
 * pixel would let clicks fall through to the video window behind).
 */
internal val VideoHole = androidx.compose.ui.graphics.Color(0x01000000)

/** No pointer at all, while the info bar is hidden over the picture. */
internal val HiddenPointer: PointerIcon = PointerIcon(
    Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "none"),
)

/** While a player is open, it covers the whole screen (over the taskbar) when the window is maximised. */
@Composable
internal fun PlayerFullScreen() {
    DisposableEffect(Unit) {
        PlayerWindow.fullScreen(true)
        onDispose { PlayerWindow.fullScreen(false) }
    }
}

/** A page of the options menu. */
private enum class OptionsPage(private val titleEn: String) {
    MAIN("Options"), SOUND("Sound"), SUBTITLES("Subtitles"), SHAPE("Picture Shape"), VERSION("Version"),
    SUBTITLE_SIZE("Subtitle Size"), SPEED("Playback Speed"), SOUND_DELAY("Audio Sync"), SUBTITLE_DELAY("Subtitle Sync"), SLEEP("Sleep Timer"), RECORD("Record"), MULTI("Multi-view"), STATS("Stats for Nerds"),;

    val title: String get() = tr(titleEn)
}

/** The player's extra choices while it's open: speed (films and episodes), timing and the sleep timer. */
internal class PlayerTuning {
    var speed by mutableStateOf(PlaySpeed.NORMAL)
    var soundDelay by mutableStateOf(AvDelay.NONE)
    var subtitleDelay by mutableStateOf(AvDelay.NONE)
    var sleep by mutableStateOf(SleepTimer.OFF)
    var subtitleSize by mutableStateOf(SubtitleSize.MEDIUM)
    /** Save the language picked, so the next videos start in it (codes like "en"; null subtitles means off). */
    var saveAudio: (String?) -> Unit = {}
    var saveSubtitles: (String?) -> Unit = {}
}

/**
 * A player's [PlayerTuning], applied to [engine] as it changes (and again when the engine changes).
 * [vod]: speed applies to films and episodes only; live TV plays at its own pace. [onSleep] runs
 * when the sleep timer runs out.
 */
@Composable
internal fun rememberTuning(
    engine: PlaybackEngine,
    vod: Boolean,
    subtitleSize: SubtitleSize,
    onSubtitleSize: (SubtitleSize) -> Unit,
    onSleep: () -> Unit,
): PlayerTuning {
    val t = remember { PlayerTuning().also { it.subtitleSize = subtitleSize } }
    LaunchedEffect(engine, t.subtitleSize) {
        engine.setSubtitleSize(t.subtitleSize.sp)
        onSubtitleSize(t.subtitleSize)
    }
    LaunchedEffect(engine, t.speed) { if (vod) engine.setSpeed(t.speed.rate) }
    LaunchedEffect(engine, t.soundDelay) { engine.setAudioDelay(t.soundDelay.ms) }
    LaunchedEffect(engine, t.subtitleDelay) { engine.setSubtitleDelay(t.subtitleDelay.ms) }
    SleepTimerEffect(t.sleep, onSleep)
    return t
}

/** One choice on a page; the one in use has a tick. */
private class Choice(val label: String, val selected: Boolean, val pick: () -> Unit)

/** A title's versions (Smart Auto): their names, the one playing, whether Auto chose it, and how to pick another. */
internal class VersionChoices(val labels: List<String>, val at: Int, val auto: Boolean, val pick: (Int) -> Unit)

/** Live TV's Record row: what it's doing now ([state]) and what can be chosen. */
internal class RecordChoices(val state: String, val open: () -> Unit)

/**
 * The player's options, laid out as on the TV: Hew7's glass side panel, one row per setting (its
 * name, and what it's set to underneath) that opens a list to choose from, and what the stream
 * carries as plain information at the bottom. Opened with the down key, the gear button or a
 * right-click; Esc goes back a page, then closes; a click outside the panel closes it.
 */
@Composable
internal fun BoxScope.PlayerOptions(engine: PlaybackEngine, shape: PictureShape, onShape: (PictureShape) -> Unit, tuning: PlayerTuning, vod: Boolean, onClose: () -> Unit, record: RecordChoices? = null, onMultiView: (() -> Unit)? = null, versions: VersionChoices? = null) {
    var page by remember { mutableStateOf(OptionsPage.MAIN) }
    var last by remember { mutableStateOf(OptionsPage.SOUND) }
    val rows = remember { OptionsPage.entries.associateWith { FocusRequester() } }
    val list = remember { FocusRequester() }
    LaunchedEffect(page) {
        delay(60)
        runCatching { if (page == OptionsPage.MAIN) rows.getValue(last).requestFocus() else list.requestFocus() }
    }
    BackHandler { if (page == OptionsPage.MAIN) onClose() else page = OptionsPage.MAIN }

    val sounds = engine.soundTracks
    val sound = sounds.firstOrNull { it.stream == engine.soundTrack }
    val soundChoices = sounds.map { t -> Choice(t.label, t == sound) { engine.chooseSound(t.stream); t.lang?.let(tuning.saveAudio) } }
    val subs = engine.subtitleTracks
    val sub = subs.firstOrNull { it.stream == engine.subtitleTrack }
    val subtitleChoices = listOf(Choice(tr("Off"), sub == null) { engine.chooseSubtitle(-1); tuning.saveSubtitles(null) }) +
        subs.map { t -> Choice(t.label, t == sub) { engine.chooseSubtitle(t.stream); tuning.saveSubtitles(t.lang ?: "und") } }
    val shapeChoices = PictureShape.entries.map { s -> Choice(s.label, s == shape) { onShape(s) } }
    val speedChoices = PlaySpeed.entries.map { s -> Choice(s.label, s == tuning.speed) { tuning.speed = s } }
    val soundDelayChoices = AvDelay.entries.map { d -> Choice(d.label, d == tuning.soundDelay) { tuning.soundDelay = d } }
    val subtitleDelayChoices = AvDelay.entries.map { d -> Choice(d.label, d == tuning.subtitleDelay) { tuning.subtitleDelay = d } }
    val sleepChoices = SleepTimer.entries.map { t -> Choice(t.label, t == tuning.sleep) { tuning.sleep = t } }
    val sizeChoices = SubtitleSize.entries.map { z -> Choice(z.label, z == tuning.subtitleSize) { tuning.subtitleSize = z } }
    val versionChoices = versions?.labels.orEmpty().mapIndexed { i, l -> Choice(l, i == versions?.at) { versions?.pick?.invoke(i) } }

    SidePanel(page.title, onDismiss = onClose) {
        when (page) {
            OptionsPage.MAIN -> {
                Column(
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MenuRow(rows, OptionsPage.SOUND, sound?.label ?: tr("Main")) { last = it; page = it }
                    MenuRow(rows, OptionsPage.SUBTITLES, if (subs.isEmpty()) tr("None in this video") else sub?.label ?: tr("Off")) { last = it; page = it }
                    if (engine.canTune && subs.isNotEmpty()) MenuRow(rows, OptionsPage.SUBTITLE_SIZE, tuning.subtitleSize.label) { last = it; page = it }
                    MenuRow(rows, OptionsPage.SHAPE, shape.label) { last = it; page = it }
                    if (versions != null && versions.labels.size > 1) MenuRow(rows, OptionsPage.VERSION, (if (versions.auto) tr("Auto · ") else "") + versions.labels.getOrElse(versions.at) { "" }) { last = it; page = it }
                    if (vod && engine.canTune) MenuRow(rows, OptionsPage.SPEED, tuning.speed.label) { last = it; page = it }
                    if (engine.canTune) MenuRow(rows, OptionsPage.SOUND_DELAY, tuning.soundDelay.label) { last = it; page = it }
                    if (engine.canTune && subs.isNotEmpty()) MenuRow(rows, OptionsPage.SUBTITLE_DELAY, tuning.subtitleDelay.label) { last = it; page = it }
                    MenuRow(rows, OptionsPage.SLEEP, if (tuning.sleep == SleepTimer.OFF) tr("Off") else tr("Stops after ") + tuning.sleep.label) { last = it; page = it }
                    if (record != null) MenuRow(rows, OptionsPage.RECORD, record.state) { record.open() }
                    if (onMultiView != null) MenuRow(rows, OptionsPage.MULTI, tr("Up to 4 channels at once")) { onMultiView() }
                    MenuRow(rows, OptionsPage.STATS, tr("Every detail of what's playing")) { last = it; page = it }
                }
                Spacer(Modifier.height(12.dp))
                KeyHints("Enter" to "Change", "Esc" to "Close")
            }
            OptionsPage.STATS -> {
                Column(Modifier.fillMaxWidth().weight(1f).focusRequester(list).focusable().verticalScroll(rememberScrollState())) {
                    NerdList(engine.quality.nerd)
                }
                KeyHints("Esc" to "Options")
            }
            else -> {
                val choices = when (page) {
                    OptionsPage.SOUND -> soundChoices
                    OptionsPage.SUBTITLES -> subtitleChoices
                    OptionsPage.SHAPE -> shapeChoices
                    OptionsPage.VERSION -> versionChoices
                    OptionsPage.SUBTITLE_SIZE -> sizeChoices
                    OptionsPage.SPEED -> speedChoices
                    OptionsPage.SOUND_DELAY -> soundDelayChoices
                    OptionsPage.SUBTITLE_DELAY -> subtitleDelayChoices
                    OptionsPage.SLEEP -> sleepChoices
                    OptionsPage.RECORD, OptionsPage.STATS, OptionsPage.MULTI -> emptyList()
                    OptionsPage.MAIN -> emptyList()
                }
                if (choices.isEmpty()) Text(tr("This video has only its main sound."), color = Tokens.Muted, fontSize = 11.sp)
                LazyColumn(Modifier.fillMaxWidth().weight(1f).focusRequester(list).focusGroup(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    items(choices) { c -> ChoiceRow(c) { c.pick(); page = OptionsPage.MAIN } }
                }
                KeyHints("Enter" to "Choose", "Esc" to "Options")
            }
        }
    }
}

@Composable
private fun MenuRow(rows: Map<OptionsPage, FocusRequester>, page: OptionsPage, value: String, open: (OptionsPage) -> Unit) {
    Surface(
        onClick = { open(page) },
        modifier = Modifier.fillMaxWidth().height(46.dp).focusRequester(rows.getValue(page)),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(13.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface2, contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(page.title, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Text(value, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(0.72f))
            }
            Text("›", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.alpha(0.6f).padding(start = 8.dp))
        }
    }
}

@Composable
private fun ChoiceRow(c: Choice, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(40.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(11.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (c.selected) Tokens.Surface2 else Color.Transparent, contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(c.label, fontSize = 12.sp, fontWeight = if (c.selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (c.selected) Box(Modifier.padding(start = 8.dp)) { LineIcon(Icons.check, 13.dp) }
        }
    }
}

