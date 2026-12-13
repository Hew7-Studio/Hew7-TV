package dev.hew7.tv.desktop

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Plays local test streams (one per sound format IPTV providers use) through the real relay and
 * engine, and checks that both sound and pictures come out. Runs only when given a test media server.
 */
class PlaybackCheck {
    @Test
    fun soundAndPicturesForEachFormat() {
        val streams = System.getProperty("hew7tv.testStreams")?.split(',')
            ?: System.getProperty("hew7tv.testMedia")?.let { base -> listOf("aac.ts", "ac3.ts", "eac3.ts", "mp2.ts").map { "$base/$it" } }
            ?: return
        val results = streams.map { name ->
            val relay = StreamRelay(OkHttpClient())
            val useMpv = System.getProperty("hew7tv.testEngine") == "mpv"
            val engine: PlaybackEngine = if (useMpv) checkNotNull(MpvEngine.create(System.getProperty("hew7tv.testLog"))) { "libmpv not found" } else VideoEngine()
            engine.play(relay.address(name.toHttpUrl()), 0)
            if (engine is MpvEngine) {
                // libmpv draws in its own window; this checks that time moves on with no failure.
                Thread.sleep((System.getProperty("hew7tv.testSeconds")?.toLong() ?: 5) * 1000)
                val pos = engine.positionMs
                println("  smoothness: dropped=${engine.stat("frame-drop-count")} decoder-dropped=${engine.stat("decoder-frame-drop-count")} late=${engine.stat("vo-delayed-frame-count")} hwdec=${engine.stat("hwdec-current")} fps=${engine.stat("container-fps")} display=${engine.stat("display-fps")}")
                println("${name.substringAfterLast('/')}: mpv position=${pos}ms failed=${engine.failed} quality=${engine.quality} sound=${engine.soundTracks} subtitles=${engine.subtitleTracks}")
                engine.close()
                relay.close()
                return@map Triple(name.substringAfterLast('/'), engine.failed == null, pos > 1000)
            }
            engine as VideoEngine
            // Stands in for the screen: takes pictures as they fall due.
            val until = System.currentTimeMillis() + (System.getProperty("hew7tv.testSeconds")?.toLong() ?: 5) * 1000
            while (System.currentTimeMillis() < until) {
                engine.takeFrame()?.let(engine::recycle)
                Thread.sleep(10)
            }
            val line = "${name.substringAfterLast('/')}: sound=${engine.soundBytes.get()} pictures=${engine.pictures.get()} " +
                "failed=${engine.failed?.javaClass?.simpleName}:${engine.failed?.message} quality=${engine.quality}"
            println(line)
            engine.close()
            relay.close()
            Triple(name.substringAfterLast('/'), engine.soundBytes.get() > 0, engine.pictures.get() > 0)
        }
        assertTrue(results.all { it.second && it.third }, "some streams gave no sound or pictures: $results")
    }
}
