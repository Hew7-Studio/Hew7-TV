package dev.hew7.tv.player

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.data.AppSettings
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens

/**
 * Skip Intro and Next Episode, for a series' episodes. Providers don't say where an intro ends, so it's
 * learnt: a jump forward near the start that the viewer then stays at is remembered for the series, and
 * offered as "Skip Intro" on its other episodes. "Next Episode" shows in the last half minute.
 * Pure apart from [settings]; the player asks [offer] as it plays and tells it about jumps.
 */
class EpisodeAssist(private val settings: AppSettings, item: PlayItem, private val hasNext: Boolean) {
    enum class Offer { SKIP_INTRO, NEXT }

    private val series: String? = item.itemId.takeIf { item.episodeId != null }

    /** Where this series' intro ends (ms), as learnt before; null when not known. */
    var introEndMs: Long? = series?.let { settings.introEnd(it) }?.times(1000L)
        private set

    private var pending: Long? = null
    private var pendingAt = 0L

    /** What to offer at [position] of [duration]; null for nothing. */
    fun offer(position: Long, duration: Long): Offer? {
        val intro = introEndMs
        return when {
            series == null -> null
            hasNext && duration > MIN_EPISODE_MS && duration - position in 0..NEXT_WINDOW_MS -> Offer.NEXT
            intro != null && position in SKIP_FROM_MS until intro - SKIP_MARGIN_MS -> Offer.SKIP_INTRO
            else -> null
        }
    }

    /** The viewer jumped from [from] to [to] (ms) at [now]: near the start and forward, perhaps past the intro. */
    fun jumped(from: Long, to: Long, now: Long) {
        if (series == null) return
        if (from < LEARN_FROM_MS && to > from && to <= INTRO_MAX_MS) { pending = to; pendingAt = now }
        else pending = null
    }

    /** Called as it plays: a jump the viewer stayed with for a few seconds is where the intro ends. */
    fun tick(position: Long, now: Long) {
        val p = pending ?: return
        if (now - pendingAt < SETTLE_MS) return
        pending = null
        // Still about where they jumped to (it played on from there): that's it.
        if (position in p..p + SETTLE_MS + 2_000 && p >= INTRO_MIN_MS) {
            settings.setIntroEnd(series ?: return, (p / 1000).toInt())
            introEndMs = p
        }
    }

    companion object {
        private const val MIN_EPISODE_MS = 5 * 60_000L
        private const val NEXT_WINDOW_MS = 30_000L
        private const val SKIP_FROM_MS = 2_000L
        private const val SKIP_MARGIN_MS = 3_000L
        private const val LEARN_FROM_MS = 2 * 60_000L
        private const val INTRO_MIN_MS = 15_000L
        const val INTRO_MAX_MS = 5 * 60_000L
        private const val SETTLE_MS = 6_000L
    }
}

/**
 * The Skip Intro / Next Episode button, bottom right, while the player's own bar is hidden. On a TV,
 * OK presses it then (the player passes OK on); a finger or mouse clicks it.
 */
@Composable
fun EpisodePill(offer: EpisodeAssist.Offer, secondsLeft: Long, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.padding(end = 48.dp, bottom = 56.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Bg.copy(alpha = 0.88f), contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val label = when (offer) {
                EpisodeAssist.Offer.SKIP_INTRO -> tr("Skip Intro")
                EpisodeAssist.Offer.NEXT -> tr("Next Episode") + " · " + secondsLeft + " s"
            }
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
            Text("OK", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Tokens.Muted)
        }
    }
}
