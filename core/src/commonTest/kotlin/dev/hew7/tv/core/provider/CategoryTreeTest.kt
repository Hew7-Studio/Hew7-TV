package dev.hew7.tv.core.provider

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CategoryTreeTest {
    private fun row(id: String, name: String, parent: String? = null, count: Int = 1) = CategoryTree.Row(id, name, parent, count)

    private fun names(nodes: List<CategoryNode>): List<String> = nodes.map { it.name }

    @Test
    fun flatListStaysFlat() {
        val tree = CategoryTree.build(listOf(row("1", "News"), row("2", "Sport"), row("3", "Kids")))
        assertEquals(listOf("News", "Sport", "Kids"), names(tree))
        assertTrue(tree.all { it.children.isEmpty() })
    }

    @Test
    fun providerParentsNestAndCountUp() {
        val tree = CategoryTree.build(
            listOf(row("10", "Sports", count = 0), row("11", "Football", "10", 5), row("12", "Tennis", "10", 2), row("20", "News", count = 3)),
        )
        assertEquals(listOf("Sports", "News"), names(tree))
        val sports = tree[0]
        assertEquals(7, sports.count)
        assertEquals(setOf("10", "11", "12"), sports.ids)
        assertEquals(listOf("Football", "Tennis"), names(sports.children))
    }

    @Test
    fun brokenParentLinksAreIgnored() {
        val tree = CategoryTree.build(
            listOf(row("a", "A", "b"), row("b", "B", "a"), row("c", "C", "c"), row("d", "D", "missing")),
        )
        // The loop a↔b, the self link and the unknown parent all leave the categories at the top.
        assertEquals(listOf("A", "B", "C", "D"), names(tree))
    }

    @Test
    fun sharedPrefixesMakeALevel() {
        val tree = CategoryTree.build(
            listOf(row("1", "UK | Sports"), row("2", "UK | News"), row("3", "|US| Movies"), row("4", "US: Kids"), row("5", "Music")),
        )
        assertEquals(listOf("UK", "US", "Music"), names(tree))
        assertEquals(listOf("Sports", "News"), names(tree[0].children))
        assertEquals(listOf("Movies", "Kids"), names(tree[1].children))
        assertTrue(tree[0].isMade)
        assertEquals(setOf("1", "2"), tree[0].ids)
    }

    @Test
    fun deeperLevelsNestAgain() {
        val tree = CategoryTree.build(
            listOf(row("1", "UK | Sports | Football"), row("2", "UK | Sports | Tennis"), row("3", "UK | News"), row("4", "Other")),
        )
        val uk = tree.single { it.name == "UK" }
        val sports = uk.children.single { it.name == "Sports" }
        assertEquals(listOf("Football", "Tennis"), names(sports.children))
        assertEquals(3, uk.count)
    }

    @Test
    fun aPrefixEverySiblingSharesIsDropped() {
        val tree = CategoryTree.build(listOf(row("1", "VOD: Action"), row("2", "VOD: Drama")))
        assertEquals(listOf("Action", "Drama"), names(tree))
        // Taken off again, and then the next prefix can make levels.
        val deeper = CategoryTree.build(listOf(row("1", "VOD | EN | Action"), row("2", "VOD | EN | Drama"), row("3", "VOD | FR | Drame")))
        assertEquals(listOf("EN", "FR | Drame"), names(deeper))
    }

    @Test
    fun tagsAndShortCodesMakeLevels() {
        assertEquals("EN" to "Action", CategoryTree.splitName("[EN] Action"))
        assertEquals("UK" to "News", CategoryTree.splitName("(UK) News"))
        assertEquals("EN" to "Action", CategoryTree.splitName("EN Action"))
        assertNull(CategoryTree.splitName("Action Movies"))
        val tree = CategoryTree.build(listOf(row("1", "EN Action"), row("2", "EN Drama"), row("3", "Kids")))
        assertEquals(listOf("EN", "Kids"), names(tree))
    }

    @Test
    fun aSiblingNamedLikeThePrefixBecomesTheLevel() {
        val tree = CategoryTree.build(listOf(row("uk", "UK", count = 4), row("1", "UK | Sports"), row("2", "UK | News"), row("3", "Music")))
        val uk = tree.first()
        assertEquals("uk", uk.key)
        assertEquals(6, uk.count)
        assertEquals(listOf("Sports", "News"), names(uk.children))
    }

    @Test
    fun emptyCategoriesAreLeftOut() {
        val tree = CategoryTree.build(listOf(row("1", "Empty", count = 0), row("2", "Full")))
        assertEquals(listOf("Full"), names(tree))
    }

    @Test
    fun namesWithoutASeparatorDontSplit() {
        assertNull(CategoryTree.splitName("24/7 Movies"))
        assertNull(CategoryTree.splitName("Sky-Sports"))
        assertEquals("UK" to "SPORTS", CategoryTree.splitName("|UK| SPORTS"))
        assertEquals("EN" to "Kids", CategoryTree.splitName("EN - Kids"))
    }

    @Test
    fun manyCategoriesBuildQuickly() {
        val rows = (0 until 20_000).map { row("$it", "Country ${it % 50} | Group $it") }
        val tree = CategoryTree.build(rows)
        assertEquals(50, tree.size)
        assertEquals(20_000, tree.sumOf { it.count })
    }
}
