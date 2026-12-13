package dev.hew7.tv.desktop

import dev.hew7.tv.core.provider.CatalogItem
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.LoadSummary
import dev.hew7.tv.data.CatalogDb
import dev.hew7.tv.data.WatchProgress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A catalogue load must not hold the database's write lock while it downloads: another thread's
 * small write (watch progress, a reminder) goes through at once instead of failing with
 * "database is locked" after the busy timeout, as it did when the whole load was one transaction.
 */
class CatalogWriteTest {
    private fun item(n: Int) = CatalogItem(ContentKind.LIVE, "c$n", "Channel $n", n, null, null, null, null, null, null)

    @Test
    fun otherWritesGoThroughDuringALoad() {
        val folder = Files.createTempDirectory("hew7-db-test")
        val db = CatalogDb(DesktopSqlFiles(folder))
        val loader = Executors.newSingleThreadExecutor()
        val other = Executors.newSingleThreadExecutor()
        try {
            // A load half done, still open (the download would still be going on).
            val writer = loader.submit<CatalogDb.Writer> { db.beginReplace().also { w -> repeat(5_000) { w.item(item(it)) } } }.get(30, TimeUnit.SECONDS)
            val started = System.nanoTime()
            other.submit { db.saveProgress(WatchProgress("m:1", ContentKind.MOVIE, "1", null, "Film", null, 1_000, 2_000, 1)) }.get(30, TimeUnit.SECONDS)
            val waitedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue(waitedMs < 2_000, "a small write waited $waitedMs ms for the load")
            loader.submit { writer.commit(LoadSummary(5_000, 0, 0, 0, 0, null), "test", insecure = false) }.get(30, TimeUnit.SECONDS)
            assertEquals(5_000, loader.submit<Int> { db.summary()?.live ?: -1 }.get(30, TimeUnit.SECONDS))
        } finally {
            loader.shutdownNow()
            other.shutdownNow()
        }
    }
}
