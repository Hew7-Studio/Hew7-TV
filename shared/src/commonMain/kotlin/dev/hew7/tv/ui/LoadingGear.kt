package dev.hew7.tv.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hew7.tv.i18n.tr
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * What shows while something loads, in place of the word "Loading…": a gear with ten soft, rounded
 * teeth, an inner ring and five spoke holes, turning slowly (one turn in ten seconds) while one faint
 * ripple drifts out from it, small, so the screen stays quiet. Calm on purpose, and never the Hew7 logo, so waiting isn't tied to the
 * brand. Drawn here (one path, built once), so it costs a budget TV very little; it stands still when
 * animations are off, and screen readers still hear "Loading".
 */
@Composable
fun LoadingGear(modifier: Modifier = Modifier, size: Dp = 96.dp, color: Color = Tokens.Accent) {
    val moving = Motion.enabled
    val time = rememberInfiniteTransition(label = "loading")
    val turn by if (moving) time.animateFloat(0f, 360f, infiniteRepeatable(tween(TURN_MS, easing = LinearEasing), RepeatMode.Restart), label = "turn")
        else remember { mutableFloatStateOf(0f) }
    val wave by if (moving) time.animateFloat(0f, 1f, infiniteRepeatable(tween(RIPPLE_MS, easing = LinearEasing), RepeatMode.Restart), label = "ripple")
        else remember { mutableFloatStateOf(-1f) }
    // The gear's outline in units of its radius: rounded teeth (a softened wave), built once.
    val outline = remember { gearOutline() }
    val label = tr("Loading…")
    // [size] is the whole drawing, ripples included; the gear itself is half of it.
    Canvas(modifier.size(size).semantics { contentDescription = label }) {
        val c = center
        val r = this.size.minDimension / (2 * RIPPLE_REACH) // the gear's radius; ripples reach further
        val line = r * 0.09f
        val soft = color.copy(alpha = 0.6f)
        // One faint ripple, growing and fading: enough to show it's alive, without busying the screen.
        if (wave >= 0f) drawCircle(soft.copy(alpha = 0.35f * (1f - wave)), radius = r * (1.05f + 0.95f * wave), center = c, style = Stroke(line * 0.5f))
        rotate(turn, c) {
            val path = Path()
            outline.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(c.x + x * r, c.y + y * r) else path.lineTo(c.x + x * r, c.y + y * r) }
            path.close()
            drawPath(path, color, style = Stroke(line))
            drawCircle(soft, radius = r * 0.62f, center = c, style = Stroke(line * 0.66f))
            drawCircle(color, radius = r * 0.19f, center = c, style = Stroke(line))
            for (i in 0 until 5) {
                val a = i / 5f * 2 * PI.toFloat()
                drawCircle(soft, radius = r * 0.1f, center = Offset(c.x + cos(a) * r * 0.41f, c.y + sin(a) * r * 0.41f), style = Stroke(line * 0.66f))
            }
        }
    }
}

/** Points around a gear of radius 1: ten teeth, each a flattened wave, so the corners are round. */
private fun gearOutline(): List<Pair<Float, Float>> {
    val k = 2.2
    val depth = 0.16
    return (0..STEPS).map { i ->
        val t = i.toDouble() / STEPS * 2 * PI
        val rr = 1 - depth + depth * tanh(k * sin(TEETH * t)) / tanh(k)
        (rr * cos(t)).toFloat() to (rr * sin(t)).toFloat()
    }
}

private const val TEETH = 10
private const val STEPS = 240
private const val TURN_MS = 10_000
private const val RIPPLE_MS = 3_000
/** How far the ripples reach, in gear radii: the drawing's size is the gear's times this. */
private const val RIPPLE_REACH = 2f
