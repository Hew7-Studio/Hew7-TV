package dev.hew7.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Hew7's glass panel, as on the Hew7 launcher: a see-through tint ([fill]), a fine light rim, a
 * highlight along the top edge so it catches the light, and optionally a soft glow in [glow] from
 * the top-left corner. There's no blur (Android 11 TVs can't, and it would cost budget TVs frames):
 * it draws about as cheaply as a solid panel.
 */
fun Modifier.glass(shape: Shape, fill: Color = Tokens.Surface, glow: Color? = null): Modifier {
    val rim = Tokens.GlassRim
    val highlight = Tokens.GlassHighlight
    return this
        .clip(shape)
        .background(fill)
        .drawBehind {
            if (glow != null) {
                drawRect(Brush.radialGradient(listOf(glow.copy(alpha = 0.22f), Color.Transparent), center = Offset.Zero, radius = size.width * 0.7f))
            }
            val inset = 20.dp.toPx().coerceAtMost(size.width / 4)
            drawLine(
                Brush.horizontalGradient(listOf(Color.Transparent, highlight, Color.Transparent), inset, size.width - inset),
                Offset(inset, 0.5f), Offset(size.width - inset, 0.5f), 1.dp.toPx(),
            )
        }
        .border(1.dp, rim, shape)
}
