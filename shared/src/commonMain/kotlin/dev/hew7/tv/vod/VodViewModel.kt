package dev.hew7.tv.vod

import dev.hew7.tv.i18n.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.data.CategoryLevels
import dev.hew7.tv.data.LiveGroup
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.VodItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Holds the Movies and Series screens' state, so returning from a details page lands where you were. */
// Given the repository rather than an Android Application, so it runs on every system.
class VodViewModel(val repo: ProviderRepository) : ViewModel() {
    val movies = VodBrowser(ContentKind.MOVIE, repo, viewModelScope)
    val series = VodBrowser(ContentKind.SERIES, repo, viewModelScope)

    fun browser(kind: ContentKind) = if (kind == ContentKind.MOVIE) movies else series

    init {
        // A portal's pages arriving in the background: counts and titles update in place.
        viewModelScope.launch {
            repo.portalVersion.collect { if (it > 0) { movies.refreshQuietly(); series.refreshQuietly() } }
        }
    }

    fun invalidate() {
        movies.invalidate()
        series.invalidate()
    }
}

class VodBrowser(val kind: ContentKind, private val repo: ProviderRepository, private val scope: CoroutineScope) {
    /** The category levels; the chips show one at a time. */
    val levels = CategoryLevels(kind, repo)

    /** Continue watching and All, ahead of the outermost level. */
    private var topRows: List<LiveGroup> = emptyList()

    /** Asks the screen to move focus to this chip (after opening or leaving a level). */
    var groupFocusRequest by mutableStateOf<Int?>(null)

    private var groupsState by mutableStateOf<List<LiveGroup>>(emptyList())
    var groups: List<LiveGroup>
        get() = groupsState
        private set(value) { groupsState = value; checkUnknown(value) }

    /** Portal categories already checked this session (or being checked). */
    private val checked = HashSet<String>()

    /**
     * A portal doesn't say how much each category holds until it's asked, so categories never opened
     * show with nothing known. The ones on screen are asked quietly (a few, one at a time); those that
     * turn out empty then drop out of the chips, so no one opens a category with nothing inside.
     */
    private fun checkUnknown(rows: List<LiveGroup>) {
        if (!repo.isPortal()) return
        val unknown = rows.filter { it.count == 0 && !it.isUp && !it.hasChildren && it.id != ALL && it.id != CONTINUE && checked.add(it.id) }
            .take(CHECK_AT_ONCE).map { it.id }
        if (unknown.isNotEmpty()) scope.launch { repo.checkPortalCategories(kind, unknown) }
    }
    /** How far each film was watched (0–1, by id), for the line on its poster wherever it's listed. */
    var progress by mutableStateOf<Map<String, dev.hew7.tv.data.WatchProgress>>(emptyMap())
        private set

    /** Films watched to the end (or marked so), by id, for the ✓ on their posters. */
    var watched by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Reads [progress] again (the screen does on opening, so a film just watched shows where it was left). */
    fun refreshProgress() {
        if (kind != ContentKind.MOVIE) return
        scope.launch {
            progress = runCatching { repo.continueWatching(ContentKind.MOVIE).associateBy { it.itemId } }.getOrDefault(emptyMap())
            watched = repo.watchedFilms()
        }
    }
    var selectedGroup by mutableStateOf(ALL)
        private set
    var items by mutableStateOf<List<VodItem>>(emptyList())
        private set
    var focusedIndex by mutableIntStateOf(0)

    /** The title in focus, by id: coming back lands on it even if titles arrived above it meanwhile. */
    var focusedId: String? = null
    var loading by mutableStateOf(true)
        private set

    /** Asks the screen to move focus to this item (first load, or coming back from details). */
    var focusRequest by mutableStateOf<Int?>(null)

    private var groupJob: Job? = null
    private var loaded = false
    /** True once the lists were shown at least once (a later reload keeps the place). */
    private var shownBefore = false

    /**
     * Loads on first visit; afterwards only the "Continue Watching" row is refreshed. Coming back
     * (from a title's page, say) the category and title stay as they were: focus is put back on the
     * title at once, and nothing passed on the way there switches the category.
     */
    fun open() {
        if (!loaded) return reload(keepPlace = shownBefore)
        groupJob?.cancel()
        focusRequest = focusedId?.let { id -> items.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: focusedIndex
        scope.launch { refreshContinue() }
    }

    /**
     * Reads the lists again. From the top bar it starts at Continue Watching (or All); with
     * [keepPlace] (lists changed in the background, groups hidden or unlocked) the opened categories,
     * the category and the title in focus are put back, if they're still there.
     */
    fun reload(keepPlace: Boolean = false) {
        val keepPath = if (keepPlace) levels.path.map { it.key } else emptyList()
        val keepGroup = if (keepPlace) selectedGroup else null
        val keepItem = if (keepPlace) items.getOrNull(focusedIndex)?.id else null
        loaded = true
        shownBefore = true
        groupJob?.cancel()
        loading = true
        scope.launch {
            val cont = continueItems()
            val all = LiveGroup(ALL, tr("All"), repo.count(kind))
            levels.reset(repo.categoryTree(kind))
            for (key in keepPath) if (!levels.open(key)) break
            topRows = listOfNotNull(cont.takeIf { it.isNotEmpty() }?.let { LiveGroup(CONTINUE, tr("Continue Watching"), it.size) }, all)
            groups = levels.rows(topRows)
            val kept = keepGroup?.takeIf { g ->
                when (g) {
                    ALL -> true
                    CONTINUE -> cont.isNotEmpty()
                    else -> !isLocked(g) && (levels.node(g) != null || groups.any { it.id == g })
                }
            }
            if (kept != null) {
                selectedGroup = kept
                if (kept == CONTINUE) items = cont else show(kept)
                val at = keepItem?.let { id -> items.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: 0
                focusedIndex = at
                loading = false
                focusRequest = at
                return@launch
            }
            selectedGroup = if (cont.isNotEmpty()) CONTINUE else ALL
            focusedIndex = 0
            val ready = {
                loading = false
                focusRequest = 0
            }
            if (cont.isNotEmpty()) { items = cont; ready() } else show(ALL, ready)
        }
    }

    private suspend fun fetch(id: String, limit: Int): List<VodItem> = when (id) {
        CONTINUE -> continueItems()
        ALL -> repo.vodItems(kind, null, limit)
        else -> levels.node(id)?.let { repo.vodItemsIn(kind, it, limit) } ?: repo.vodItems(kind, id, limit)
    }

    /**
     * Shows [id]'s newest posters at once, then the rest once they're read: "All" can hold tens of
     * thousands, and reading them all first kept the screen empty for seconds. The first page is the
     * start of the full list (same order), so nothing on screen moves when the rest arrives.
     */
    private suspend fun show(id: String, firstShown: () -> Unit = {}) {
        val first = fetch(id, FIRST_PAGE)
        items = first
        firstShown()
        if (id != CONTINUE && first.size >= FIRST_PAGE) items = fetch(id, Int.MAX_VALUE)
        // A portal category with little here yet: its next page straight away.
        if (id != CONTINUE && items.size < PORTAL_PAGE) more()
    }

    private var moreJob: Job? = null

    /**
     * A portal (as a MAG box): the next page of the category being shown, asked for as you near the
     * end of what's here. Nothing for other providers, which have everything already.
     */
    fun more() {
        val group = selectedGroup
        if (group == CONTINUE || moreJob?.isActive == true || !repo.isPortal()) return
        moreJob = scope.launch {
            val ids = if (group == ALL) null else levels.node(group)?.ids?.toList() ?: listOf(group)
            if (repo.portalMore(kind, ids) && selectedGroup == group) items = fetch(group, Int.MAX_VALUE)
        }
    }

    /**
     * Reads the categories and the shown list again where they are, without moving focus or the
     * list: a portal's pages came in, so counts grew and titles were added at the end.
     */
    fun refreshQuietly() {
        if (!loaded || loading) return
        scope.launch {
            val path = levels.path.map { it.key }
            levels.reset(repo.categoryTree(kind))
            for (key in path) if (!levels.open(key)) break
            val all = LiveGroup(ALL, tr("All"), repo.count(kind))
            topRows = topRows.filter { it.id != ALL } + all
            groups = levels.rows(topRows)
            if (selectedGroup != CONTINUE) {
                items = fetch(selectedGroup, Int.MAX_VALUE)
                // The title in focus keeps its place even when new ones arrive above it.
                focusedId?.let { id -> items.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { focusedIndex = it } }
            }
        }
    }

    private suspend fun continueItems(): List<VodItem> {
        // A portal's Video Club holds its series too (as on a MAG box): their episodes left part-way count here.
        val kinds = if (kind == ContentKind.MOVIE && repo.isPortal()) listOf(ContentKind.MOVIE, ContentKind.SERIES) else listOf(kind)
        return kinds.flatMap { k -> repo.continueWatching(k) }.sortedByDescending { it.updatedAt }
            .mapNotNull { p -> repo.vodItem(p.kind, p.itemId)?.takeIf { it.groupId == null || !it.groupId.startsWith(dev.hew7.tv.core.provider.stalker.StalkerClient.SERIES_MODULE) || p.kind == kind } }
            .distinctBy { it.kind.name + it.id }
            .filter { repo.isVisible(it.kind, it.groupId) && !repo.isAdultGroup(it.kind, it.groupId) }
    }

    /** Lists need reading again (groups hidden or unlocked in Settings, or a PIN entered). */
    fun invalidate() {
        loaded = false
    }

    /** A locked group's content can't load (or even be peeked at by focusing it) until the PIN is entered. */
    fun isLocked(id: String): Boolean {
        groups.firstOrNull { it.id == id }?.let { return it.locked }
        val node = levels.node(id) ?: return false
        val locked = repo.lockedGroups(kind)
        return node.ids.isNotEmpty() && node.ids.all { it in locked }
    }

    /** OK on a category with levels inside: show that level, focus on its first category. */
    fun open(id: String): Boolean {
        if (isLocked(id) || !levels.open(id)) return false
        groups = levels.rows(topRows)
        groupFocusRequest = 1.coerceAtMost(groups.lastIndex)
        return true
    }

    /** Back out one level, focus on the category just left. False at the top. */
    fun up(): Boolean {
        val left = levels.up() ?: return false
        groups = levels.rows(topRows)
        groupFocusRequest = groups.indexOfFirst { it.id == left.key }.coerceAtLeast(0)
        return true
    }

    /** Takes [item] out of Continue Watching (its saved spot is cleared) and refreshes the list. */
    fun forget(item: VodItem) {
        scope.launch {
            repo.forgetWatching(kind, item.id)
            refreshContinue()
        }
    }

    private suspend fun refreshContinue() {
        val cont = continueItems()
        topRows = listOfNotNull(cont.takeIf { it.isNotEmpty() }?.let { LiveGroup(CONTINUE, tr("Continue Watching"), it.size) }) + topRows.filter { it.id != CONTINUE }
        groups = levels.rows(topRows)
        if (selectedGroup == CONTINUE) {
            if (cont.isEmpty()) { selectedGroup = ALL; show(ALL) } else items = cont
            focusedIndex = focusedIndex.coerceAtMost((items.size - 1).coerceAtLeast(0))
        }
        focusRequest = focusedIndex
    }

    /** Called when a group gets focus; waits briefly so scrolling past groups doesn't load each one. */
    fun showGroup(id: String) {
        // Not while focus is being put back on a title: a category passed on the way mustn't switch the list.
        if (id == selectedGroup || isLocked(id) || focusRequest != null) return
        groupJob?.cancel()
        groupJob = scope.launch {
            delay(250)
            if (focusRequest != null) return@launch
            selectedGroup = id
            focusedIndex = 0
            show(id)
        }
    }

    companion object {
        /** How many unknown portal categories are checked per level shown. */
        private const val CHECK_AT_ONCE = 10

        const val ALL = "\u0000all"
        const val CONTINUE = "\u0000continue"

        /** Posters shown before the rest of a category is read: a good few screens' worth. */
        private const val FIRST_PAGE = 240
        /** A portal page's size: fewer than this in a category means more should be asked for. */
        private const val PORTAL_PAGE = 14
    }
}
