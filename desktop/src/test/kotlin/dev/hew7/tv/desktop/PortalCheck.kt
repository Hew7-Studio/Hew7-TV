package dev.hew7.tv.desktop

import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.RequestPolicy
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.CatalogItem
import dev.hew7.tv.core.provider.CatalogSink
import dev.hew7.tv.core.provider.Category
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.ProviderConfig
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.core.provider.stalker.StalkerClient
import dev.hew7.tv.core.security.Secret
import dev.hew7.tv.data.OkHttpFetcher
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The Stalker client against a local test portal (made-up data, never a real provider):
 * -Phew7tv.testPortal="http://127.0.0.1:<port>/c/ <MAC>". Skipped without it. Prints what each
 * section of the app would show.
 */
class PortalCheck {
    private val setup = System.getProperty("hew7tv.testPortal")?.split(' ')?.takeIf { it.size == 2 }

    private class Collected : CatalogSink {
        val categories = ArrayList<Category>()
        val items = ArrayList<CatalogItem>()
        override fun category(category: Category) { categories += category }
        override fun item(item: CatalogItem) { items += item }
    }

    private fun client(address: String, mac: String): StalkerClient {
        val portal = (ProviderUrl.parse(address) as UrlCheck.Valid).url
        return StalkerClient(OkHttpFetcher(RequestPolicy(setOf(portal.host))), ProviderConfig.Stalker(portal, Secret(mac), allowInsecure = true), "Europe/London")
    }

    @Test
    fun loadsEverySectionAndPlayLinks() = runBlocking {
        val (address, mac) = setup ?: return@runBlocking
        val c = client(address, mac)
        val account = c.signIn()
        println("PORTAL account: ${account.status}, expires ${account.expiresAt}, sections ${account.sections}")
        assertEquals(listOf("tv", "vclub", "sclub", "radio", "tv_archive"), account.sections)
        val got = Collected()
        val live = c.loadLive(got) {}
        val vodCategories = c.loadVodCategories(got)
        // As a MAG box does: each category's first page when it opens.
        for (cat in got.categories.filter { it.kind != ContentKind.LIVE }.toList()) c.vodPage(cat.id, 1)?.items?.let(got.items::addAll)
        println("PORTAL live: ${live.first} groups, ${live.second} channels, ${live.third} skipped")
        println("PORTAL vod: $vodCategories categories, ${got.items.count { it.kind == ContentKind.MOVIE }} movies, ${got.items.count { it.kind == ContentKind.SERIES }} series")
        for (kind in ContentKind.entries) {
            println("PORTAL ${kind.name} groups: " + got.categories.filter { it.kind == kind }.joinToString { "${it.name} (${got.items.count { i -> i.kind == kind && i.categoryId == it.id }})" })
        }
        assertTrue(live.second > 0 && got.items.any { it.kind == ContentKind.MOVIE } && got.items.any { it.kind == ContentKind.SERIES })
        // A channel and a film each turn into a play address.
        for (kind in listOf(ContentKind.LIVE, ContentKind.MOVIE)) {
            val locator = got.items.first { it.kind == kind }.stream as StreamLocator.Stalker
            println("PORTAL ${kind.name} plays from host ${c.playAddress(locator).host}")
        }
        // Series: the old style (in the Video Club) and the newer Series section.
        for (s in got.items.filter { it.kind == ContentKind.SERIES }) {
            val d = c.seriesDetails(s.id)
            println("PORTAL series \"${s.name}\": " + d.seasons.joinToString { "${it.name} (${it.episodes.size} episodes)" })
            assertTrue(d.seasons.isNotEmpty())
        }
    }

    @Test
    fun anUnknownMacIsAWrongLogin() = runBlocking {
        val (address, _) = setup ?: return@runBlocking
        val e = assertFailsWith<ProviderException> { client(address, "00:1A:79:00:00:01").signIn() }
        assertEquals(ProviderError.WRONG_LOGIN, e.error)
    }
}
