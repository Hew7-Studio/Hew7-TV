package dev.hew7.tv.desktop

import dev.hew7.tv.i18n.tr
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

/** Hew7's font names, mapped to the same font files the Android app bundles (copied in at build time). */
fun desktopFont(name: String): FontFamily = when (name) {
    "SYSTEM" -> FontFamily.Default
    "NUNITO" -> variable("nunito")
    "INTER" -> variable("inter")
    "OUTFIT" -> variable("outfit")
    "QUICKSAND" -> variable("quicksand")
    "LEXEND" -> variable("lexend")
    "DM_SANS" -> variable("dm_sans")
    "POPPINS" -> FontFamily(
        fixed("poppins_light", FontWeight.Light),
        fixed("poppins_regular", FontWeight.Normal),
        fixed("poppins_semibold", FontWeight.SemiBold),
        fixed("poppins_bold", FontWeight.Bold),
        fixed("poppins_bold", FontWeight.ExtraBold),
    )
    else -> variable("manrope")
}

private fun bytes(file: String): ByteArray =
    checkNotNull(object {}.javaClass.getResourceAsStream("/fonts/${file}.ttf")) { "missing font ${file}" }.use { it.readBytes() }

private fun fixed(file: String, weight: FontWeight) = Font("${file}-${weight.weight}", bytes(file), weight)

/** One variable-weight font file at the weights the screens use. */
private fun variable(file: String): FontFamily {
    val data = bytes(file)
    return FontFamily(
        listOf(FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map { w ->
            Font("${file}-${w.weight}", data, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
        },
    )
}
