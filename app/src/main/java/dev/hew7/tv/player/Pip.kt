package dev.hew7.tv.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.common.VideoSize

/**
 * The phone's picture-in-picture: the small floating window a playing video shrinks into when the
 * viewer leaves the app (MainActivity opens it). The player screens say which player it shows.
 */
object Pip {
    /** Called when the player, its playing or its picture's shape changes (the window's settings follow). */
    var changed: () -> Unit = {}

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = changed()
        override fun onVideoSizeChanged(videoSize: VideoSize) = changed()
        // Pausing while it loads changes no "playing", but the window's button must still follow.
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = changed()
    }

    /** The player on screen now, or null when none is. */
    var player: Player? = null
        set(value) {
            field?.removeListener(listener)
            field = value
            value?.addListener(listener)
            changed()
        }

    /** A video is playing: leaving the app now opens the floating window. */
    val ready: Boolean get() = player?.let { it.isPlaying && it.videoSize.width > 0 } == true

    /** The floating window's play/pause button; null: the player's own play/pause is used. */
    var toggle: (() -> Unit)? = null

    /** True while the app shows only in the floating window: the screens then draw just the picture. */
    var active by mutableStateOf(false)

    fun togglePlay() {
        toggle?.invoke() ?: player?.let { it.playWhenReady = !it.playWhenReady }
    }
}
