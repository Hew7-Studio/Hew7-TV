package dev.hew7.tv.vod

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.Sections
import dev.hew7.tv.ui.glass
import dev.hew7.tv.ui.ConfirmDialog
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableIntStateOf
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.screenBackground
import dev.hew7.tv.ui.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.data.VodItem
import dev.hew7.tv.home.Nav
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.LandOnTab
import dev.hew7.tv.ui.CalmScrolling
import dev.hew7.tv.ui.showWholeRowOnEnter
import dev.hew7.tv.ui.Motion
import dev.hew7.tv.ui.ProgressLine
import dev.hew7.tv.ui.Tab
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.ui.TopBar
import dev.hew7.tv.ui.lift
import dev.hew7.tv.ui.sectionContent
import kotlinx.coroutines.delay

// Posters per row on a TV; a wider screen (a phone held sideways, a wide PC window) fits more.
private const val PER_ROW = 8
/** Titles looked at to decide whether a category shows as posters or as a list. */
private const val LIST_CHECK = 14
/** Rows from the end at which a portal's next page is asked for. */
private const val MORE_WITHIN_ROWS = 3
private val POSTER_W = 98.dp
private val POSTER_GAP = 12.dp
private const val WEEK_S = 7 * 24 * 3600L

/**
 * Movies or Series: a wide card telling you about the poster in focus, the categories as chips, then
 * the posters of the chosen one, row by row (as on Home). The card is only information: OK on a poster
 * opens its page, where Play, Resume and the episodes are.
 *
 * Moving around: ▼ from the pill goes to the chosen category's chip, ▼ again to the posters; ▲ from the
 * first row returns to that chip, and ▲ from the chips to the pill. Back walks out the same way:
 * posters → chips (and out of opened categories) → pill → Home.
 */
@Composable
fun VodScreen(browser: VodBrowser, images: ImageLoader, nav: Nav, onUnlock: () -> Unit, onOpen: (VodItem) -> Unit) {
    val listState = rememberLazyListState()
    val itemFocus = remember { mutableMapOf<Int, FocusRequester>() }
    val selectedChip = remember { FocusRequester() }
    val chipState = rememberLazyListState()
    val chipFocus = remember { mutableMapOf<Int, FocusRequester>() }
    val tabFocus = remember { FocusRequester() }
    // Opened from the top bar, the screen waits on its pill until you go in with ▼.
    var holdOnTab by remember { mutableStateOf(nav.landOnTab) }
    var inSection by remember { mutableStateOf(false) }
    var inChips by remember { mutableStateOf(false) }
    val inPosters = inSection && !inChips
    LandOnTab(nav, tabFocus)

    // The chosen category's chip may be scrolled out of its row (and so not drawn): going there scrolls to it first.
    fun focusChip() {
        browser.groupFocusRequest = browser.groups.indexOfFirst { it.id == browser.selectedGroup }.coerceAtLeast(0)
    }

    BackHandler(enabled = inSection) {
        when {
            inPosters -> focusChip()
            !browser.up() -> runCatching { tabFocus.requestFocus() }
        }
    }
    LaunchedEffect(browser.groupFocusRequest) {
        val target = browser.groupFocusRequest ?: return@LaunchedEffect
        chipState.scrollToItem(target + if (browser.levels.folded() != null) 1 else 0)
        delay(50)
        runCatching { chipFocus[target]?.requestFocus() }
        browser.groupFocusRequest = null
    }
    // The chosen category's chip stays in view while you browse its posters, even as the chips change
    // (a portal's categories found empty drop out, counts arrive).
    LaunchedEffect(browser.groups, browser.selectedGroup) {
        if (inChips) return@LaunchedEffect
        val index = browser.groups.indexOfFirst { it.id == browser.selectedGroup }.takeIf { it >= 0 } ?: return@LaunchedEffect
        val item = index + if (browser.levels.folded() != null) 1 else 0
        val visible = chipState.layoutInfo.visibleItemsInfo
        val whole = visible.firstOrNull { it.index == item }?.let { it.offset >= 0 && it.offset + it.size <= chipState.layoutInfo.viewportEndOffset } == true
        if (!whole) runCatching { chipState.animateScrollToItem((item - 1).coerceAtLeast(0)) }
    }
    // Where each film was left, read again each time the screen opens (back from a film included).
    LaunchedEffect(Unit) { browser.refreshProgress() }
    val tab = if (browser.kind == ContentKind.MOVIE) Tab.MOVIES else Tab.SERIES
    // As many posters as the width holds (8 on a TV), so a wider screen isn't left half empty.
    var perRow by remember { mutableIntStateOf(PER_ROW) }
    // The poster asked to be taken out of Continue Watching (OK held, Menu, a finger held, a right-click).
    var removing by remember { mutableStateOf<VodItem?>(null) }
    removing?.let { item ->
        ConfirmDialog(
            tr("Remove from Continue Watching?"),
            tr("“{}” won't show here any more. It stays in your lists and plays from the start next time.", item.name),
            confirm = tr("Remove"), cancel = tr("Keep"),
            onConfirm = { removing = null; browser.forget(item) },
            onCancel = { removing = null },
        )
    }
    // The gap that spreads a full row exactly from edge to edge, so it lines up with the card above.
    var gap by remember { mutableStateOf(POSTER_GAP) }
    val density = LocalDensity.current
    // A category whose titles have no posters (common on portals) shows as a list of names instead.
    val asList = browser.items.isNotEmpty() && browser.items.take(LIST_CHECK).none { it.image != null }
    val cols = if (asList) 1 else perRow
    val rows = browser.items.chunked(cols)
    // A portal: nearing the end of what's here (by remote or by scrolling) asks for its next page.
    LaunchedEffect(browser.focusedIndex, browser.items.size, cols) {
        if (browser.items.isNotEmpty() && browser.items.size - browser.focusedIndex <= cols * MORE_WITHIN_ROWS) browser.more()
    }
    LaunchedEffect(listState, rows.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (rows.isNotEmpty() && last >= rows.size - MORE_WITHIN_ROWS) browser.more() }
    }
    // The card describes the category shown (by the chips), not the poster in focus.
    val shown = browser.groups.firstOrNull { it.id == browser.selectedGroup }
    val newThisWeek = remember(browser.items) {
        val since = System.currentTimeMillis() / 1000 - WEEK_S
        browser.items.count { (it.added ?: 0) >= since }
    }

    Column(Modifier.fillMaxSize().screenBackground()) {
        TopBar(tab, nav, tabFocus)
        // The card and the chips stay put; only the posters scroll beneath them.
        Column(
            Modifier.fillMaxSize().padding(start = 42.dp, end = 42.dp, top = 6.dp)
                // ▼ from the pill lands on the chosen category's chip.
                .sectionContent(tabFocus) { selectedChip }
                .onFocusChanged { inSection = it.hasFocus; if (it.hasFocus) holdOnTab = false },
        ) {
            CategoryCard(
                kicker = browser.levels.folded() ?: tr("Category"),
                name = when (browser.selectedGroup) {
                    VodBrowser.ALL -> Sections.all(if (browser.kind == ContentKind.SERIES) Tab.SERIES else Tab.MOVIES)
                    else -> shown?.name ?: ""
                },
                count = if (browser.selectedGroup == VodBrowser.CONTINUE) browser.items.size else shown?.count ?: browser.items.size,
                newThisWeek = if (browser.selectedGroup == VodBrowser.CONTINUE) 0 else newThisWeek,
                order = if (browser.selectedGroup == VodBrowser.CONTINUE) tr("last watched first") else tr("newest first"),
                kind = browser.kind,
                newest = browser.items.take(4),
                images = images,
            )
            LazyRow(
                state = chipState,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
                modifier = Modifier.onFocusChanged { inChips = it.hasFocus }.dragScroll(chipState, vertical = false),
            ) {
                // Outer levels fold into a muted label before the chips ("UK", "… › UK").
                browser.levels.folded()?.let { item("folded") { Kicker(it, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 9.dp)) } }
                itemsIndexed(browser.groups, key = { _, g -> g.id }) { index, g ->
                    val selected = browser.selectedGroup == g.id
                    val fr = remember { FocusRequester() }
                    DisposableEffect(index, fr) {
                        chipFocus[index] = fr
                        onDispose { if (chipFocus[index] === fr) chipFocus.remove(index) }
                    }
                    Chip(
                        label = when {
                            g.isUp -> "‹ " + g.name
                            g.locked -> g.name + tr(" · Locked")
                            g.hasChildren -> g.name + "  ›"
                            else -> g.name
                        },
                        selected = selected,
                        modifier = (if (selected) Modifier.focusRequester(selectedChip) else Modifier)
                            .focusRequester(fr)
                            .onFocusChanged { if (it.isFocused) browser.showGroup(g.id) }
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (e.key) {
                                    // ◀ from the "‹" chip goes back out a level.
                                    Key.DirectionLeft -> g.isUp && browser.up()
                                    // ▼ goes to the poster last in focus (or the first), not whichever sits below this chip.
                                    Key.DirectionDown -> (itemFocus[browser.focusedIndex] ?: itemFocus[0])?.let { runCatching { it.requestFocus() }.isSuccess } ?: false
                                    else -> false
                                }
                            },
                    ) {
                        when {
                            g.isUp -> browser.up()
                            g.locked -> onUnlock()
                            g.hasChildren -> browser.open(g.id)
                            else -> itemFocus[0]?.let { runCatching { it.requestFocus() } }
                        }
                    }
                }
            }
            if (!browser.loading && browser.items.isEmpty()) {
                Text(tr("Nothing here."), color = Tokens.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
            // The list moves only when the poster in focus is cut off, by just enough, in one even slide.
            CalmScrolling {
                LazyColumn(
                    state = listState, contentPadding = PaddingValues(bottom = 28.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth().dragScroll(listState).onSizeChanged { size ->
                        val width = with(density) { size.width.toDp() } - 4.dp
                        perRow = ((width + POSTER_GAP) / (POSTER_W + POSTER_GAP)).toInt().coerceAtLeast(1)
                        gap = if (perRow > 1) (width - POSTER_W * perRow) / (perRow - 1) else POSTER_GAP
                    },
                ) {
                    itemsIndexed(rows, key = { r, _ -> "row${r}" }) { r, row ->
                        // Room above and below for a poster's lift, shadow and title.
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(gap),
                            modifier = Modifier.padding(horizontal = 2.dp, vertical = 8.dp).showWholeRowOnEnter(),
                        ) {
                            row.forEachIndexed { c, item ->
                                val index = r * cols + c
                                val fr = remember { FocusRequester() }
                                DisposableEffect(index, fr) {
                                    itemFocus[index] = fr
                                    onDispose { if (itemFocus[index] === fr) itemFocus.remove(index) }
                                }
                                if (asList) TitleRow(
                                    item, Modifier.fillMaxWidth(),
                                    onLongClick = if (browser.selectedGroup == VodBrowser.CONTINUE) ({ removing = item }) else null,
                                    focus = Modifier.focusRequester(fr)
                                        .onFocusChanged { if (it.isFocused) { browser.focusedIndex = index; browser.focusedId = item.id } }
                                        .onPreviewKeyEvent { e ->
                                            (r == 0 && e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp).also { if (it) focusChip() }
                                        },
                                ) { onOpen(item) } else PosterCard(
                                    item, images, Modifier.width(POSTER_W), progress = browser.progress[item.id]?.fraction,
                                    leftMs = browser.progress[item.id]?.let { (it.durationMs - it.positionMs).takeIf { left -> it.durationMs > 0 && left > 0 } },
                                    watched = item.id in browser.watched, showNew = true,
                                    onLongClick = if (browser.selectedGroup == VodBrowser.CONTINUE) ({ removing = item }) else null,
                                    focus = Modifier.focusRequester(fr)
                                        .onFocusChanged { if (it.isFocused) { browser.focusedIndex = index; browser.focusedId = item.id } }
                                        // ▲ from the first row goes back to the chosen category's chip.
                                        .onPreviewKeyEvent { e ->
                                            (r == 0 && e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp).also { if (it) focusChip() }
                                        },
                                ) { onOpen(item) }
                            }
                        }
                    }
                }
            }
        }
    }
    // Another category starts at its top.
    val shownGroup = remember { arrayOf(browser.selectedGroup) }
    LaunchedEffect(browser.selectedGroup) {
        if (shownGroup[0] == browser.selectedGroup) return@LaunchedEffect
        shownGroup[0] = browser.selectedGroup
        listState.scrollToItem(0)
    }
    LaunchedEffect(browser.focusRequest, browser.items) {
        val target = browser.focusRequest ?: return@LaunchedEffect
        // Nothing to put focus back on (an empty category): the request ends, so categories switch again.
        if (target !in browser.items.indices) { if (!browser.loading) browser.focusRequest = null; return@LaunchedEffect }
        // Coming back: the row with that poster at the top, the card and chips where they always are.
        listState.scrollToItem(target / cols)
        if (!holdOnTab) {
            // The poster can take a few frames to appear (a busy TV, just back from the player or a
            // title's page): keep trying for about a second rather than once, as Live TV does.
            for (attempt in 0 until 60) {
                val card = itemFocus[target]
                if (card != null && runCatching { card.requestFocus() }.isSuccess) break
                delay(16)
            }
        }
        browser.focusRequest = null
    }
}


/**
 * The card for the category being shown: its name, how many titles it holds, how many arrived this
 * week, and its newest posters. It changes as you move along the chips and stays still while you
 * browse the posters.
 */
@Composable
private fun CategoryCard(kicker: String, name: String, count: Int, newThisWeek: Int, order: String, kind: ContentKind, newest: List<VodItem>, images: ImageLoader) {
    Row(
        Modifier.fillMaxWidth().height(150.dp).glass(RoundedCornerShape(20.dp)).padding(horizontal = 32.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Kicker(kicker)
            Text(name, color = Tokens.Text, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // A portal's Video Club holds films and series together, so it counts titles.
            val noun = if (kind == ContentKind.SERIES) "series" else if (Sections.isPortal) (if (count == 1) "title" else "titles") else if (count == 1) "film" else "films"
            val meta = listOfNotNull(
                "%,d ${noun}".format(count),
                order,
                newThisWeek.takeIf { it > 0 }?.let { tr("{} added this week", it) },
            )
            Text(meta.joinToString("  ·  "), color = Tokens.Muted, fontSize = 12.5.sp, maxLines = 1)
        }
        newest.forEach { Poster(it.name, it.image, images, Modifier.width(66.dp).fillMaxHeight()) }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(30.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Tokens.Surface else Color.Transparent,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
    ) {
        Box(Modifier.height(30.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}

/**
 * A poster with its title underneath. Focus is shown the way every button and row in the app shows
 * it: the title sits in a dark pill (scrolling when it's too long to fit), and the poster lifts a tenth
 * bigger on a deep shadow. Only the tile in focus changes, so it stays smooth on budget TVs.
 * [modifier] sizes the tile; [focus] goes on the poster itself (focus requesters, key handling).
 */
@Composable
internal fun PosterCard(
    item: VodItem, images: ImageLoader, modifier: Modifier, focus: Modifier = Modifier, progress: Float? = null,
    /** How much is left (ms), said in place of the name while it's in focus. */
    leftMs: Long? = null,
    /** Watched to the end: a ✓ in its corner. */
    watched: Boolean = false,
    /** A NEW tag when the provider added it in the last week (not on rows that are all new anyway). */
    showNew: Boolean = false,
    onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    // Drawn above its neighbours while lifted, so they never cover its edges.
    Column(modifier.zIndex(if (focused) 1f else 0f)) {
        Surface(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = focus.fillMaxWidth().aspectRatio(2f / 3f).onFocusChanged { focused = it.isFocused }
                .lift(focused, RoundedCornerShape(12.dp), scale = 1.1f, elevation = 14.dp),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Tokens.Surface, contentColor = Tokens.Text,
                focusedContainerColor = Tokens.Surface, focusedContentColor = Tokens.Text,
            ),
            // The lift (grow and shadow) shows focus; the surface itself stays the same size.
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        ) {
            Box(Modifier.fillMaxSize()) {
                Poster(item.name, item.image, images, Modifier.fillMaxSize())
                progress?.let {
                    ProgressLine(it, Color.White.copy(alpha = 0.5f), Tokens.Accent, Modifier.align(Alignment.BottomCenter).padding(8.dp), height = if (focused) 5.dp else 3.dp)
                }
                if (watched && progress == null) CornerTag("✓", Modifier.align(Alignment.TopEnd))
                if (showNew && !watched && progress == null && isNew(item)) CornerTag(tr("NEW"), Modifier.align(Alignment.TopStart))
            }
        }
        val scroll = focused && Motion.enabled
        Text(
            leftMs?.takeIf { focused }?.let { tr("{} min left", ((it + 59_999) / 60_000).toString()) } ?: item.name,
            color = if (focused) Tokens.OnFocus else Tokens.Muted,
            fontSize = 11.sp,
            fontWeight = if (focused) FontWeight.ExtraBold else FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = if (scroll) TextOverflow.Clip else TextOverflow.Ellipsis,
            // Clear of the lifted poster's lower edge; the same padding with or without the pill, so nothing moves.
            modifier = Modifier.padding(top = 10.dp).fillMaxWidth()
                .background(if (focused) Tokens.Focus else Color.Transparent, RoundedCornerShape(50))
                .padding(horizontal = 8.dp, vertical = 3.dp)
                .then(if (scroll) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 900, repeatDelayMillis = 1600) else Modifier),
        )
    }
}

/** A small label in a poster's corner (✓ for watched, NEW for just added). */
@Composable
private fun CornerTag(text: String, modifier: Modifier) {
    Box(modifier.padding(6.dp).background(Tokens.Accent, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text, color = Tokens.OnAccent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** Added by the provider in the last week (when it says when). */
private fun isNew(item: VodItem): Boolean =
    item.added?.let { System.currentTimeMillis() / 1000 - it in 0..NEW_SECONDS } == true

private const val NEW_SECONDS = 7L * 24 * 3600

/** A title as a row (name, year, rating), for categories with no posters. */
@Composable
private fun TitleRow(item: VodItem, modifier: Modifier, focus: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.then(focus).height(44.dp).onFocusChanged { focused = it.isFocused }
            .lift(focused, RoundedCornerShape(11.dp), scale = 1.02f, elevation = 8.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(11.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface2, contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(item.name, fontSize = 13.sp, fontWeight = if (focused) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val detail = listOfNotNull(item.year, item.rating?.let { "★ $it" }, if (item.kind == ContentKind.SERIES) tr("Series") else null).joinToString("  ·  ")
            if (detail.isNotEmpty()) Text(detail, fontSize = 11.sp, color = if (focused) Tokens.OnFocus else Tokens.Muted, maxLines = 1)
        }
    }
}

/** A poster, or the title on a soft tile when there is none or it can't load. */
@Composable
fun Poster(name: String, image: String?, images: ImageLoader, modifier: Modifier) {
    val (bg, fg) = Tokens.tint(name)
    var loaded by remember(image) { mutableStateOf(false) }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(bg), contentAlignment = Alignment.BottomStart) {
        if (!loaded) {
            Text(name, color = fg, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 14.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(10.dp))
        }
        if (image != null) {
            AsyncImage(
                model = image,
                imageLoader = images,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                onError = { loaded = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
