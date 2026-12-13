package dev.hew7.tv.platform

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import dev.hew7.tv.R

/** Hew7's font names, mapped to the font files bundled in the Android app (the same ones Hew7 uses). */
fun androidFont(name: String): FontFamily = when (name) {
    "SYSTEM" -> FontFamily.Default
    "NUNITO" -> variable(R.font.nunito)
    "INTER" -> variable(R.font.inter)
    "OUTFIT" -> variable(R.font.outfit)
    "QUICKSAND" -> variable(R.font.quicksand)
    "LEXEND" -> variable(R.font.lexend)
    "DM_SANS" -> variable(R.font.dm_sans)
    "POPPINS" -> FontFamily(
        Font(R.font.poppins_light, FontWeight.Light),
        Font(R.font.poppins_regular, FontWeight.Normal),
        Font(R.font.poppins_semibold, FontWeight.SemiBold),
        Font(R.font.poppins_bold, FontWeight.Bold),
        Font(R.font.poppins_bold, FontWeight.ExtraBold),
    )
    else -> variable(R.font.manrope)
}

/** One variable-weight font file at the weights the screens use. */
private fun variable(res: Int) = FontFamily(
    listOf(FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map { w ->
        Font(res, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
    },
)
