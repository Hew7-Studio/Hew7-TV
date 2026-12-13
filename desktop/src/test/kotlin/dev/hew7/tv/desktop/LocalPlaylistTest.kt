package dev.hew7.tv.desktop

import dev.hew7.tv.core.net.Fetcher
import dev.hew7.tv.core.provider.CatalogItem
import dev.hew7.tv.core.provider.CatalogSink
import dev.hew7.tv.core.provider.Category
import dev.hew7.tv.core.provider.ProviderConfig
import dev.hew7.tv.core.provider.ProviderLoader
import dev.hew7.tv.platform.FolderFiles
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okio.Buffer

/** Picked playlist files: the app's private copy, its limits, and loading it like a link. */
class LocalPlaylistTest {
    private fun source(text: String) = Buffer().writeUtf8(text)

    @Test
    fun copiesAreKeptOnlyWithinTheLimitAndUnderTheAppsOwnNames() {
        val folder = Files.createTempDirectory("hew7-files-test")
        val files = FolderFiles(folder)
        assertTrue(files.write("playlist-a.m3u", source("#EXTM3U\n"), maxBytes = 100))
        assertEquals("#EXTM3U\n", files.read("playlist-a.m3u")!!.use { Buffer().also { b -> it.read(b, 100) }.readUtf8() })
        // Too big: refused, and neither the copy nor a half-written file is left.
        assertFalse(files.write("playlist-b.m3u", source("x".repeat(500)), maxBytes = 100))
        assertNull(files.read("playlist-b.m3u"))
        assertTrue(Files.list(folder).use { s -> s.noneMatch { it.fileName.toString().endsWith(".part") } })
        // Names that could reach outside the folder are refused outright.
        for (bad in listOf("../x.m3u", "a/b.m3u", "..", "C:\\x.m3u", "")) {
            assertFailsWith<IllegalArgumentException> { files.read(bad) }
        }
        files.delete("playlist-a.m3u")
        assertNull(files.read("playlist-a.m3u"))
    }

    @Test
    fun onlyTheAppsOwnIdsAreTaken() {
        assertTrue(ProviderConfig.LocalPlaylist.isFileId("0123456789abcdef01234567"))
        for (bad in listOf("", "../../etc", "0123456789ABCDEF01234567", "0123456789abcdef0123456", "0123456789abcdef012345678")) {
            assertFalse(ProviderConfig.LocalPlaylist.isFileId(bad))
        }
        assertFailsWith<IllegalArgumentException> { ProviderConfig.LocalPlaylist("../secret", "x") }
    }

    @Test
    fun aCopyLoadsLikeALink() = runBlocking {
        val id = "0123456789abcdef01234567"
        val playlist = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",News One\nhttps://example.com/news.m3u8\n#EXTINF:-1 group-title=\"Kids\",Toons\nhttps://example.com/toons.m3u8\n"
        val noNetwork = object : Fetcher {
            override suspend fun <T> fetch(url: dev.hew7.tv.core.net.ProviderUrl, maxBytes: Long, unpackedMaxBytes: Long?, headers: Map<String, String>, read: (okio.BufferedSource) -> T): T =
                error("a picked file must never be fetched")
        }
        val items = ArrayList<CatalogItem>()
        val sink = object : CatalogSink {
            override fun category(category: Category) {}
            override fun item(item: CatalogItem) { items += item }
        }
        val summary = ProviderLoader(noNetwork, readLocal = { if (it == id) source(playlist) else null })
            .load(ProviderConfig.LocalPlaylist(id, "My list.m3u"), sink) {}
        assertEquals(2, summary.live)
        assertEquals(listOf("News One", "Toons"), items.map { it.name })
    }
}
