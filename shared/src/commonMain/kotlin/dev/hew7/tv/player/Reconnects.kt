package dev.hew7.tv.player

/**
 * Some servers close a live stream after a few minutes, which left the picture frozen. A channel that
 * has played is reopened instead (as switching away and back would), [max] times in a row at most;
 * the count starts again each time the picture plays. Shared by the TV/phone and PC live players.
 */
class Reconnects(private val max: Int = 3) {
    /** The channel has shown its picture: its stream type and server are known to work. */
    var played = false
        private set
    private var tries = 0

    /** The picture is playing (again). */
    fun playing() {
        played = true
        tries = 0
    }

    /** Another channel is being opened. */
    fun newChannel() {
        played = false
        tries = 0
    }

    /** True (and counted) when the channel should be reopened now. */
    fun allow(): Boolean {
        if (!played || tries >= max) return false
        tries++
        return true
    }
}
