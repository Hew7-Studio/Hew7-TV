package dev.hew7.tv.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer

/**
 * Audio Sync and Subtitle Sync for one viewing (Options). The player has no setting for either, so
 * the picture and the subtitles are drawn a little ahead of or behind the sound instead (see [Shifted]):
 * sound "later" shows the picture that much earlier. Read on the player's own thread, as it plays.
 */
class AvSync {
    var audio by mutableStateOf(AvDelay.NONE)
    var subtitles by mutableStateOf(AvDelay.NONE)

    /** Either is moved. Only then are the picture and subtitles drawn through [Shifted]: channel changes stay as quick as before. */
    val on: Boolean get() = audio != AvDelay.NONE || subtitles != AvDelay.NONE

    val videoShiftUs: Long get() = audio.pictureLeadUs
    val textShiftUs: Long get() = subtitles.subtitleLeadUs
}

/** A renderer that draws [shiftUs] ahead of the player's clock (behind, when negative). */
@UnstableApi
internal class Shifted(renderer: Renderer, private val shiftUs: () -> Long) : ForwardingRenderer(renderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs + shiftUs(), elapsedRealtimeUs)
}
