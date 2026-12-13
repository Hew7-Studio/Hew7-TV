package dev.hew7.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens

/**
 * One fact for Stats for Nerds: its group ("Picture", "Sound", "Playback", "Network"), what it is,
 * and its value. Groups and labels are the English words (translated when shown); values are
 * technical and shown as they are.
 */
data class NerdLine(val section: String, val label: String, val value: String)

private enum class TileLook { RESOLUTION, HDR, DOLBY, DTS, PLAIN }

/** A badge as two lines ("4K" over "ULTRA HD"), in the look of its kind. */
private class Tile(val top: String, val bottom: String, val look: TileLook)

/**
 * The stream's badges (names the stream's own formats in Hew7 TV's style; no format owner's logo):
 * Picture (resolution, HDR, frame rate), Sound (Dolby or DTS, channels), Tracks (audio language and
 * how many, subtitles). [StreamQuality]'s lists hold the English names, mapped to tiles here.
 */
@Composable
fun Badges(quality: StreamQuality, network: NetworkSpeed? = quality.network) {
    val picture = quality.video.mapNotNull(::tileOf)
    val sound = quality.audio.mapNotNull(::tileOf)
    val tracks = buildList {
        val lang = quality.languageCode ?: quality.language?.take(3)?.uppercase()
        if (lang != null || quality.audioTracks > 1) add(Tile((lang ?: "♪") + if (quality.audioTracks > 1) " +${quality.audioTracks - 1}" else "", "", TileLook.PLAIN))
        if (quality.subtitleTracks > 0) add(Tile("CC ${quality.subtitleTracks}", "", TileLook.PLAIN))
    }
    val groups = listOf(picture, sound, tracks).filter { it.isNotEmpty() }
    if (groups.isEmpty() && network == null) return
    // One compact line: picture, sound and tracks, a little apart.
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        groups.forEachIndexed { i, g ->
            if (i > 0) androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
            g.forEach { TileView(it) }
        }
        // The network, as signal bars, at the end of the row.
        if (network != null) {
            androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
            NetworkSignal(network)
        }
    }
}

@Composable
private fun TileView(t: Tile) {
    val (fill, text, edge) = when (t.look) {
        TileLook.RESOLUTION -> Triple(Color(0xFFEEF2F8), Color(0xFF0C1017), null)
        TileLook.HDR -> Triple(Color(0xFF1B1830), Color(0xFFCDC6FF), Color(0xFF5A4FB0))
        TileLook.DOLBY -> Triple(Color(0xFF0E0E0E), Color.White, Color(0xFF8A8A8A))
        TileLook.DTS -> Triple(Color(0xFF0E0E0E), Color(0xFFF7941D), Color(0xFFF7941D))
        TileLook.PLAIN -> Triple(Tokens.Surface2, Tokens.Text, null)
    }
    val shape = RoundedCornerShape(5.dp)
    Row(
        Modifier
            .height(20.dp)
            .background(fill, shape)
            .then(if (edge != null) Modifier.border(1.dp, edge, shape) else Modifier)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(t.top, color = text, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.4.sp, maxLines = 1)
        if (t.bottom.isNotEmpty()) Text(t.bottom, color = text.copy(alpha = 0.75f), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, maxLines = 1)
    }
}

/** The tile for one of [StreamQuality]'s English names; null for a name with no tile. */
private fun tileOf(name: String): Tile? = when (name) {
    "4K" -> Tile("4K", "UHD", TileLook.RESOLUTION)
    "Full HD" -> Tile("FULL HD", "", TileLook.RESOLUTION)
    "HD" -> Tile("HD", "", TileLook.RESOLUTION)
    "SD" -> Tile("SD", "", TileLook.RESOLUTION)
    "Dolby Vision" -> Tile("DOLBY", "VISION", TileLook.DOLBY)
    "HDR10" -> Tile("HDR10", "", TileLook.HDR)
    "HDR10+" -> Tile("HDR10+", "", TileLook.HDR)
    "HLG" -> Tile("HLG", "", TileLook.HDR)
    "Dolby Atmos" -> Tile("DOLBY", "ATMOS", TileLook.DOLBY)
    "Dolby Digital Plus" -> Tile("DOLBY", "DIGITAL PLUS", TileLook.DOLBY)
    "Dolby Digital" -> Tile("DOLBY", "DIGITAL", TileLook.DOLBY)
    "Dolby TrueHD" -> Tile("DOLBY", "TRUEHD", TileLook.DOLBY)
    "Dolby AC-4" -> Tile("DOLBY", "AC-4", TileLook.DOLBY)
    "DTS:X" -> Tile("DTS:X", "", TileLook.DTS)
    "DTS-HD" -> Tile("DTS-HD", "", TileLook.DTS)
    "DTS" -> Tile("DTS", "", TileLook.DTS)
    "7.1" -> Tile("7.1", "", TileLook.PLAIN)
    "5.1" -> Tile("5.1", "", TileLook.PLAIN)
    "Stereo" -> Tile(tr("STEREO"), "", TileLook.PLAIN)
    "Mono" -> Tile(tr("MONO"), "", TileLook.PLAIN)
    else -> name.removeSuffix(" fps").toIntOrNull()?.let { Tile("$it FPS", "", TileLook.PLAIN) }
}

/** Stats for Nerds: every detail of what's playing, grouped, label on the left and value on the right. */
@Composable
fun NerdList(lines: List<NerdLine>, modifier: Modifier = Modifier) {
    if (lines.isEmpty()) {
        Text(tr("Loading…"), color = Tokens.Muted, fontSize = 11.sp)
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.groupBy { it.section }.forEach { (section, group) ->
            Text(tr(section), color = Tokens.Muted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp,
                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            group.forEach { l ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                    Text(tr(l.label), color = Tokens.Muted, fontSize = 11.5.sp, modifier = Modifier.weight(0.42f), maxLines = 1)
                    Text(l.value, color = Tokens.Text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.58f),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Network lines for Stats for Nerds, from what the player measures. */
fun NetworkSpeed.nerdLines(): List<NerdLine> = buildList {
    add(NerdLine("Network", "Arriving", downloadBps?.let { String.format(java.util.Locale.ROOT, "%.1f Mb/s", it / 1e6) } ?: tr("measuring…")))
    needsBps?.let { add(NerdLine("Network", "Video needs", String.format(java.util.Locale.ROOT, "%.1f Mb/s", it / 1e6))) }
    add(NerdLine("Network", "Buffered ahead", "${aheadMs / 1000} s"))
}
