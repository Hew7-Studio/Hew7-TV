package dev.hew7.tv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Colours from design/tokens.json. Each one reads [dark], so switching the theme in Settings
 * recolours every screen at once.
 */
object Tokens {
    var dark by mutableStateOf(false)

    // "Magic mix": warm paper instead of white for less glare on a big screen, the logo's violet
    // as the signature colour, coral (between the logo's red and orange) for LIVE. Text on every
    // surface meets 4.5:1 contrast.
    val Bg get() = if (dark) Color(0xFF15151B) else Color(0xFFE4E0D8)
    // Panels are Hew7's glass (as on the Hew7 launcher): smoky night glass in the dark theme, frosted
    // in the light one, over the background design. No blur, so it costs what a solid panel does.
    val Surface get() = if (dark) Color(0x9E0A0E18) else Color(0x8CFFFFFF)
    /** The panel colour without the glass, where something must be opaque (text, a dot to fill). */
    val SurfaceSolid get() = if (dark) Color(0xFF202029) else Color(0xFFF1EEE8)
    /** Rows, fields and chips on a glass panel: a touch lighter (dark) or darker (light) than it. */
    val Surface2 get() = if (dark) Color(0x1FFFFFFF) else Color(0x1A000000)
    /** Glass over moving video (the player's bar, buttons and menus): more solid, so text stays clear. */
    val GlassStrong get() = if (dark) Color(0xD90A0E18) else Color(0xE6F6F4F0)
    /** The glass's fine rim and the highlight along its top edge. */
    val GlassRim get() = if (dark) Color(0x38FFFFFF) else Color(0x99FFFFFF)
    val GlassHighlight get() = if (dark) Color(0x80FFFFFF) else Color(0xE6FFFFFF)
    val Text get() = if (dark) Color(0xFFF2F1EE) else Color(0xFF211F1D)
    val Muted get() = if (dark) Color(0xFFA9A8B3) else Color(0xFF5C5850)
    val Accent get() = if (dark) Color(0xFFB79CFF) else Color(0xFF6A40CF)
    /** Text and icons on the signature colour. */
    val OnAccent get() = if (dark) Color(0xFF15151B) else Color(0xFFFFFFFF)
    val Focus get() = if (dark) Color(0xFFF5F5F7) else Color(0xFF211F1D)
    val OnFocus get() = if (dark) Color(0xFF15161A) else Color(0xFFFFFFFF)
    val Warn get() = if (dark) Color(0xFFF2A275) else Color(0xFF9A3412)
    val Live = Color(0xFFC2532A)

    /** Soft tile colours for channels without a logo, with matching dark text. */
    val Tints = listOf(
        Color(0xFFDCE6F7) to Color(0xFF1E3557), Color(0xFFCFE0D4) to Color(0xFF1F3D2B),
        Color(0xFFD3E7EA) to Color(0xFF173C42), Color(0xFFF3DDD0) to Color(0xFF4A2618),
        Color(0xFFF3E9C9) to Color(0xFF45360F), Color(0xFFE4DDF3) to Color(0xFF2E2352),
        Color(0xFFEFD7DE) to Color(0xFF4A1C2B), Color(0xFFE0E3E8) to Color(0xFF262C36),
    )

    fun tint(key: String) = Tints[(key.hashCode() and 0x7fffffff) % Tints.size]

    /** Up to three letters for a channel tile: "Arena Sports 1" → "AS1". */
    fun monogram(name: String): String =
        name.split(' ', '-', '_').filter { it.isNotBlank() }.joinToString("") { it.take(1) }.uppercase().take(3).ifEmpty { "TV" }
}
