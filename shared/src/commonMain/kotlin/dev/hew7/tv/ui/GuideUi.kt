package dev.hew7.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hew7.tv.data.GuideEntry
import java.text.DateFormat
import java.util.Date

/** Times in the TV's own time zone and 12/24-hour style. */
object GuideFormat {
    fun time(seconds: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(seconds * 1000))

    fun range(e: GuideEntry): String = time(e.start) + " – " + time(e.stop)

    /** How far through [e] we are, 0..1. */
    fun progress(e: GuideEntry, now: Long = System.currentTimeMillis() / 1000): Float =
        ((now - e.start).toFloat() / (e.stop - e.start).coerceAtLeast(1)).coerceIn(0f, 1f)

    fun minutesLeft(e: GuideEntry, now: Long = System.currentTimeMillis() / 1000): Long = ((e.stop - now + 59) / 60).coerceAtLeast(0)
}

@Composable
fun ProgressLine(fraction: Float, track: Color, fill: Color, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    Box(modifier.fillMaxWidth().height(height).background(track, RoundedCornerShape(50))) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(fill, RoundedCornerShape(50)))
    }
}
