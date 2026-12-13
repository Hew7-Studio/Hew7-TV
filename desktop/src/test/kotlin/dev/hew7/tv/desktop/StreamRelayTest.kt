package dev.hew7.tv.desktop

import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamRelayTest {
    private val master = """
        #EXTM3U
        #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English",URI="subs.m3u8"
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="French",DEFAULT=NO,URI="fr.m3u8"
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",DEFAULT=YES,URI="en.m3u8"
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,AUDIO="aud",SUBTITLES="subs"
        low.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,AUDIO="aud",SUBTITLES="subs"
        high.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,AUDIO="aud",SUBTITLES="subs"
        mid.m3u8
        #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=100000,URI="iframes.m3u8"
    """.trimIndent()

    @Test
    fun keepsOnlyTheBestQualityAndItsMainSound() {
        StreamRelay(OkHttpClient()).use { relay ->
            val out = relay.bestVariantOnly(master)
            assertTrue("high.m3u8" in out)
            assertTrue("low.m3u8" !in out && "mid.m3u8" !in out && "iframes" !in out)
            assertTrue("en.m3u8" in out && "fr.m3u8" !in out && "subs.m3u8\"" !in out)
            assertEquals(1, out.lines().count { it.startsWith("#EXT-X-STREAM-INF:") })
        }
    }

    @Test
    fun leavesMediaPlaylistsAlone() {
        val media = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\nseg1.ts\n#EXTINF:6,\nseg2.ts"
        StreamRelay(OkHttpClient()).use { assertEquals(media, it.bestVariantOnly(media)) }
    }
}
