package dev.hew7.tv.core.provider

/**
 * A category as the lists show it: a provider category, or a level made from a shared name prefix
 * ("UK | Sports" and "UK | News" sit under "UK"). Choosing a node shows everything in it and below.
 */
class CategoryNode(
    /** The provider's category id, or [CategoryTree.MADE] plus a path for a level made from names. */
    val key: String,
    /** The name at this level: "Sports" under "UK", not "UK | Sports". */
    val name: String,
    /** Provider category ids in this node and every level below it. */
    val ids: Set<String>,
    /** Items in this node and below. */
    val count: Int,
    val children: List<CategoryNode>,
) {
    val isMade: Boolean get() = key.startsWith(CategoryTree.MADE)
}

/**
 * Builds the category tree from a provider's flat list, with no limit on how many categories or
 * levels there are (only a cap on depth, against loops and absurd data).
 *
 * Two sources of nesting, in this order:
 *  1. The provider's own parent links (Xtream's `parent_id`). Links to unknown ids, to itself, or
 *     that loop are ignored, and the category stays at the top.
 *  2. Shared name prefixes among siblings, split at "|", "»", ":" or " - ". A level is made only when
 *     two or more siblings share the prefix, and never when every sibling does (that would add a
 *     level holding everything). A sibling named exactly like the prefix becomes that level.
 *
 * Empty categories are left out unless something below them has items. Pure and side-effect free.
 */
object CategoryTree {
    /** One row from the catalog: [count] is the category's own items. */
    /** [keep]: listed even with no items yet (a portal category whose titles haven't been asked for). */
    class Row(val id: String, val name: String, val parentId: String?, val count: Int, val keep: Boolean = false)

    /** Starts the key of a level made from names; provider ids are cleaned text and never contain it. */
    const val MADE = "\u0001"

    const val MAX_DEPTH = 8

    private val SEPARATOR = Regex("""\s*(?:\||»|:|\s-\s)\s*""")
    private val TAG = Regex("""[\[(]([^\])]{1,12})[\])]\s*(\S.*)""")
    /** A short capital code and a word ("EN Action", "UK News"): a group only when siblings share it. */
    private val SHORT_CODE = Regex("""([A-Z]{2,3})\s+(\p{L}.*)""")

    fun build(rows: List<Row>): List<CategoryNode> {
        val byId = LinkedHashMap<String, Row>(rows.size * 2)
        for (r in rows) byId.putIfAbsent(r.id, r)
        val children = HashMap<String?, MutableList<Row>>()
        for (r in byId.values) children.getOrPut(parentOf(r, byId)) { ArrayList() } += r
        return grouped(nodesUnder(null, children, 0), parentKey = "", depth = 0)
    }

    /** The row's parent when the link is usable: known, not itself, no loop, not too deep. */
    private fun parentOf(row: Row, byId: Map<String, Row>): String? {
        val parent = row.parentId?.takeIf { it != row.id && it in byId } ?: return null
        val seen = HashSet<String>().apply { add(row.id) }
        var at: String? = parent
        var depth = 0
        while (at != null) {
            if (!seen.add(at) || ++depth > MAX_DEPTH) return null
            at = byId[at]?.parentId?.takeIf { it in byId }
        }
        return parent
    }

    private fun nodesUnder(parent: String?, children: Map<String?, List<Row>>, depth: Int): List<Raw> =
        children[parent].orEmpty().map { r ->
            Raw(r.id, r.name, r.count, if (depth < MAX_DEPTH) nodesUnder(r.id, children, depth + 1) else emptyList(), r.keep)
        }

    /** A node before naming levels are added and totals are counted. */
    private class Raw(val key: String, val name: String, val own: Int, val children: List<Raw>, val keep: Boolean = false)

    private fun grouped(given: List<Raw>, parentKey: String, depth: Int): List<CategoryNode> {
        val siblings = withoutCommonPrefix(given)
        val split = siblings.map { splitName(it.name) }
        // Prefixes shared by two or more siblings, but not by all of them.
        val shared = split.mapNotNull { it?.first?.lowercase() }.groupingBy { it }.eachCount()
            .filter { (_, n) -> n >= 2 && n < siblings.size }.keys
        val canGroup = depth < MAX_DEPTH && shared.isNotEmpty()

        val out = ArrayList<CategoryNode>()
        val made = HashMap<String, MutableList<Raw>>()
        // A sibling named exactly like a shared prefix becomes that level (its own items stay in it).
        val owner = HashMap<String, Raw>()
        if (canGroup) for ((i, s) in siblings.withIndex()) {
            val k = siblings[i].name.trim().lowercase()
            if (split[i] == null && k in shared) owner.putIfAbsent(k, s)
        }
        // Keeps the provider's order: a made level sits where its first member (or owner) was.
        val order = ArrayList<Any>()
        val placed = HashSet<String>()
        for ((i, s) in siblings.withIndex()) {
            val prefix = split[i]?.first?.lowercase()
            val asOwner = siblings[i].name.trim().lowercase().takeIf { canGroup && split[i] == null && owner[it] === s }
            when {
                asOwner != null -> { if (placed.add(asOwner)) order += asOwner }
                canGroup && prefix != null && prefix in shared -> {
                    made.getOrPut(prefix) { ArrayList() } += Raw(s.key, split[i]!!.second, s.own, s.children, s.keep)
                    if (placed.add(prefix)) order += prefix
                }
                else -> order += s
            }
        }
        for (entry in order) {
            var keep = false
            val node = when (entry) {
                is Raw -> { keep = entry.keep; finish(entry.key, entry.name, entry.own, grouped(entry.children, entry.key, depth + 1)) }
                else -> {
                    val prefix = entry as String
                    val own = owner[prefix]
                    val members = made[prefix].orEmpty()
                    keep = own?.keep == true || members.any { it.keep }
                    val key = own?.key ?: (MADE + parentKey + "/" + prefix)
                    val name = own?.name?.trim() ?: displayPrefix(siblings, prefix)
                    finish(key, name, own?.own ?: 0, grouped(own?.children.orEmpty() + members, key, depth + 1))
                }
            }
            if (node.count > 0 || keep || node.children.isNotEmpty()) out += node
        }
        return out
    }

    private fun finish(key: String, name: String, own: Int, children: List<CategoryNode>): CategoryNode {
        val ids = if (key.startsWith(MADE)) HashSet<String>() else hashSetOf(key)
        children.forEach { ids += it.ids }
        return CategoryNode(key, name, ids, own + children.sumOf { it.count }, children)
    }

    /**
     * A prefix every sibling shares says nothing ("VOD: Action", "VOD: Drama"), so it's taken off
     * their names; done again while one is left ("VOD | EN | Action"), never leaving a name empty.
     */
    private fun withoutCommonPrefix(siblings: List<Raw>): List<Raw> {
        var list = siblings
        repeat(MAX_DEPTH) {
            if (list.size < 2) return list
            val split = list.map { splitName(it.name) ?: return list }
            if (split.map { it.first.lowercase() }.distinct().size != 1) return list
            list = list.mapIndexed { i, r -> Raw(r.key, split[i].second, r.own, r.children, r.keep) }
        }
        return list
    }

    /** The prefix as the first sibling wrote it. */
    private fun displayPrefix(siblings: List<Raw>, prefix: String): String =
        siblings.firstNotNullOfOrNull { s -> splitName(s.name)?.first?.takeIf { it.lowercase() == prefix } } ?: prefix

    /** "UK | Sports" → ("UK", "Sports"); "|UK| SPORTS" → ("UK", "SPORTS"); null when there's no split. */
    internal fun splitName(name: String): Pair<String, String>? {
        val trimmed = name.trim().trimStart('|', '»', ':', ' ')
        // A tag in brackets: "[EN] Action", "(UK) News".
        TAG.matchEntire(trimmed)?.let { return it.groupValues[1].trim() to it.groupValues[2].trim() }
        val m = SEPARATOR.find(trimmed) ?: return SHORT_CODE.matchEntire(trimmed)?.let { it.groupValues[1] to it.groupValues[2].trim() }
        val head = trimmed.substring(0, m.range.first).trim()
        val rest = trimmed.substring(m.range.last + 1).trim().trimStart('|', '»', ':', ' ').trim()
        return if (head.isEmpty() || rest.isEmpty()) null else head to rest
    }
}
