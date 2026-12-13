package dev.hew7.tv.adult

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.onFocusChanged
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Sections
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.lift
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.data.AppSettings
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.core.provider.CategoryNode
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.VodItem
import dev.hew7.tv.data.WatchProgress
import dev.hew7.tv.home.ChannelCard
import dev.hew7.tv.home.Nav
import dev.hew7.tv.home.POSTER_W
import dev.hew7.tv.home.PosterRow
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.settings.Body
import dev.hew7.tv.settings.Choice
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.LandOnTab
import dev.hew7.tv.ui.PillButton
import dev.hew7.tv.ui.SidePanel
import dev.hew7.tv.ui.Tab
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.ui.TopBar
import dev.hew7.tv.ui.TvTextField
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.screenBackground
import dev.hew7.tv.ui.sectionContent
import dev.hew7.tv.vod.PosterCard

/** Where the Adult section was left (part, opened levels, chosen category), so coming back from a title lands there. */
private var lastPart: ContentKind? = null
private var lastPath: List<String> = emptyList()
private var lastChosen: String? = null

/** The card last opened ("resume:2", "recent:0", or a title or channel key in a part's grid), to land back on. */
private var lastCard: String? = null

/** Opening the section afresh (after its code) starts on its home. */
fun forgetAdultPlace() { lastPart = null; lastPath = emptyList(); lastChosen = null; lastCard = null }

/** [key]'s node anywhere in [nodes]. */
private fun find(nodes: List<CategoryNode>, key: String?): CategoryNode? {
    if (key == null) return null
    for (n in nodes) { if (n.key == key) return n; find(n.children, key)?.let { return it } }
    return null
}

/**
 * The Adult section, its own Home: Lock now and its settings, then a tile for each part the provider
 * has (TV, films, series), its own Continue Watching and recent channels. A tile opens that part:
 * its categories, organised (adult words dropped from names, related ones gathered into levels,
 * empty ones left out), and its titles; Back goes up a level, then to the section's home.
 * Nothing here shows anywhere else in the app.
 */
@Composable
fun AdultScreen(
    repo: ProviderRepository,
    images: ImageLoader,
    nav: Nav,
    onOpen: (VodItem) -> Unit,
    onResume: (VodItem, WatchProgress) -> Unit,
    onWatch: (List<LiveChannel>, Int) -> Unit,
    onLock: () -> Unit,
    /** Asks for a new adult PIN (typed twice); [done] runs once it's saved. */
    onChangePin: (done: () -> Unit) -> Unit,
) {
    val tabFocus = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    var part by remember { mutableStateOf(lastPart) }
    var path by remember { mutableStateOf(lastPath) }
    var chosen by remember { mutableStateOf(lastChosen) }
    var trees by remember { mutableStateOf<Map<ContentKind, List<CategoryNode>>?>(null) }
    var resume by remember { mutableStateOf<List<Pair<VodItem, WatchProgress>>>(emptyList()) }
    var recent by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var channels by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var titles by remember { mutableStateOf<List<VodItem>>(emptyList()) }
    var settingsOpen by remember { mutableStateOf(false) }
    val portalPages by repo.portalVersion.collectAsState()
    val scope = rememberCoroutineScope()
    val checked = remember { HashSet<String>() }
    // Coming back from a title or channel: the card that was opened gets focus again.
    val restoring = remember { if (nav.landOnTab) { lastCard = null; null } else lastCard }

    fun go(p: ContentKind?, levels: List<String>, c: String?) {
        lastCard = null
        part = p; path = levels; chosen = c
        lastPart = p; lastPath = levels; lastChosen = c
    }
    // Back goes up one level inside a part, then to the section's home (the app's Back handles the home itself).
    BackHandler(enabled = part != null && !settingsOpen) {
        if (path.isEmpty()) go(null, emptyList(), null) else go(part, path.dropLast(1), path.dropLast(1).lastOrNull())
    }

    // Still the default PIN: anyone who knows it could open the section, so a reminder shows until it's changed.
    var defaultPin by remember { mutableStateOf(false) }
    LaunchedEffect(settingsOpen) {
        if (!settingsOpen) defaultPin = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { repo.settings.adultPin.matches(AppSettings.DEFAULT_ADULT_PIN) }
    }
    LaunchedEffect(portalPages) {
        trees = ContentKind.entries.associateWith { repo.adultTree(it) }
        resume = repo.adultResume(ROW)
        recent = repo.adultRecentChannels().take(ROW)
    }
    LaunchedEffect(part, chosen, trees) {
        val p = part ?: return@LaunchedEffect
        val tree = trees?.get(p) ?: return@LaunchedEffect
        val ids = find(tree, chosen)?.ids
        if (p == ContentKind.LIVE) { channels = repo.adultChannels(ids); return@LaunchedEffect }
        val found = repo.adultVod(p, ids, MOST)
        titles = found
        // Categories on screen a portal hasn't said anything about yet are asked, so empty ones drop out.
        val shown = path.lastOrNull()?.let { find(tree, it)?.children } ?: tree
        val unknown = shown.filter { it.count == 0 && it.children.isEmpty() && !it.isMade && checked.add(p.name + ":" + it.key) }.take(10).map { it.key }
        if (unknown.isNotEmpty()) scope.launch { repo.checkPortalCategories(p, unknown) }
        // A portal's titles come a page at a time: a choice with none yet asks for its first pages.
        if (found.isEmpty() && repo.isPortal()) {
            val wanted = ids ?: tree.flatMap { it.ids }.toSet()
            if (wanted.isNotEmpty()) repo.portalMore(p, wanted)
        }
    }

    /** Near the end of a portal's titles: the next pages (one ask at a time, however fast the list scrolls). */
    var moreJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun more() {
        val p = part ?: return
        if (p == ContentKind.LIVE || !repo.isPortal() || moreJob?.isActive == true) return
        val tree = trees?.get(p).orEmpty()
        val ids = find(tree, chosen)?.ids ?: tree.flatMap { it.ids }.toSet()
        if (ids.isNotEmpty()) moreJob = scope.launch { repo.portalMore(p, ids) }
    }

    Column(Modifier.fillMaxSize().screenBackground()) {
        TopBar(Tab.ADULT, nav, tabFocus)
        Column(Modifier.sectionContent(tabFocus) { first }.padding(horizontal = 42.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val p = part
            val t = trees
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (p == null) Text(
                    if (defaultPin) tr("Your PIN is still 0000: change it in Adult Settings.") else tr("Locks after {} untouched, or when you leave Hew7 TV", lockText(repo.settings.adultLockSeconds)),
                    color = if (defaultPin) Tokens.Warn else Tokens.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                else {
                    // Where you are: the part, then the levels opened.
                    val trail = listOf(partName(p)) + path.mapNotNull { k -> t?.get(p)?.let { find(it, k)?.name } }
                    Text(trail.joinToString("  ›  "), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.weight(1f))
                }
                PillButton(tr("Lock Now"), onLock, Modifier.focusRequester(first), icon = Icons.lock, rest = Tokens.Accent, restText = Tokens.OnAccent)
                PillButton(tr("Adult Settings"), { settingsOpen = true }, icon = Icons.settings)
            }
            t ?: return@Column
            if (p == null) AdultHome(t, resume, recent, images, restoring,
                onResume = { i, pr -> lastCard = "resume:" + resume.indexOfFirst { it.first === i }; onResume(i, pr) },
                onWatch = { l, i -> lastCard = "recent:$i"; onWatch(l, i) }) { go(it, emptyList(), null) }
            else {
                val tree = t[p].orEmpty()
                val open = path.lastOrNull()?.let { find(tree, it) }
                AdultPart(p, open, open?.children ?: tree, chosen, channels, titles, images, restoring,
                    onOpen = { t -> lastCard = t.kind.name + t.id; onOpen(t) },
                    onWatch = { l, i -> lastCard = l.getOrNull(i)?.id; onWatch(l, i) }, onNearEnd = ::more,
                    onUp = { go(p, path.dropLast(1), path.dropLast(1).lastOrNull()) },
                    onNode = { n -> if (n.children.isNotEmpty()) go(p, path + n.key, n.key) else go(p, path, n.key) },
                    onAll = { go(p, path, path.lastOrNull()) })
            }
        }
    }
    LandOnTab(nav, tabFocus)
    if (settingsOpen) AdultSettings(repo, onClose = { settingsOpen = false }, onLock = onLock, onChangePin = onChangePin)
}

private fun partName(kind: ContentKind): String = Sections.label(
    when (kind) { ContentKind.LIVE -> Tab.LIVE; ContentKind.MOVIE -> Tab.MOVIES; ContentKind.SERIES -> Tab.SERIES },
)

/** The section's home: a tile per part the provider has, then Continue Watching and recent channels. */
@Composable
private fun AdultHome(
    trees: Map<ContentKind, List<CategoryNode>>,
    resume: List<Pair<VodItem, WatchProgress>>,
    recent: List<LiveChannel>,
    images: ImageLoader,
    restoring: String?,
    onResume: (VodItem, WatchProgress) -> Unit,
    onWatch: (List<LiveChannel>, Int) -> Unit,
    onPart: (ContentKind) -> Unit,
) {
    val parts = ContentKind.entries.filter { trees[it].orEmpty().isNotEmpty() }
    val list = rememberLazyListState()
    LazyColumn(Modifier.dragScroll(list), state = list, contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (parts.isEmpty()) item("empty") {
            Text(tr("This provider has nothing for adults."), color = Tokens.Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
        } else item("parts") {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (kind in parts) {
                    val total = trees[kind].orEmpty().sumOf { it.count }
                    PartTile(partName(kind), if (total > 0) tr("{} titles", total) else tr("{} categories", trees[kind].orEmpty().size), Modifier.weight(1f)) { onPart(kind) }
                }
                // Fewer parts keep the same tile size.
                repeat(3 - parts.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (resume.isNotEmpty()) item("resume") {
            PosterRow(tr("Continue Watching"), resume, null, null, { false }, restoring?.removePrefix("resume:")?.takeIf { restoring.startsWith("resume:") }?.toIntOrNull()) { (item, pr), focus ->
                PosterCard(item, images, Modifier.width(POSTER_W), focus, progress = pr.fraction) { onResume(item, pr) }
            }
        }
        if (recent.isNotEmpty()) item("recent") {
            PosterRow(tr("Recently Watched Channels"), recent, null, null, { false }, restoring?.removePrefix("recent:")?.takeIf { restoring.startsWith("recent:") }?.toIntOrNull()) { ch, focus ->
                ChannelCard(ch, null, images, focus) { onWatch(recent, recent.indexOf(ch)) }
            }
        }
    }
}

/** A big tile opening one part of the section. */
@Composable
private fun PartTile(title: String, detail: String, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.height(110.dp).onFocusChanged { focused = it.isFocused }.lift(focused, shape, scale = 1.04f, elevation = 0.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface, contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.Bottom) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text(detail, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * One part of the section at one level: "‹ level" (back up) or All, then this level's categories as
 * chips (a folder shows "›" and opens the next level), and the chosen category's channels or titles.
 */
@Composable
private fun AdultPart(
    kind: ContentKind,
    open: CategoryNode?,
    nodes: List<CategoryNode>,
    chosen: String?,
    channels: List<LiveChannel>,
    titles: List<VodItem>,
    images: ImageLoader,
    restoring: String?,
    onOpen: (VodItem) -> Unit,
    onWatch: (List<LiveChannel>, Int) -> Unit,
    onNearEnd: () -> Unit,
    onUp: () -> Unit,
    onNode: (CategoryNode) -> Unit,
    onAll: () -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        if (open != null) {
            item { Choice("‹ " + open.name, selected = false, onClick = onUp) }
            item { Choice(tr("All"), selected = chosen == open.key, onClick = onAll) }
        } else item { Choice(tr("All"), selected = chosen == null, onClick = onAll) }
        items(nodes, key = { it.key }) { n ->
            val label = n.name + (if (n.count > 0) " · " + n.count else "") + (if (n.children.isNotEmpty()) "  ›" else "")
            Choice(label, selected = chosen == n.key) { onNode(n) }
        }
    }
    val grid = rememberLazyGridState()
    val live = kind == ContentKind.LIVE
    val count = if (live) channels.size else titles.size
    // Coming back: the title or channel that was opened, scrolled to and focused (a few tries, as it appears).
    val back = remember { FocusRequester() }
    val backIndex = restoring?.let { k -> if (live) channels.indexOfFirst { it.id == k } else titles.indexOfFirst { it.kind.name + it.id == k } }?.takeIf { it >= 0 }
    var restored by remember { mutableStateOf(false) }
    if (backIndex != null && !restored) LaunchedEffect(backIndex) {
        grid.scrollToItem(backIndex)
        for (attempt in 0 until 60) {
            if (runCatching { back.requestFocus() }.isSuccess) break
            delay(16)
        }
        restored = true
    }
    if (!live) LaunchedEffect(grid, count) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { if (count > 0 && it >= count - 8) onNearEnd() }
    }
    LazyVerticalGrid(
        GridCells.Adaptive(if (live) 124.dp else POSTER_W + 14.dp),
        Modifier.fillMaxSize(),
        state = grid,
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp, start = 6.dp, end = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (live) gridItems(channels, key = { it.id }) { ch ->
            ChannelCard(ch, null, images, if (ch.id == restoring && !restored) Modifier.focusRequester(back) else Modifier) { onWatch(channels, channels.indexOf(ch)) }
        } else gridItems(titles, key = { it.kind.name + it.id }) { t ->
            PosterCard(t, images, Modifier.width(POSTER_W), if (t.kind.name + t.id == restoring && !restored) Modifier.focusRequester(back) else Modifier) { onOpen(t) }
        }
    }
}

/** The Adult section's own settings: its PIN, its opening code, when it locks by itself, Lock now. */
@Composable
private fun AdultSettings(repo: ProviderRepository, onClose: () -> Unit, onLock: () -> Unit, onChangePin: (done: () -> Unit) -> Unit) {
    val s = repo.settings
    var lockAfter by remember { mutableStateOf(s.adultLockSeconds) }
    var word by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onClose)
    SidePanel(tr("Adult Settings"), onDismiss = onClose) {
        val full = Modifier.fillMaxWidth()
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading(tr("PIN"))
            Body(tr("4 digits, apart from the parental PIN. It's 0000 until you change it."))
            Choice(tr("Change PIN"), selected = false, full) { onChangePin { note = tr("The PIN was changed.") } }
            Spacer(Modifier.height(4.dp))
            Heading(tr("Opening code"))
            Body(tr("Typed in Search: *#, a word of four letters, *#. It's *#late*# until you change it."))
            Row(full, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TvTextField(word, { word = it.filter(Char::isLetter).take(4) }, tr("New four-letter word…"), KeyboardType.Text, 4, Modifier.weight(1f), height = 32.dp)
                Choice(tr("Save"), selected = false) {
                    val w = word.lowercase()
                    note = if (s.setAdultWord(w)) tr("The code is now *#{}*#.", w).also { word = "" } else tr("Type four letters, a to z.")
                }
            }
            note?.let { Text(it, color = Tokens.Accent, fontSize = 12.sp) }
            Spacer(Modifier.height(4.dp))
            Heading(tr("Lock when untouched for"))
            Body(tr("It also locks the moment you leave Hew7 TV. Watching counts as using it."))
            // An even grid: every chip the same width, the last row's gaps kept empty.
            for (line in AppSettings.ADULT_LOCK_CHOICES.chunked(4)) Row(full, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (seconds in line) {
                    Choice(lockText(seconds), selected = seconds == lockAfter, Modifier.weight(1f)) {
                        s.adultLockSeconds = seconds
                        lockAfter = seconds
                        repo.touchAdult()
                    }
                }
                repeat(4 - line.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(4.dp))
            Choice(tr("Lock Now"), selected = true, full) { onClose(); onLock() }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, fontSize = 14.sp, fontWeight = FontWeight.Bold)

private fun lockText(seconds: Int): String = if (seconds < 60) tr("{} s", seconds) else tr("{} min", seconds / 60)

private const val ROW = 20
private const val MOST = 300
