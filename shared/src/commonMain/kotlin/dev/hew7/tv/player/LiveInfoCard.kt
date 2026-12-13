package dev.hew7.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import dev.hew7.tv.data.GuideEntry
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.live.Logo
import dev.hew7.tv.ui.GuideFormat
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens

/**
 * Live TV's info card, the same on the TV, phone and PC: the channel and its tags (LIVE, REC), what's
 * on with a line about it, how far through it is and how long is left, the stream's badges, and
 * what's next. [extra] adds lines (a network warning), [keys] the key hints at the bottom.
 */
@Composable
fun LiveInfoCard(
    channel: LiveChannel,
    guide: List<GuideEntry>,
    quality: StreamQuality,
    recording: Boolean,
    images: ImageLoader,
    modifier: Modifier = Modifier,
    /** The network, measured by the player (or null to use what [quality] carries). */
    speed: NetworkSpeed? = null,
    extra: @Composable ColumnScope.() -> Unit = {},
    keys: @Composable () -> Unit,
) {
    val nowSec = System.currentTimeMillis() / 1000
    val now = guide.firstOrNull()?.takeIf { it.start <= nowSec && it.stop > nowSec }
    val next = guide.firstOrNull { it.start >= (now?.stop ?: nowSec) } ?: guide.firstOrNull { it.start > nowSec }
    OsdCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Logo(channel, images, 48.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(listOfNotNull(channel.number?.toString(), channel.name).joinToString(" · "), color = Tokens.Muted, fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (recording) Tag("● " + tr("REC"))
                }
                Text(now?.title ?: channel.name, color = Tokens.Text, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // A line about the programme, when the guide has one.
                now?.description?.replace('\n', ' ')?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    Text(it, color = Tokens.Muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (next != null) {
                Text(tr("Next: ") + GuideFormat.time(next.start) + " " + next.title, color = Tokens.Muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp))
            }
        }
        if (now != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(GuideFormat.time(now.start), color = Tokens.Muted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                Box(Modifier.weight(1f).height(4.dp).background(Tokens.Surface2, RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(GuideFormat.progress(now).coerceIn(0f, 1f)).fillMaxHeight().background(Tokens.Accent, RoundedCornerShape(2.dp)))
                }
                Text(GuideFormat.time(now.stop), color = Tokens.Muted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                Text(tr("{} min left", ((now.stop - nowSec + 59) / 60).coerceAtLeast(0)), color = Tokens.Text, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            }
        } else Text(tr("No guide information"), color = Tokens.Muted, fontSize = 11.sp)
        Badges(quality, speed ?: quality.network)
        extra()
        keys()
    }
}

@Composable
private fun Tag(text: String) {
    Text(text, color = Color(0xFFFF7A7A), fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp,
        modifier = Modifier.background(Color(0x66FF4D4D).copy(alpha = 0.18f), RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 2.dp))
}
