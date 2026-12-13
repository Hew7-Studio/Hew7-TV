package dev.hew7.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import dev.hew7.tv.core.qr.QrCode

/**
 * [text] as a QR code, black on white with the quiet border scanners need (always these colours,
 * whatever the theme, so every phone camera reads it). Drawn once; nothing animates.
 */
@Composable
fun QrImage(text: String, size: Dp, modifier: Modifier = Modifier) {
    val qr = remember(text) { QrCode.encode(text) }
    Canvas(modifier.size(size)) {
        drawRect(Color.White)
        val cells = qr.size + 2 * QUIET
        val cell = this.size.width / cells
        for (y in 0 until qr.size) for (x in 0 until qr.size) {
            if (qr[x, y]) drawRect(Color.Black, Offset((x + QUIET) * cell, (y + QUIET) * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

private const val QUIET = 4
