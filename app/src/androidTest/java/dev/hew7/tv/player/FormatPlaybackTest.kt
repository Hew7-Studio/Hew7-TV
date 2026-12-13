package dev.hew7.tv.player

import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Plays one short test file per format IPTV providers use through the app's own decoders
 * ([hew7Renderers]) and checks that pictures and sound come out. The files come from a test media
 * server on the PC (reached through `adb reverse`), given as the `media` argument:
 * `am instrument -e media http://127.0.0.1:8099 ...`. Without it the test does nothing.
 */
@RunWith(AndroidJUnit4::class)
@UnstableApi
class FormatPlaybackTest {
    private class Result(val name: String, val ok: Boolean, val line: String)

    // Expected to fail: a fragmented MP4 joined partway (no header), as a faulty provider feed sends.
    private val expectedToFail = setOf("fmp4_no_header.mp4")
    private val files = listOf(
        "h264_aac.ts", "h264_ac3.ts", "h264_eac3.ts", "h264_mp2.ts", "h264_mp3.ts", "h264_dts.ts", "hevc_aac.ts",
        "h264_aac.mp4", "h264_aac_fragmented.mp4", "h264_aac.mkv", "h264_dts.mkv", "h264_truehd.mkv", "vp9_opus.webm",
        "hls_ts/index.m3u8", "hls_fmp4/index.m3u8", "dash/index.mpd", "audio_only.aac", "fmp4_no_header.mp4",
    )

    @Test
    fun everyFormatPlays() {
        val base = InstrumentationRegistry.getArguments().getString("media") ?: return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val thread = HandlerThread("format-test").apply { start() }
        val handler = Handler(thread.looper)
        // `-e only a.ts,b.mkv` runs just those.
        val only = InstrumentationRegistry.getArguments().getString("only")?.split(',')?.toSet()
        val results = files.filter { only == null || it in only }.map { name ->
            // A screen of its own for each file: one a released player held can't be taken by the next straight away.
            val texture = SurfaceTexture(0)
            val surface = Surface(texture)
            var player: ExoPlayer? = null
            var error: PlaybackException? = null
            var decoders = ""
            val done = CountDownLatch(1)
            handler.post {
                val p = ExoPlayer.Builder(context, hew7Renderers(context, AudioOutput.AUTO, null))
                    .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context, hew7Extractors(blurayDts = true)))
                    .setLooper(thread.looper).build()
                player = p
                p.setVideoSurface(surface)
                p.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                    override fun onAudioDecoderInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, name: String, initializedTimestampMs: Long, initializationDurationMs: Long) { decoders += " audioDecoder=$name" }
                })
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(e: PlaybackException) { error = e; done.countDown() }
                })
                p.setMediaItem(MediaItem.fromUri("$base/$name"))
                p.prepare()
                p.play()
            }
            done.await(6, TimeUnit.SECONDS) // plays for 6 s unless it fails first
            val line = CountDownLatch(1)
            var summary = ""
            var ok = false
            handler.post {
                val p = player!!
                val video = p.videoDecoderCounters
                val audio = p.audioDecoderCounters
                val pictures = video?.renderedOutputBufferCount ?: 0
                val sound = audio?.renderedOutputBufferCount ?: 0
                val hasVideo = !name.startsWith("audio_only")
                ok = error == null && p.currentPosition > 2000 && sound > 0 && (!hasVideo || pictures > 0)
                summary = "pos=${p.currentPosition}ms pictures=$pictures sound=$sound " +
                    "video=${p.videoFormat?.sampleMimeType} (${p.videoFormat?.codecs}) audio=${p.audioFormat?.sampleMimeType} " +
                    "error=${error?.errorCodeName}$decoders tracks=" + p.currentTracks.groups.joinToString(";") { g ->
                        (0 until g.length).joinToString(",") { i -> "${g.getTrackFormat(i).sampleMimeType}:${if (g.isTrackSupported(i)) "ok" else "unsupported"}" }
                    }
                p.release()
                line.countDown()
            }
            line.await(5, TimeUnit.SECONDS)
            surface.release()
            texture.release()
            val pass = ok != (name in expectedToFail)
            Result(name, pass, "${if (pass) "PASS" else "FAIL"} $name: ${if (name in expectedToFail) "(expected to fail) " else ""}$summary")
        }
        thread.quitSafely()
        results.forEach { android.util.Log.i("Hew7Formats", it.line) }
        assertTrue(results.filterNot { it.ok }.joinToString("\n") { it.line }, results.all { it.ok })
    }
}
