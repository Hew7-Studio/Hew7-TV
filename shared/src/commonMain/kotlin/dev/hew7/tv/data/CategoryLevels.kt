package dev.hew7.tv.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.hew7.tv.core.provider.CategoryNode
import dev.hew7.tv.core.provider.ContentKind

/**
 * Which level of the category tree a group list shows. One level is on screen at a time: an opened
 * category's name sits at the top as "‹ name" (it shows everything inside and goes back up), and the
 * levels further out fold into the list's heading, so deep trees stay quick to move through.
 */
class CategoryLevels(private val kind: ContentKind, private val repo: ProviderRepository) {
    private val index = HashMap<String, CategoryNode>()
    private var roots: List<CategoryNode> = emptyList()

    /** The opened categories, outermost first; empty at the top level. */
    var path by mutableStateOf<List<CategoryNode>>(emptyList())
        private set

    fun reset(tree: List<CategoryNode>) {
        roots = tree
        index.clear()
        fun add(nodes: List<CategoryNode>) { for (n in nodes) { index[n.key] = n; add(n.children) } }
        add(tree)
        path = emptyList()
    }

    fun node(id: String?): CategoryNode? = id?.let(index::get)

    /** The rows of the level shown; [top] (All, Favourites…) lead the outermost level only. */
    fun rows(top: List<LiveGroup>): List<LiveGroup> {
        val locked = repo.lockedGroups(kind)
        fun row(n: CategoryNode) = LiveGroup(
            n.key, n.name, n.count,
            locked = n.ids.isNotEmpty() && (if (n.isMade) n.ids.all { it in locked } else n.key in locked),
            hasChildren = n.children.isNotEmpty(),
        )
        val open = path.lastOrNull() ?: return top + roots.map(::row)
        return listOf(row(open).copy(hasChildren = false, isUp = true)) + open.children.map(::row)
    }

    /** Opens [id]'s level; false when it has nothing inside. */
    fun open(id: String): Boolean {
        val n = index[id]?.takeIf { it.children.isNotEmpty() } ?: return false
        path = path + n
        return true
    }

    /**
     * Opens the levels down to the category that holds the provider's group [groupId] and returns
     * that category's key (the row to select), or null when no category holds it.
     */
    fun openTo(groupId: String): String? {
        fun find(nodes: List<CategoryNode>, trail: List<CategoryNode>): List<CategoryNode>? {
            val n = nodes.firstOrNull { groupId in it.ids } ?: return null
            val t = trail + n
            // Deeper while a level below still holds the group; a category with its own channels stops here.
            return if (n.key == groupId) t else find(n.children, t) ?: t
        }
        val chain = find(roots, emptyList()) ?: return null
        path = chain.dropLast(1)
        return chain.last().key
    }

    /** Goes back out one level; returns the category just left, or null at the top. */
    fun up(): CategoryNode? {
        val left = path.lastOrNull() ?: return null
        path = path.dropLast(1)
        return left
    }

    /** The levels folded away above the one shown, for the heading: "UK", or "… › UK" deeper down. */
    fun folded(): String? = when {
        path.size < 2 -> null
        path.size == 2 -> path[0].name
        else -> "… › " + path[path.size - 2].name
    }
}
