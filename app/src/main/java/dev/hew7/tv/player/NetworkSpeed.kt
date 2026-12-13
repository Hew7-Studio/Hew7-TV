package dev.hew7.tv.player

import androidx.annotation.OptIn
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import kotlinx.coroutines.delay


@OptIn(UnstableApi::class)
@Composable
internal fun rememberNetworkSpeed(player: ExoPlayer, key: Any?): NetworkSpeed? {
    var speed by remember(player, key) { mutableStateOf<NetworkSpeed?>(null) }
    // Where measuring started: bytes received, and how far the video was loaded, at that moment.
    val start = remember(player, key) { LongArray(2) { -1L } }
    DisposableEffect(player, key) {
        val listener = object : AnalyticsListener {
            // After a jump, start measuring again from the new place.
            override fun onPositionDiscontinuity(eventTime: AnalyticsListener.EventTime, oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                start[0] = -1
            }
        }
        player.addAnalyticsListener(listener)
        onDispose { player.removeAnalyticsListener(listener) }
    }
    LaunchedEffect(player, key) {
        val uid = Process.myUid()
        var lastBytes = -1L
        var lastAt = 0L
        var download: Long? = null
        while (true) {
            delay(2_000)
            val bytes = TrafficStats.getUidRxBytes(uid)
            if (bytes < 0) return@LaunchedEffect // this TV doesn't count per app
            val now = SystemClock.elapsedRealtime()
            val buffered = player.bufferedPosition
            if (start[0] < 0) { start[0] = bytes; start[1] = buffered }
            // What's arriving, every two seconds (well ahead, the player only tops up, so it reads near what the video needs).
            val ahead = buffered - player.currentPosition
            if (lastBytes >= 0 && bytes >= lastBytes) download = (bytes - lastBytes) * 8 * 1000 / (now - lastAt).coerceAtLeast(1)
            lastBytes = bytes
            lastAt = now
            val covered = buffered - start[1]
            // Only once enough video has arrived for the figure to mean something.
            val needs = if (covered > MIN_COVERED_MS) (bytes - start[0]) * 8 * 1000 / covered else null
            speed = NetworkSpeed(download, needs, ahead.coerceAtLeast(0))
        }
    }
    return speed
}

private const val MIN_COVERED_MS = 10_000L
