package dev.hew7.tv.player

import dev.hew7.tv.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.Appearance
import dev.hew7.tv.ui.LocalTextStyle
import dev.hew7.tv.ui.Text

/*
 * How subtitles look, chosen in Settings → Subtitles & Language → Subtitle Appearance (size is
 * Subtitle Size, kept as before). One choice for every player on every system: they all draw their
 * text subtitles with [SubtitleCue]. Each choice is one of a few fixed values, so nothing typed or
 * received from a stream ever reaches the drawing.
 */

enum class SubtitleFont(private val labelEn: String) {
    APP("Hew7 TV's Font"), SANS("Sans"), ROUNDED("Rounded"), SERIF("Serif"), MONO("Typewriter");
    val label: String get() = tr(labelEn)


    @Composable
    fun family(): FontFamily? = when (this) {
        APP -> LocalTextStyle.current.fontFamily
        SANS -> Appearance.family("INTER")
        ROUNDED -> Appearance.family("NUNITO")
        SERIF -> FontFamily.Serif
        MONO -> FontFamily.Monospace
    }
}

enum class SubtitleColor(private val labelEn: String, val argb: Long) {
    WHITE("White", 0xFFFFFFFF), YELLOW("Yellow", 0xFFFFE15A), GREY("Light Grey", 0xFFD2D2D2), CYAN("Cyan", 0xFF8BE9FD), GREEN("Green", 0xFF9BF59B),;

    val label: String get() = tr(labelEn)
}

enum class SubtitleBackground(private val labelEn: String, val argb: Long) {
    NONE("None", 0x00000000), LIGHT("Light Shade", 0x66000000), DARK("Dark Shade", 0xB3000000), SOLID("Solid Black", 0xFF000000),;

    val label: String get() = tr(labelEn)
}

enum class SubtitleCorners(private val labelEn: String) { ROUNDED("Rounded"), SQUARE("Square");

    val label: String get() = tr(labelEn)
}

enum class SubtitleEdge(private val labelEn: String) { NONE("None"), OUTLINE("Outline"), SHADOW("Drop Shadow");

    val label: String get() = tr(labelEn)
}

enum class SubtitlePosition(private val labelEn: String, val bottom: Dp) { BOTTOM("Bottom", 36.dp), RAISED("Raised", 84.dp);

    val label: String get() = tr(labelEn)
}

/** Everything about the look except size. The default is the look subtitles have always had. */
data class SubtitleLook(
    val font: SubtitleFont = SubtitleFont.APP,
    val color: SubtitleColor = SubtitleColor.WHITE,
    val background: SubtitleBackground = SubtitleBackground.DARK,
    val corners: SubtitleCorners = SubtitleCorners.ROUNDED,
    val edge: SubtitleEdge = SubtitleEdge.NONE,
    val position: SubtitlePosition = SubtitlePosition.BOTTOM,
) {
    /** As stored in the settings: the choices' names, in order. */
    fun encode(): String = listOf(font, color, background, corners, edge, position).joinToString("|") { it.name }

    companion object {
        /** Reads a stored look; anything unknown or damaged falls back to the default for that part. */
        fun parse(text: String?): SubtitleLook {
            val p = text?.take(200)?.split('|').orEmpty()
            fun <E : Enum<E>> pick(i: Int, all: Array<E>, default: E) = all.firstOrNull { it.name == p.getOrNull(i) } ?: default
            val d = SubtitleLook()
            return SubtitleLook(
                pick(0, SubtitleFont.entries.toTypedArray(), d.font),
                pick(1, SubtitleColor.entries.toTypedArray(), d.color),
                pick(2, SubtitleBackground.entries.toTypedArray(), d.background),
                pick(3, SubtitleCorners.entries.toTypedArray(), d.corners),
                pick(4, SubtitleEdge.entries.toTypedArray(), d.edge),
                pick(5, SubtitlePosition.entries.toTypedArray(), d.position),
            )
        }
    }
}

/** The look in use, read once at start and changed from Settings; every player follows it at once. */
object SubtitleAppearance {
    var look by mutableStateOf(SubtitleLook())
}

/**
 * One subtitle (one or more lines) as every Hew7 TV player shows it, in the viewer's chosen look:
 * by default white semibold text in the app's font, in a dark, see-through box with rounded corners.
 */
@Composable
fun SubtitleCue(text: String, size: SubtitleSize, modifier: Modifier = Modifier, look: SubtitleLook = SubtitleAppearance.look) {
    val line = text.take(MAX_CUE_CHARS)
    val base = TextStyle(
        fontFamily = look.font.family(),
        fontSize = size.sp.sp,
        lineHeight = (size.sp * 1.3f).sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        shadow = if (look.edge == SubtitleEdge.SHADOW) Shadow(Color.Black, Offset(2f, 2f), blurRadius = 5f) else null,
    )
    val box = Color(look.background.argb)
    val shape = if (look.corners == SubtitleCorners.ROUNDED) RoundedCornerShape(6.dp) else RectangleShape
    Box(modifier.then(if (look.background != SubtitleBackground.NONE) Modifier.background(box, shape) else Modifier).padding(horizontal = 10.dp, vertical = 3.dp)) {
        // An outline is the same text drawn as a black stroke underneath.
        if (look.edge == SubtitleEdge.OUTLINE) {
            Text(line, color = Color.Black, style = base.copy(drawStyle = Stroke(width = 4f), shadow = null))
        }
        Text(line, color = Color(look.color.argb), style = base)
    }
}

/** Longest subtitle shown, so a broken stream can't fill the screen with text. */
const val MAX_CUE_CHARS = 400

/** Where subtitles sit: centred, clear of the screen's edges, above the bottom (or raised, by choice). */
val SubtitlePadding: Modifier
    @Composable get() = Modifier.padding(start = 60.dp, end = 60.dp, bottom = SubtitleAppearance.look.position.bottom)
