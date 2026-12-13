package dev.hew7.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Device
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.LineIcon
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens

/*
 * The players' touch and mouse controls, the same on a phone and a PC: the pointer wakes the info bar,
 * a tap or click on the picture shows or hides it, a right-click opens the options, and round buttons
 * do what the remote's keys do. A TV with only a remote never sees them.
 */


/** How long the info bar stays after the last input: longer with touch, where a finger is slower than a remote. */
fun osdHideMs(): Long = if (dev.hew7.tv.ui.Pointer.active) 8000L else 5000L

/** A round button for the on-screen controls. */
@Composable
fun ControlButton(icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(34.dp),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(Color(0xCC0A0E18), Color.White, Color.White, Color(0xFF1C1D22)),
        scale = ClickableSurfaceDefaults.scale(1.08f),
    ) {
        Box(contentAlignment = Alignment.Center) { LineIcon(icon, 16.dp) }
    }
}

/** Elapsed time, a timeline that jumps where it's clicked or tapped, and the total. */
@Composable
fun SeekLine(position: Long, duration: Long, onSeek: (Long) -> Unit) {
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(clock(position), color = Tokens.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Box(
            Modifier.weight(1f).height(16.dp).pointerInput(duration) {
                detectTapGestures { o -> if (duration > 0) onSeek((o.x / size.width * duration).toLong()) }
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(3.dp).background(Tokens.Surface2, RoundedCornerShape(2.dp)))
            Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(Tokens.Accent, RoundedCornerShape(2.dp)))
        }
        Text(if (duration > 0) clock(duration) else "–:–", color = Tokens.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** The on-screen buttons, top left: back, then the screen's own (play/pause, channels, options). */
@Composable
fun ControlRow(onBack: () -> Unit, content: @Composable () -> Unit) {
    // A back button only where the system has no Back of its own (a PC).
    val back = !Device.hasSystemBack
    // Inset like the clock opposite, so nothing sits against the screen's edge.
    Row(Modifier.padding(start = 32.dp, top = 23.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back) ControlButton(Icons.back, onBack)
        content()
    }
}
