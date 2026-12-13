package dev.hew7.tv.live

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import dev.hew7.tv.ui.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.data.GuideEntry
import dev.hew7.tv.i18n.tr
import coil3.ImageLoader
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.ui.Motion
import dev.hew7.tv.ui.Tokens

/**
 * The radio screen (a stream with sound only): the station's record, its name, the song it says is
 * playing, and the programme and what's next from the guide. With the info bar up ([barUp]) it moves
 * up and shrinks a little, so nothing runs underneath the bar.
 */
@Composable
fun BoxScope.RadioNowPlaying(station: LiveChannel, images: ImageLoader, song: String?, guide: List<GuideEntry>, barUp: Boolean, paused: Boolean) {
    Column(
        if (barUp) Modifier.align(Alignment.TopCenter).padding(top = 40.dp) else Modifier.align(Alignment.Center),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (barUp) 10.dp else 14.dp),
    ) {
        StationRecord(station, images, if (barUp) 120.dp else 180.dp, spinning = !paused)
        Text(station.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        val programme = guide.firstOrNull()?.title
        val next = guide.getOrNull(1)?.title
        // A station that sends only its own name as the "song" says nothing new: left out.
        val playing = song?.takeUnless { sameStation(it, station.name) }
        playing?.let { RadioLine(tr("Now playing"), it, big = true) }
        programme?.takeIf { it != song }?.let { RadioLine(tr("Programme"), it) }
        next?.let { RadioLine(tr("Next"), it) }
        if (playing == null && programme == null) Text(tr("Radio · sound only"), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
    }
}

/** One line of the radio screen: a small label and what it names ("Now playing" · "Artist – Song"). */
@Composable
private fun RadioLine(label: String, value: String, big: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = Color.White, fontSize = if (big) 17.sp else 14.sp, fontWeight = if (big) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 520.dp))
    }
}

/** True when [song] is really just the station's own name ("KiSS 92.5 Toronto" on KISS 92.5). */
fun sameStation(song: String, station: String): Boolean {
    fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    val name = key(station)
    return name.isNotEmpty() && key(song).startsWith(name)
}

/**
 * A radio station as a record turning slowly (one turn in eight seconds), its logo the record's label.
 * The record is drawn once and only turned (a layer rotation, no redraw), so a budget TV barely notices;
 * it stands still while paused, and when animations are off.
 */
@Composable
fun StationRecord(station: LiveChannel, images: ImageLoader, size: Dp, spinning: Boolean = true) {
    // Turned by hand (not an endless animation), so a pause stops it where it is and play goes on from there.
    val turn = remember { Animatable(0f) }
    val moving = spinning && Motion.enabled
    LaunchedEffect(moving) {
        while (moving) {
            turn.animateTo(turn.value + 360f, tween(TURN_MS, easing = LinearEasing))
            turn.snapTo(turn.value % 360f)
        }
    }
    val label = size * LABEL_SHARE
    Box(Modifier.size(size).graphicsLayer { rotationZ = turn.value }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2
            drawCircle(VINYL, r)
            drawCircle(Color.White.copy(alpha = 0.10f), r - 1f, style = Stroke(1.5f))
            // Grooves: a few faint rings between the edge and the label.
            for (i in 1..GROOVES) drawCircle(Color.White.copy(alpha = 0.05f), r * (0.92f - i * 0.09f), style = Stroke(1f))
            // Two soft shines across the record: what shows it turning.
            for (start in listOf(-60f, 120f)) drawArc(Color.White.copy(alpha = 0.06f), start, 30f, useCenter = true)
        }
        val (bg, _) = Tokens.tint(station.name)
        Box(Modifier.size(label).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            Logo(station, images, label * 0.8f)
        }
    }
}

private val VINYL = Color(0xFF16131D)
private const val TURN_MS = 8_000
private const val GROOVES = 4
private const val LABEL_SHARE = 0.42f
