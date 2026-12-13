package dev.hew7.tv.player

import androidx.compose.foundation.layout.size
import dev.hew7.tv.i18n.tr
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import dev.hew7.tv.ui.glass
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Clock
import dev.hew7.tv.ui.KeyHints
import dev.hew7.tv.ui.Motion
import dev.hew7.tv.ui.ProgressLine
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import java.util.Locale

/*
 * The parts of the players that are the same on every system: the choices in Options, what's
 * playing, and the info card's pieces. The video engine itself is each system's own.
 */

/** Why a channel or video can't play, for the problem panel. */
enum class PlayProblem { NOT_ENCRYPTED, BLOCKED, BAD_ADDRESS, UNAVAILABLE, UNSUPPORTED }

/** How Dolby and DTS sound leaves the TV. */
enum class AudioOutput(private val labelEn: String, private val detailEn: String) {
    AUTO("Automatic", "Sent untouched to the TV or soundbar when it says it can play it; otherwise turned into normal sound on the TV."),
    PASSTHROUGH("Always to soundbar", "For a soundbar or receiver that doesn't report what it plays. If a video has no sound, it can't play that format."),
    DECODE("Decode on the TV", "Always turned into normal sound here, for TV speakers or headphones."),;

    val label: String get() = tr(labelEn)
    val detail: String get() = tr(detailEn)
}

/** The shape of the picture on screen, remembered for each film, series and channel. */
enum class PictureShape(private val labelEn: String) {
    FIT("Original"), FILL("Fill Screen"), STRETCH("Stretch"), WIDE("16:9"), STANDARD("4:3");
    val label: String get() = tr(labelEn)


    companion object {
        fun of(name: String?) = entries.firstOrNull { it.name == name } ?: FIT
    }
}

enum class SubtitleSize(private val labelEn: String, val sp: Int) {
    SMALL("Small", 16), MEDIUM("Medium", 20), LARGE("Large", 26), EXTRA_LARGE("Extra Large", 32);
    val label: String get() = tr(labelEn)


    companion object {
        fun of(name: String?) = entries.firstOrNull { it.name == name } ?: MEDIUM
    }
}


/** One thing to play: a movie, or an episode of a series. */
data class PlayItem(
    /** Resume-point key: "m:<movieId>" or "e:<seriesId>:<episodeId>". */
    val key: String,
    val kind: ContentKind,
    val itemId: String,
    val episodeId: String?,
    val title: String,
    val subtitle: String?,
    val image: String?,
    val locator: StreamLocator,
)

/** 1:02:03 or 12:34. */
fun clock(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** What the stream actually carries, read from its selected tracks (not guessed from its name). */
data class StreamQuality(
    val video: List<String>,
    val audio: List<String>,
    /** The playing audio's language, if the stream names one. */
    val language: String? = null,
    val audioTracks: Int = 0,
    val subtitleTracks: Int = 0,
    /** The playing audio's language as a short code ("EN"), for its badge. */
    val languageCode: String? = null,
    /** Every detail, for Stats for Nerds. */
    val nerd: List<NerdLine> = emptyList(),
    /** How the network keeps up, where the player measures it here (the PC); the TV measures it apart. */
    val network: NetworkSpeed? = null,
) {
    companion object {
        val NONE = StreamQuality(emptyList(), emptyList())

        /** "en" or "eng" to "English"; nothing for "und" or tags this system doesn't know. */
        private val OLD_CODES = mapOf(
            "fre" to "fr", "ger" to "de", "dut" to "nl", "chi" to "zh", "cze" to "cs", "gre" to "el", "per" to "fa",
            "rum" to "ro", "slo" to "sk", "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "geo" to "ka",
            "ice" to "is", "mac" to "mk", "mao" to "mi", "may" to "ms", "tib" to "bo", "wel" to "cy",
        )

        fun languageName(tag: String): String? {
            if (tag.equals("und", ignoreCase = true) || tag.length > 12) return null
            // Video files often use the older three-letter codes ("fre", "ger"...), which Java doesn't know.
            val code = OLD_CODES[tag.lowercase()] ?: tag
            val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
            return name.takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) }
        }
    }
}

/**
 * How the network keeps up with the video, for the info card: how fast it arrives, how fast the
 * video needs it, and how far ahead the player has it. When "needs" stays above "arrives" and the
 * buffer runs down, the provider's server (or the connection to it) is too slow for this stream.
 * Counted from the bytes this app receives (Android's own count for the app; no permission needed)
 * against the stretch of video they bring in; nothing leaves the TV.
 */
class NetworkSpeed(val downloadBps: Long?, val needsBps: Long?, val aheadMs: Long)

private const val MIN_COVERED_MS = 10_000L
private const val CATCHING_UP_MS = 30_000L

/** The warning shows only once the buffer is actually running down. */
private const val LOW_MS = 15_000L

/** "Network: arrives 38 Mb/s · video needs 62 Mb/s · 12 s ahead". */

/** The light card the player's info sits in (canvas: 64/56 px from the edges, radius 40). */
@Composable
fun OsdCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 32.dp, end = 32.dp, bottom = 28.dp)
            .shadow(24.dp, RoundedCornerShape(20.dp))
            .glass(RoundedCornerShape(20.dp), Tokens.GlassStrong)
            .padding(horizontal = 21.dp, vertical = 17.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
        content = content,
    )
}

/** The red LIVE pill in the top-left corner while the info card shows. */
@Composable
fun LivePill(modifier: Modifier, behindMs: Long = 0, onGoLive: (() -> Unit)? = null) {
    // Behind live (paused or rewound): how far, and a way back to live.
    if (behindMs >= BEHIND_SHOWN_MS) {
        val s = behindMs / 1000
        val text = "−" + (if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)) +
            if (onGoLive != null) tr("  ·  Go Live") else ""
        Text(text, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp,
            modifier = modifier.padding(start = 32.dp, top = 28.dp).background(Color(0xCC0A0E18), RoundedCornerShape(50))
                .then(if (onGoLive != null) Modifier.pointerInput(onGoLive) { detectTapGestures { onGoLive() } } else Modifier)
                .padding(horizontal = 11.dp, vertical = 5.dp))
        return
    }
    Text("LIVE", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp,
        modifier = modifier.padding(start = 32.dp, top = 28.dp).background(Tokens.Live, RoundedCornerShape(50)).padding(horizontal = 11.dp, vertical = 5.dp))
}

/** Less than this behind live counts as live (streams always run a few seconds behind). */
private const val BEHIND_SHOWN_MS = 8_000L

/** From time, a bar, to time. */
@Composable
fun OsdProgress(from: String, fraction: Float, to: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(from, color = Tokens.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        ProgressLine(fraction.coerceIn(0f, 1f), Tokens.Surface2, Tokens.Accent, Modifier.weight(1f), height = 4.dp)
        Text(to, color = Tokens.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/** The key hints, with "Paused" on the right while paused. */
@Composable
fun OsdKeys(paused: Boolean, vararg hints: Pair<String, String>) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        hints.forEachIndexed { i, (key, what) ->
            if (i > 0) Spacer(Modifier.width(8.dp))
            dev.hew7.tv.ui.KeyChip(tr(dev.hew7.tv.ui.Device.key(key)))
            // What the key does: play/pause as its icon, the rest in words.
            val icons = actionIcons(what, paused)
            if (icons.isEmpty()) Text(tr(what), color = Tokens.Muted, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
            else icons.forEach { dev.hew7.tv.ui.LineIcon(it, 14.dp, Tokens.Muted) }
        }
        Spacer(Modifier.weight(1f))
        // What's happening now: playing or paused.
        Box(
            Modifier.size(26.dp).background(if (paused) Tokens.Text else Tokens.Surface2, androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            dev.hew7.tv.ui.LineIcon(if (paused) dev.hew7.tv.ui.Icons.pause else dev.hew7.tv.ui.Icons.play, 12.dp, if (paused) Tokens.SurfaceSolid else Tokens.Text)
        }
    }
}

/** Play or pause shows as the icon of what the key does now (like the one on the right); other keys keep their words. */
private fun actionIcons(what: String, paused: Boolean): List<androidx.compose.ui.graphics.vector.ImageVector> =
    if (what == "Pause" || what == "Play") listOf(if (paused) dev.hew7.tv.ui.Icons.play else dev.hew7.tv.ui.Icons.pause) else emptyList()

/**
 * The network at a glance, as a car: green with speed lines when the stream comes in well ahead of what
 * plays, amber with one line when the buffer runs low, red and steaming when it's falling behind
 * (details in Stats for Nerds). Grey until there's a measure.
 */
@Composable
fun NetworkSignal(speed: NetworkSpeed?) {
    val ratio = if (speed?.downloadBps != null && speed.needsBps != null && speed.needsBps > 0) speed.downloadBps.toFloat() / speed.needsBps else null
    val ahead = speed?.aheadMs ?: 0
    val level = when {
        speed == null -> 0
        ahead >= 20_000 || (ahead >= 15_000 && (ratio == null || ratio >= 1.1f)) -> 4
        ahead >= 8_000 && (ratio == null || ratio >= 0.95f) -> 3
        ahead >= 4_000 -> 2
        else -> 1
    }
    val colour = when (level) {
        4, 3 -> Color(0xFF3DDC84)
        2 -> Color(0xFFFFB020)
        1 -> Color(0xFFFF4D4D)
        else -> Tokens.Muted
    }
    // A car: speed lines behind it when the stream keeps up (three, then one), steam when it has stalled.
    androidx.compose.foundation.Canvas(Modifier.size(width = 26.dp, height = 16.dp)) {
        val u = size.height / 16f
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.7f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round)
        fun p(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x * u, y * u)
        val body = androidx.compose.ui.graphics.Path().apply {
            moveTo(11f * u, 10f * u); lineTo(13f * u, 6f * u); lineTo(20f * u, 6f * u); lineTo(22.5f * u, 10f * u)
            lineTo(24.5f * u, 10f * u); lineTo(24.5f * u, 13f * u); lineTo(10f * u, 13f * u); lineTo(10f * u, 10f * u); close()
        }
        drawPath(body, colour, style = stroke)
        drawCircle(colour, 1.3f * u, p(13.5f, 13.5f), style = stroke)
        drawCircle(colour, 1.3f * u, p(20.5f, 13.5f), style = stroke)
        val line = 1.5f * u
        when (level) {
            4, 3 -> listOf(6f to 1f, 9f to 2.5f, 12f to 1f).forEach { (y, x) -> drawLine(colour, p(x, y), p(x + 6f, y), line, androidx.compose.ui.graphics.StrokeCap.Round) }
            2 -> drawLine(colour, p(3f, 9f), p(8f, 9f), line, androidx.compose.ui.graphics.StrokeCap.Round)
            1 -> listOf(14f, 17.5f).forEach { x ->
                drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(x * u, 4.5f * u); cubicTo((x - 1.2f) * u, 3.3f * u, x * u, 2f * u, (x + 1f) * u, 1f * u) },
                    colour, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.3f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
        }
    }
}

@Composable
fun ProblemPanel(
    title: String,
    body: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>,
    /** A short technical reason (a format name at most, never an address), in small print. */
    detail: String? = null,
) {
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color(0xCC000000)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(620.dp).glass(RoundedCornerShape(24.dp), Tokens.GlassStrong).padding(30.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, color = Tokens.Text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            Text(body, color = Tokens.Muted, fontSize = 15.sp, lineHeight = 22.sp)
            if (detail != null) Text(detail, color = Tokens.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PanelButton(primary.first, Modifier.focusRequester(first), primary.second)
                PanelButton(secondary.first, Modifier, secondary.second)
            }
        }
    }
    // The safe choice has focus, so pressing OK by habit never agrees to something.
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
fun PanelButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface2,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
    ) {
        Box(Modifier.padding(horizontal = 20.dp).height(44.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** The player's info slides up from the bottom (the LIVE pill fades) and back down when it hides. */
@Composable
fun BoxScope.OsdVisibility(visible: Boolean, alignment: Alignment, content: @Composable () -> Unit) {
    val fromBottom = alignment == Alignment.BottomCenter
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.align(alignment),
        enter = (if (fromBottom) slideInVertically(Motion.spec(300)) { it / 3 } else EnterTransition.None) + fadeIn(Motion.spec(220)),
        exit = (if (fromBottom) slideOutVertically(Motion.spec(240)) { it / 3 } else ExitTransition.None) + fadeOut(Motion.spec(180)),
    ) { content() }
}

/** The time in the player's top-right corner, on a small pill so it reads over any picture. */
@Composable
fun OsdClock() {
    Clock(
        Modifier.padding(end = 32.dp, top = 28.dp).glass(RoundedCornerShape(50), Tokens.GlassStrong).padding(horizontal = 12.dp, vertical = 5.dp),
        color = Tokens.Text,
    )
}


/**
 * A direct skip or scrub (◀ ▶, ⏪ ⏩, a double-tap or a swipe): only a slim bar with the jump and the
 * time shows, not the whole info card. Jumps in quick succession add up ("+1:30"); it hides by itself.
 */
class SeekFlash {
    var jumpMs by androidx.compose.runtime.mutableLongStateOf(0L)
        private set
    var shownAt by androidx.compose.runtime.mutableLongStateOf(0L)
        private set
    var active by androidx.compose.runtime.mutableStateOf(false)

    /** Where a sliding finger would land, shown instead of the playing position; null otherwise. */
    var at by androidx.compose.runtime.mutableStateOf<Long?>(null)
        private set

    fun jumped(ms: Long) {
        val now = System.currentTimeMillis()
        // A slide just ended: its jump is the whole jump.
        jumpMs = if (at != null) ms else if (active && now - shownAt < ADD_UP_MS) jumpMs + ms else ms
        at = null
        shownAt = now
        active = true
    }

    fun preview(jumpMs: Long, atMs: Long) {
        this.jumpMs = jumpMs
        at = atMs
        shownAt = System.currentTimeMillis()
        active = true
    }

    companion object {
        const val ADD_UP_MS = 1_500L
        const val SHOWN_MS = 1_800L
    }
}

/** "+30 s", "−1:20". */
fun jumpText(ms: Long): String {
    val s = kotlin.math.abs(ms) / 1000
    val sign = if (ms < 0) "−" else "+"
    return sign + if (s < 60) "$s s" else if (s < 3600) "%d:%02d".format(s / 60, s % 60) else "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
}

/**
 * The slim bar for [flash]: the jump, then [from], a line at [fraction] and [to] (no line when
 * [fraction] is null, as for live TV). Placed at the bottom by the player; hides itself.
 */
@Composable
fun BoxScope.SeekFlashBar(flash: SeekFlash, visible: Boolean, from: String, fraction: Float?, to: String) {
    LaunchedEffect(flash.shownAt) {
        if (!flash.active) return@LaunchedEffect
        kotlinx.coroutines.delay(SeekFlash.SHOWN_MS)
        flash.active = false
    }
    OsdVisibility(visible && flash.active, Alignment.BottomCenter) {
        Row(
            Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, bottom = 28.dp)
                .glass(RoundedCornerShape(50), Tokens.GlassStrong).padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(jumpText(flash.jumpMs), color = Tokens.Text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            if (fraction != null) Box(Modifier.weight(1f)) { OsdProgress(from, fraction, to) }
            else Text(from, color = Tokens.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }
    }
}
