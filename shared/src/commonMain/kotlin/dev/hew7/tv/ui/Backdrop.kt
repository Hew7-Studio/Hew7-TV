package dev.hew7.tv.ui

import dev.hew7.tv.i18n.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The soft abstract backgrounds behind every main screen; each has a light and a dark version. */
enum class BackdropStyle(private val labelEn: String, private val light: Palette, private val dark: Palette) {
    PLAIN("Plain", Palette(0xFFE4E0D8), Palette(0xFF15151B)),
    DAWN(
        "Dawn",
        Palette(0xFFE3DAD3, 0xFFF0B8A0, 0xFFD2BEEA, 0xFFF2D2B6, 0xFFE6B8C8),
        Palette(0xFF17141B, 0xFF4A2A3A, 0xFF3B2C5E, 0xFF4A3326, 0xFF2E2546),
    ),
    LAGOON(
        "Lagoon",
        Palette(0xFFD9E0E0, 0xFFA9D3D6, 0xFFB9C7EC, 0xFFCFE6D8, 0xFF9FC3D9),
        Palette(0xFF111A1F, 0xFF113F4A, 0xFF1C2E5A, 0xFF15443A, 0xFF0F3550),
    ),
    MEADOW(
        "Meadow",
        Palette(0xFFD9DDCF, 0xFFBCD3A9, 0xFFE3D9A6, 0xFFA9C8B6, 0xFFD6E2BE),
        Palette(0xFF141912, 0xFF26402A, 0xFF3D3B1C, 0xFF1B3A33, 0xFF2F4422),
    ),
    DUSK(
        "Dusk",
        Palette(0xFFDDD6E3, 0xFFC5B3EC, 0xFFEDB7CB, 0xFFB6C2EC, 0xFFE9C6E0),
        Palette(0xFF16131F, 0xFF3C2668, 0xFF5A2445, 0xFF22305E, 0xFF47295A),
    ),
    STONE(
        "Stone",
        Palette(0xFFDEDBD5, 0xFFCFC6B8, 0xFFC2C8CF, 0xFFD8CFC2, 0xFFBDB7AE),
        Palette(0xFF161618, 0xFF2E2C2A, 0xFF262B33, 0xFF33302B, 0xFF23262B),
    );
    val label: String get() = tr(labelEn)


    fun palette(dark: Boolean) = if (dark) this.dark else light

    /** A base colour and up to four soft shapes over it. */
    class Palette(val base: Long, vararg val shapes: Long)
}

/** How often Automatic moves on to the next background. */
enum class BackdropInterval(private val labelEn: String, val hours: Int) {
    HOUR("Every hour", 1), THREE_HOURS("Every 3 hours", 3), DAY("Every day", 24),;

    val label: String get() = tr(labelEn)
}

/**
 * The background in use, drawn once into a small picture (a quarter of the screen's pixels: the
 * shapes are soft, so scaling up shows no difference) and shared by every screen. Nothing moves:
 * after it's drawn, a screen costs the same to paint as a plain colour, which matters on budget TVs.
 */
object Backdrop {
    /** "AUTO" or a [BackdropStyle] name, as chosen in Settings. */
    const val AUTO = "AUTO"

    var image by mutableStateOf<ImageBitmap?>(null)
        private set

    /** Bumped when the choice changes in Settings, so the screens pick it up at once. */
    var choiceVersion by mutableIntStateOf(0)

    /** The style showing now (for Settings to name it). */
    var style by mutableStateOf(BackdropStyle.DUSK)
        private set

    private var drawnFor: Pair<BackdropStyle, Boolean>? = null

    /** The style [choice] means at [now]: Automatic steps through the designs every [interval]. */
    fun resolve(choice: String, interval: BackdropInterval, now: Long): BackdropStyle {
        if (choice != AUTO) return BackdropStyle.entries.firstOrNull { it.name == choice } ?: BackdropStyle.DUSK
        val designs = BackdropStyle.entries.filter { it != BackdropStyle.PLAIN }
        return designs[((now / (interval.hours * 3_600_000L)) % designs.size).toInt()]
    }

    /** Shows [next] in the light or dark version, drawing it only if it isn't already the one shown. */
    suspend fun show(next: BackdropStyle, dark: Boolean) {
        if (drawnFor == next to dark) return
        style = next
        if (next == BackdropStyle.PLAIN) {
            image = null
            drawnFor = next to dark
            return
        }
        image = withContext(Dispatchers.Default) { draw(next.palette(dark)) }
        drawnFor = next to dark
    }

    // Drawn with Compose's own canvas, so it's the same on every system.
    private fun draw(p: BackdropStyle.Palette): ImageBitmap {
        val w = WIDTH.toFloat()
        val h = HEIGHT.toFloat()
        val image = ImageBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(image)
        val paint = Paint().apply { isAntiAlias = true }
        paint.color = Color(p.base)
        canvas.drawRect(0f, 0f, w, h, paint)
        // The same calm layout for every design: large shapes leaning in from the corners and edges.
        val spots = listOf(
            floatArrayOf(0.10f, 0.05f, 0.62f), floatArrayOf(0.92f, 0.20f, 0.55f),
            floatArrayOf(0.30f, 0.98f, 0.58f), floatArrayOf(0.85f, 0.95f, 0.48f),
        )
        p.shapes.forEachIndexed { i, colour ->
            val (fx, fy, fr) = spots[i % spots.size].let { Triple(it[0], it[1], it[2]) }
            val c = Color(colour)
            val r = fr * w
            val centre = Offset(fx * w, fy * h)
            paint.shader = RadialGradientShader(centre, r, listOf(c.copy(alpha = SHAPE_ALPHA / 255f), c.copy(alpha = 0f)))
            canvas.drawCircle(centre, r, paint)
        }
        return image
    }

    private const val WIDTH = 960
    private const val HEIGHT = 540
    private const val SHAPE_ALPHA = 0xB0
}

/** A main screen's background: the shared picture, or the plain theme colour when there's none. */
fun Modifier.screenBackground(): Modifier = drawBehind {
    val picture = Backdrop.image
    if (picture == null) {
        drawRect(Tokens.Bg)
    } else {
        drawImage(
            picture, srcOffset = IntOffset.Zero, srcSize = IntSize(picture.width, picture.height),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Low,
        )
    }
}
