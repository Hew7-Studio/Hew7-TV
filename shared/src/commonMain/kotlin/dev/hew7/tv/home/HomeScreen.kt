package dev.hew7.tv.home

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.Sections
import dev.hew7.tv.ui.glass
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberCoroutineScope
import dev.hew7.tv.ui.ConfirmDialog
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.screenBackground
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import coil3.ImageLoader
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.data.GuideEntry
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.VodItem
import dev.hew7.tv.data.WatchProgress
import dev.hew7.tv.live.Logo
import dev.hew7.tv.player.clock
import dev.hew7.tv.ui.GuideFormat
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.CalmScrolling
import dev.hew7.tv.ui.showWholeRowOnEnter
import dev.hew7.tv.ui.LandOnTab
import dev.hew7.tv.ui.PillButton
import dev.hew7.tv.ui.Tab
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.ui.TopBar
import dev.hew7.tv.ui.Track
import dev.hew7.tv.ui.glideOnMove
import dev.hew7.tv.ui.lift
import dev.hew7.tv.ui.sectionContent
import dev.hew7.tv.vod.Poster
import dev.hew7.tv.vod.PosterCard

/** What the top bar's round buttons and the screens below it can ask for. */
class Nav(
    val tab: (Tab) -> Unit,
    val search: () -> Unit,
    val reload: () -> Unit,
    val settings: () -> Unit,
    /** The top bar's Search and Settings buttons, so focus can return to them when their panel closes. */
    val searchFocus: FocusRequester? = null,
    val settingsFocus: FocusRequester? = null,
    /** True when the screen has just been opened from the top bar (or at start), not come back to. */
    val landOnTab: Boolean = false,
)

private class HomeRows(
    val resume: List<Pair<VodItem, WatchProgress>>,
    val favourites: List<LiveChannel>,
    /** Favourites, or recently watched channels when there are none: for the On now card only. */
    val onNowChannels: List<LiveChannel>,
    val onNow: Map<String, GuideEntry>,
    val movies: List<VodItem>,
    val series: List<VodItem>,
    /** Recently watched channels (a portal's Home shows them as a row of their own). */
    val recent: List<LiveChannel> = emptyList(),
    /** A MAG portal: Home is "where you left off" (resume and recent rows, no newly added rows). */
    val portal: Boolean = false,
    /** Films and series saved for later. */
    val later: List<VodItem> = emptyList(),
)

/**
 * The last Home shown, for one provider and lock state, so coming back to Home draws at once while it
 * refreshes quietly. A different provider, or locking again, starts afresh, so nothing locked shows.
 */
private var lastRows: Pair<String, HomeRows>? = null

/** The card last opened from one of Home's rows (row, position), so coming back lands on it again. */
private var lastHomeCard: Pair<String, Int>? = null

private suspend fun loadRows(repo: ProviderRepository): HomeRows {
    val progress = (repo.continueWatching(ContentKind.MOVIE) + repo.continueWatching(ContentKind.SERIES))
        .sortedByDescending { it.updatedAt }
    // One lookup per entry, stopping once the row is full.
    val resume = ArrayList<Pair<VodItem, WatchProgress>>()
    val seen = HashSet<String>()
    for (p in progress) {
        if (resume.size >= ROW) break
        if (!seen.add(p.kind.name + ":" + p.itemId)) continue
        val item = repo.vodItem(p.kind, p.itemId) ?: continue
        // Nothing for adults on Home, even while adult categories are open.
        if (repo.isVisible(p.kind, item.groupId) && !repo.isAdultGroup(p.kind, item.groupId)) resume += item to p
    }
    val favourites = repo.favouriteChannels().filterNot { repo.isAdultGroup(ContentKind.LIVE, it.groupId) }.take(ROW)
    val onNowChannels = favourites.ifEmpty { repo.recentChannels().filterNot { repo.isAdultGroup(ContentKind.LIVE, it.groupId) } }.take(ON_NOW_ROWS)
    val portal = repo.isPortal()
    val recent = if (portal) repo.recentChannels().filterNot { repo.isAdultGroup(ContentKind.LIVE, it.groupId) }.take(ROW) else emptyList()
    // Nothing for adults on Home: saved for later or not.
    val later = repo.watchLater().filterNot { repo.isAdultGroup(it.kind, it.groupId) }.take(ROW)
    if (portal) return HomeRows(resume, favourites, onNowChannels, repo.nowPlaying((favourites + onNowChannels + recent).distinctBy { it.id }), emptyList(), emptyList(), recent, portal = true, later = later)
    return HomeRows(
        resume, favourites, onNowChannels, repo.nowPlaying((favourites + onNowChannels).distinctBy { it.id }),
        repo.vodItems(ContentKind.MOVIE, null, ROW * 2).filterNot { repo.isAdultGroup(ContentKind.MOVIE, it.groupId) }.take(ROW),
        repo.vodItems(ContentKind.SERIES, null, ROW * 2).filterNot { repo.isAdultGroup(ContentKind.SERIES, it.groupId) }.take(ROW),
        later = later,
    )
}

/**
 * The home screen: a big card (what you were watching, or the newest film) beside what's on now on
 * your favourite channels, then Continue watching, Recently added movies and series, and favourite
 * channels. Everything respects hidden and locked groups.
 *
 * Moving around: ▲ from either card goes to the Home pill. From the first row, ▲ goes to the big card,
 * or to the On now card from the posters underneath it; ▼ from the On now card lands on the poster
 * under its middle.
 */
@Composable
fun HomeScreen(
    repo: ProviderRepository,
    images: ImageLoader,
    reloadError: String?,
    nav: Nav,
    /** Changes when the lists were loaded again; Home reads them again in place. */
    listsVersion: Long,
    onOpen: (VodItem) -> Unit,
    onPlay: (VodItem) -> Unit,
    onResume: (VodItem, WatchProgress) -> Unit,
    onWatch: (List<LiveChannel>, Int) -> Unit,
) {
    // What may show changes with the locks and the private space too, so they're part of the key.
    val cacheKey = repo.currentProfile() + "|" + repo.unlocked + "|" + repo.lockUnlocked + "|" + (repo.openSpace != null)
    var rows by remember { mutableStateOf(lastRows?.takeIf { it.first == cacheKey }?.second) }
    val first = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    val onNowFocus = remember { mutableMapOf<Int, FocusRequester>() }
    val firstRowFocus = remember { mutableMapOf<Int, FocusRequester>() }
    val firstRowState = rememberLazyListState()
    // The top cards' shared width (dp), measured while laying out; read only on a key press.
    val topWidth = remember { FloatArray(1) }
    val density = LocalDensity.current
    // Coming back (from a title or a channel): the card that was opened; opened from the top bar: none.
    val restoring = remember { if (nav.landOnTab) { lastHomeCard = null; null } else lastHomeCard }
    fun restoreFor(key: String) = restoring?.takeIf { it.first == key }?.second
    fun opened(key: String, index: Int) { lastHomeCard = key to index.coerceAtLeast(0) }
    // The big card and On now aren't in a row: coming back from them lands on the big card, as before.
    val heroOpen: (VodItem) -> Unit = { lastHomeCard = null; onOpen(it) }
    val heroPlay: (VodItem) -> Unit = { lastHomeCard = null; onPlay(it) }
    val heroResume: (VodItem, WatchProgress) -> Unit = { i, p -> lastHomeCard = null; onResume(i, p) }
    val onNowWatch: (List<LiveChannel>, Int) -> Unit = { l, i -> lastHomeCard = null; onWatch(l, i) }

    LaunchedEffect(listsVersion, cacheKey) {
        val fresh = loadRows(repo)
        lastRows = cacheKey to fresh
        rows = fresh
    }

    // A Continue Watching poster asked to be removed (OK held, Menu, a finger held, a right-click).
    var removing by remember { mutableStateOf<VodItem?>(null) }
    val scope = rememberCoroutineScope()
    removing?.let { item ->
        ConfirmDialog(
            tr("Remove from Continue Watching?"),
            tr("“{}” won't show here any more. It stays in your lists and plays from the start next time.", item.name),
            confirm = tr("Remove"), cancel = tr("Keep"),
            onConfirm = {
                removing = null
                scope.launch {
                    repo.forgetWatching(item.kind, item.id)
                    val fresh = loadRows(repo)
                    lastRows = cacheKey to fresh
                    rows = fresh
                }
            },
            onCancel = { removing = null },
        )
    }

    /** ▲ from the first row: the On now card from the posters under it, otherwise the big card. */
    fun upFromFirstRow(index: Int): Boolean {
        val info = firstRowState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
        val centre = with(density) { (info.offset + info.size / 2).toDp() }
        val heroEdge = (topWidth[0] * 2f / 3f).dp + CARD_GAP / 2
        val target = if (centre > heroEdge) onNowFocus.keys.maxOrNull()?.let { onNowFocus[it] } else first
        return target != null && runCatching { target.requestFocus() }.isSuccess
    }

    /** ▼ from the On now card: the poster under its middle (the card is two thirds wide while in focus). */
    fun downFromOnNow(): Boolean {
        val total = topWidth[0]
        val middle = with(density) { (total / 3f + CARD_GAP.value + total / 3f).dp.toPx() }
        val under = firstRowState.layoutInfo.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - middle) } ?: return false
        val target = firstRowFocus[under.index] ?: return false
        return runCatching { target.requestFocus() }.isSuccess
    }

    // Lists move only when the item in focus is cut off (see CalmScroll), so rows never shift as you move along them.
    CalmScrolling {
    Column(Modifier.fillMaxSize().screenBackground()) {
        TopBar(Tab.HOME, nav, tabFocus)
        if (reloadError != null) {
            Text(reloadError, color = Tokens.Warn, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 42.dp))
        }
        val r = rows
        val homeList = rememberLazyListState()
        // Coming back to a card in a row: that row scrolled into view first (the row then focuses the card).
        LaunchedEffect(r != null) {
            val back = restoring ?: return@LaunchedEffect
            val rr = r ?: return@LaunchedEffect
            val keys = listOfNotNull(
                "resumeFilms".takeIf { rr.portal && rr.resume.any { it.first.kind == ContentKind.MOVIE } },
                "resumeSeries".takeIf { rr.portal && rr.resume.any { it.first.kind == ContentKind.SERIES } },
                "recent".takeIf { rr.recent.isNotEmpty() },
                "resume".takeIf { !rr.portal && rr.resume.isNotEmpty() },
                "movies".takeIf { rr.movies.isNotEmpty() },
                "series".takeIf { rr.series.isNotEmpty() },
                "channels".takeIf { rr.favourites.isNotEmpty() },
            )
            val at = keys.indexOf(back.first)
            if (at >= 0) homeList.scrollToItem(at + 1)
        }
        LazyColumn(
            Modifier.sectionContent(tabFocus) { first }.dragScroll(homeList),
            state = homeList,
            // The rows reach 12 dp past the cards, so lifted posters and their shadows are never cut off.
            contentPadding = PaddingValues(start = 30.dp, end = 30.dp, top = 6.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (r == null) return@LazyColumn
            item("top") {
                // Living tiles: the card in focus lifts and takes the room; the other squeezes.
                var inHero by remember { mutableStateOf(false) }
                var inLive by remember { mutableStateOf(false) }
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    val total = maxWidth - CARD_GAP
                    topWidth[0] = total.value
                    // Widths change once per move; the On now card glides to its new place.
                    val heroW = total * (if (inLive) 1f / 3 else 2f / 3)
                    val card = RoundedCornerShape(18.dp)
                    // ▲ from either card goes to the Home pill, never to the other card.
                    val upToTab = Modifier.focusProperties {
                        onExit = {
                            if (requestedFocusDirection == FocusDirection.Up && runCatching { tabFocus.requestFocus() }.isFailure) cancelFocusChange()
                        }
                    }
                    Row(Modifier.fillMaxWidth().height(190.dp), horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                        HeroCard(
                            r, images, first, heroOpen, heroPlay, heroResume, { lastHomeCard = null; nav.tab(Tab.LIVE) }, squeezed = inLive,
                            Modifier.width(heroW).onFocusChanged { inHero = it.hasFocus }.lift(inHero, card, scale = 1.01f, elevation = 0.dp)
                                .then(upToTab).focusGroup(),
                        )
                        OnNowCard(
                            r, images, onNowFocus, onNowWatch,
                            Modifier.width(total - heroW).glideOnMove().onFocusChanged { inLive = it.hasFocus }.lift(inLive, card, scale = 1.01f, elevation = 0.dp)
                                .focusProperties {
                                    onExit = {
                                        when (requestedFocusDirection) {
                                            FocusDirection.Up -> if (runCatching { tabFocus.requestFocus() }.isFailure) cancelFocusChange()
                                            FocusDirection.Down -> { downFromOnNow() }
                                            else -> Unit
                                        }
                                    }
                                    // ▶ from the big card always starts at the top channel.
                                    onEnter = {
                                        if (requestedFocusDirection == FocusDirection.Right) onNowFocus[0]?.let { runCatching { it.requestFocus() } }
                                    }
                                }
                                .focusGroup(),
                        )
                    }
                }
            }
            // A portal's Home: where you left off, a row per section.
            val resumeFilms = if (r.portal) r.resume.filter { it.first.kind == ContentKind.MOVIE } else emptyList()
            val resumeSeries = if (r.portal) r.resume.filter { it.first.kind == ContentKind.SERIES } else emptyList()
            val firstRow = when {
                r.portal && resumeFilms.isNotEmpty() -> "resumeFilms"
                r.portal && resumeSeries.isNotEmpty() -> "resumeSeries"
                r.portal && r.recent.isNotEmpty() -> "recent"
                r.resume.isNotEmpty() -> "resume"
                r.later.isNotEmpty() -> "later"
                r.movies.isNotEmpty() -> "movies"
                r.series.isNotEmpty() -> "series"
                else -> "channels"
            }
            fun rowState(key: String) = if (key == firstRow) firstRowState else null
            fun rowFocus(key: String) = if (key == firstRow) firstRowFocus else null
            if (resumeFilms.isNotEmpty()) item("resumeFilms") {
                PosterRow(tr("Continue Watching") + " · " + Sections.label(Tab.MOVIES), resumeFilms, rowState("resumeFilms"), rowFocus("resumeFilms"), ::upFromFirstRow, restoreFor("resumeFilms")) { (item, p), focus ->
                    PosterCard(item, images, Modifier.width(POSTER_W), focus, progress = p.fraction, onLongClick = { removing = item }) { opened("resumeFilms", resumeFilms.indexOfFirst { it.first === item }); onResume(item, p) }
                }
            }
            if (resumeSeries.isNotEmpty()) item("resumeSeries") {
                PosterRow(tr("Continue Watching") + " · " + Sections.label(Tab.SERIES), resumeSeries, rowState("resumeSeries"), rowFocus("resumeSeries"), ::upFromFirstRow, restoreFor("resumeSeries")) { (item, p), focus ->
                    PosterCard(item, images, Modifier.width(POSTER_W), focus, progress = p.fraction, onLongClick = { removing = item }) { opened("resumeSeries", resumeSeries.indexOfFirst { it.first === item }); onResume(item, p) }
                }
            }
            if (r.recent.isNotEmpty()) item("recent") {
                PosterRow(tr("Recently Watched Channels"), r.recent, rowState("recent"), rowFocus("recent"), ::upFromFirstRow, restoreFor("recent")) { c, focus ->
                    ChannelCard(c, r.onNow[c.id], images, focus) { opened("recent", r.recent.indexOf(c)); onWatch(r.recent, r.recent.indexOf(c)) }
                }
            }
            if (!r.portal && r.resume.isNotEmpty()) item("resume") {
                PosterRow(tr("Continue Watching"), r.resume, rowState("resume"), rowFocus("resume"), ::upFromFirstRow, restoreFor("resume")) { (item, p), focus ->
                    PosterCard(item, images, Modifier.width(POSTER_W), focus, progress = p.fraction, onLongClick = { removing = item }) { opened("resume", r.resume.indexOfFirst { it.first === item }); onResume(item, p) }
                }
            }
            if (r.later.isNotEmpty()) item("later") {
                PosterRow(tr("Watch Later"), r.later, rowState("later"), rowFocus("later"), ::upFromFirstRow, restoreFor("later")) { m, focus ->
                    PosterCard(m, images, Modifier.width(POSTER_W), focus) { opened("later", r.later.indexOf(m)); onOpen(m) }
                }
            }
            if (r.movies.isNotEmpty()) item("movies") {
                PosterRow(Sections.recentlyAdded(Tab.MOVIES), r.movies, rowState("movies"), rowFocus("movies"), ::upFromFirstRow, restoreFor("movies")) { m, focus ->
                    PosterCard(m, images, Modifier.width(POSTER_W), focus) { opened("movies", r.movies.indexOf(m)); onOpen(m) }
                }
            }
            if (r.series.isNotEmpty()) item("series") {
                PosterRow(Sections.recentlyAdded(Tab.SERIES), r.series, rowState("series"), rowFocus("series"), ::upFromFirstRow, restoreFor("series")) { s, focus ->
                    PosterCard(s, images, Modifier.width(POSTER_W), focus) { opened("series", r.series.indexOf(s)); onOpen(s) }
                }
            }
            if (r.favourites.isNotEmpty()) item("channels") {
                PosterRow(tr("Favourite Channels"), r.favourites, rowState("channels"), rowFocus("channels"), ::upFromFirstRow, restoreFor("channels")) { c, focus ->
                    ChannelCard(c, r.onNow[c.id], images, focus) { opened("channels", r.favourites.indexOf(c)); onWatch(r.favourites, r.favourites.indexOf(c)) }
                }
            }
        }
    }
    }
    // Opening Home lands on its pill; coming back from a film or channel lands on the big card's button.
    LandOnTab(nav, tabFocus)
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(rows != null) {
        if (rows == null || placed) return@LaunchedEffect
        placed = true
        if (nav.landOnTab) return@LaunchedEffect
        // A card in a row puts focus back itself (PosterRow); otherwise the big card's button.
        if (restoring != null && restoring.first in setOf("resumeFilms", "resumeSeries", "recent", "resume", "movies", "series", "channels")) return@LaunchedEffect
        if (runCatching { first.requestFocus() }.isFailure) runCatching { tabFocus.requestFocus() }
    }
}

private const val ROW = 20
private const val ON_NOW_ROWS = 3
internal val POSTER_W = 98.dp
private val CARD_GAP = 15.dp

/**
 * A titled row of cards. The row has room above and below for a lifted card's grow and shadow. The
 * first row on Home gets [state] and [focus] so ▲ and ▼ can pick the card above or below.
 */
@Composable
internal fun <T> PosterRow(
    title: String,
    items: List<T>,
    state: LazyListState?,
    focus: MutableMap<Int, FocusRequester>?,
    onUp: (Int) -> Boolean,
    /** Coming back to this row: the card at this index gets focus again (the one that was opened). */
    restoreIndex: Int? = null,
    card: @Composable (T, Modifier) -> Unit,
) {
    val own = rememberLazyListState()
    val back = remember { FocusRequester() }
    if (restoreIndex != null) LaunchedEffect(Unit) {
        val i = restoreIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        (state ?: own).scrollToItem(i)
        // The card can take a few frames to appear (just back from the player): keep trying for a second.
        for (attempt in 0 until 60) {
            if (runCatching { back.requestFocus() }.isSuccess) break
            delay(16)
        }
    }
    Column(Modifier.showWholeRowOnEnter()) {
        Text(title, color = Tokens.Text, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 12.dp, top = 8.dp))
        LazyRow(
            state = state ?: own,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 16.dp),
            modifier = Modifier.dragScroll(state ?: own, vertical = false),
        ) {
            itemsIndexed(items) { index, item ->
                val restore = if (restoreIndex != null && index == restoreIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) Modifier.focusRequester(back) else Modifier
                val m = restore.then(if (focus == null) Modifier else {
                    val fr = remember { FocusRequester() }
                    DisposableEffect(index, fr) {
                        focus[index] = fr
                        onDispose { if (focus[index] === fr) focus.remove(index) }
                    }
                    Modifier.focusRequester(fr).onPreviewKeyEvent { e ->
                        e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp && onUp(index)
                    }
                })
                card(item, m)
            }
        }
    }
}

/** The big card: what you were watching (Resume), or the newest film or series, or a way into Live TV. */
@Composable
private fun HeroCard(
    r: HomeRows,
    images: ImageLoader,
    first: FocusRequester,
    onOpen: (VodItem) -> Unit,
    onPlay: (VodItem) -> Unit,
    onResume: (VodItem, WatchProgress) -> Unit,
    onLive: () -> Unit,
    squeezed: Boolean,
    modifier: Modifier,
) {
    val resume = r.resume.firstOrNull()
    val newest = r.movies.firstOrNull() ?: r.series.firstOrNull()
    val art = resume?.first ?: newest
    Row(
        modifier.fillMaxHeight().glass(RoundedCornerShape(18.dp), glow = Tokens.Accent).padding(23.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    resume != null -> {
                        val (item, p) = resume
                        Kicker(tr("Continue Watching"))
                        Title(item.name)
                        val left = if (p.durationMs > 0) clock(p.durationMs - p.positionMs) + " left" else tr("Stopped at ") + clock(p.positionMs)
                        Meta(listOfNotNull(if (item.kind == ContentKind.SERIES) tr("Series") else item.year, left))
                        Track(p.fraction, Modifier.width(220.dp).padding(top = 3.dp), height = 3.dp)
                    }
                    newest != null -> {
                        Kicker(tr("Newly Added"))
                        Title(newest.name)
                        Meta(listOfNotNull(newest.year, if (newest.kind == ContentKind.SERIES) tr("Series") else tr("Film"), newest.rating?.let { "★ ${it}" }))
                    }
                    else -> {
                        Kicker(tr("Welcome"))
                        Title(Sections.label(Tab.LIVE))
                        Meta(listOf(tr("Films and series you start will show up here.")))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val main = Modifier.focusRequester(first)
                when {
                    resume != null -> {
                        val (item, p) = resume
                        PillButton(tr("Resume"), { onResume(item, p) }, main, icon = Icons.play, rest = Tokens.Accent, restText = Tokens.OnAccent)
                        PillButton(if (item.kind == ContentKind.SERIES) tr("All Episodes") else tr("More Info"), { onOpen(item) })
                    }
                    newest != null && newest.kind == ContentKind.MOVIE && newest.locator != null -> {
                        PillButton(tr("Play"), { onPlay(newest) }, main, icon = Icons.play, rest = Tokens.Accent, restText = Tokens.OnAccent)
                        PillButton(tr("More Info"), { onOpen(newest) })
                    }
                    newest != null -> PillButton(tr("Episodes"), { onOpen(newest) }, main, icon = Icons.play, rest = Tokens.Accent, restText = Tokens.OnAccent)
                    else -> PillButton(tr("Open ") + Sections.label(Tab.LIVE), onLive, main, icon = Icons.play, rest = Tokens.Accent, restText = Tokens.OnAccent)
                }
            }
        }
        // Squeezed to a third while On now has focus, the card keeps just its words and buttons.
        if (!squeezed && art != null) Poster(art.name, art.image, images, Modifier.width(96.dp).fillMaxHeight())
    }
}

@Composable
private fun Title(text: String) {
    Text(text, color = Tokens.Text, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Meta(parts: List<String>) {
    Text(parts.joinToString("  ·  "), color = Tokens.Muted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** What's on now on favourite (or recently watched) channels, with progress bars: Home's only channels, besides the favourites row. */
@Composable
private fun OnNowCard(
    r: HomeRows,
    images: ImageLoader,
    focus: MutableMap<Int, FocusRequester>,
    onWatch: (List<LiveChannel>, Int) -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier.fillMaxHeight().glass(RoundedCornerShape(18.dp)).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Kicker(if (r.favourites.isNotEmpty() || r.onNowChannels.isEmpty()) tr("On Now · Favourites") else tr("On Now · Recently Watched"))
        if (r.onNowChannels.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    tr("Mark channels with ♥ in {} and what's on them shows here.", Sections.label(Tab.LIVE)),
                    color = Tokens.Muted, fontSize = 11.sp, lineHeight = 15.sp, textAlign = TextAlign.Center,
                )
            }
        }
        r.onNowChannels.forEachIndexed { i, c ->
            val now = r.onNow[c.id]
            val fr = remember { FocusRequester() }
            DisposableEffect(i, fr) {
                focus[i] = fr
                onDispose { if (focus[i] === fr) focus.remove(i) }
            }
            Surface(
                onClick = { onWatch(r.onNowChannels, i) },
                modifier = Modifier.fillMaxWidth().focusRequester(fr),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Tokens.Surface, contentColor = Tokens.Text,
                    focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
            ) {
                Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Logo(c, images, 30.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(c.name, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(now?.title ?: "", fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Track(now?.let { GuideFormat.progress(it) } ?: 0f)
                    }
                }
            }
        }
    }
}

/** A channel card from the canvas: logo, name, what's on, progress. [focus] goes on the card itself. */
@Composable
internal fun ChannelCard(channel: LiveChannel, onNow: GuideEntry?, images: ImageLoader, focus: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        // Focus is shown by lift (a grow and a soft shadow), never an outline.
        modifier = focus.width(CHANNEL_W).onFocusChanged { focused = it.isFocused }.lift(focused, RoundedCornerShape(15.dp), scale = 1.1f, elevation = 0.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(15.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface, contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Surface, focusedContentColor = Tokens.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Logo(channel, images, 38.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(channel.name, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(onNow?.title ?: (channel.number?.let { tr("Channel {}", it) } ?: " "), color = Tokens.Muted, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Track(onNow?.let { GuideFormat.progress(it) } ?: 0f, height = 2.5.dp)
        }
    }
}

private val CHANNEL_W: Dp = 111.dp
