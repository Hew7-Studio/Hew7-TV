package dev.hew7.tv.live

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.glass
import dev.hew7.tv.ui.Pointer
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.screenBackground
import dev.hew7.tv.ui.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import dev.hew7.tv.ui.sectionContent
import dev.hew7.tv.ui.LandOnTab
import dev.hew7.tv.ui.lift
import dev.hew7.tv.ui.Kicker
import androidx.compose.runtime.mutableIntStateOf
import dev.hew7.tv.ui.glideOnMove
import androidx.compose.foundation.background
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import dev.hew7.tv.ui.Motion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.hew7.tv.data.GuideEntry
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.home.Nav
import dev.hew7.tv.ui.GuideFormat
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.PillButton
import dev.hew7.tv.ui.Tab
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.ui.TopBar
import dev.hew7.tv.ui.Track
import kotlinx.coroutines.delay

/**
 * Live TV, as on the canvas: the top bar, then groups, channels (number, logo, name, time, what's
 * on, progress) and a preview panel with Watch, TV guide and ♥. Digits jump to a channel number.
 */
@Composable
fun LiveScreen(
    vm: LiveViewModel,
    images: ImageLoader,
    nav: Nav,
    onWatch: (List<LiveChannel>, Int) -> Unit,
    onGuide: (LiveChannel?) -> Unit,
    onUnlock: () -> Unit,
) {
    val listState = rememberLazyListState()
    val channelFocus = remember { mutableMapOf<Int, FocusRequester>() }
    val groupState = rememberLazyListState()
    // The group being shown may be scrolled out of its list (and so not drawn): going there scrolls to it first.
    fun shownGroupIndex(): Int = vm.groups.indexOfFirst { (if (it.id == LiveViewModel.ALL) null else it.id) == vm.selectedGroup }.coerceAtLeast(0)
    val groupFocus = remember { mutableMapOf<Int, FocusRequester>() }
    LaunchedEffect(vm.groupFocusRequest) {
        val target = vm.groupFocusRequest ?: return@LaunchedEffect
        groupState.scrollToItem((target - 2).coerceAtLeast(0))
        delay(50)
        runCatching { groupFocus[target]?.requestFocus() }
        vm.groupFocusRequest = null
    }
    val watchFocus = remember { FocusRequester() }
    val focused = vm.channels.getOrNull(vm.focusedIndex)
    var holdOnTab by remember { mutableStateOf(nav.landOnTab) }

    // Digits typed on the remote jump to that channel number; the Guide button opens the TV guide.
    // The channel menu (OK held on a channel): open for this channel, or null.
    var menuFor by remember { mutableStateOf<LiveChannel?>(null) }
    val digits = Modifier.onPreviewKeyEvent { e ->
        val ch = e.utf16CodePoint.toChar()
        when {
            // While the channel menu is open its keys are its own (digits may be part of a list's name).
            menuFor != null -> false
            e.type != KeyEventType.KeyDown -> false
            e.key == Key.Guide -> { onGuide(focused); true }
            ch in '0'..'9' && e.key != Key.DirectionCenter -> { holdOnTab = false; vm.typeDigit(ch); true }
            else -> false
        }
    }

    // Living tiles: the column in focus takes the room and lifts, the others squeeze. Widths change
    // once per move and the columns glide into place (no per-frame re-measuring on a budget TV).
    var column by remember { mutableIntStateOf(1) }
    // With a mouse or touch the columns stay put (a press focuses what's under the pointer, and if the
    // layout moved then, the button would slide away before the click finished), with the group names
    // readable and the channel list taking what's left.
    val pointer = Pointer.active
    val layout = if (pointer) 0 else column
    var inside by remember { mutableStateOf(false) }
    // A selected groups column is wide enough to read every name; the channel list gives way.
    val groupsW = if (pointer) 240.dp else listOf(300.dp, 120.dp, 64.dp)[column]
    val previewW = if (pointer) 260.dp else listOf(230.dp, 280.dp, 430.dp)[column]
    // Labels change once per move (not every frame): initials beside the preview, no counts while squeezed.
    val compactGroups = layout == 2
    val tabFocus = remember { FocusRequester() }
    val tile = RoundedCornerShape(18.dp)

    // Back walks out a step at a time: the preview → the channels → the groups (and out of opened
    // levels) → the Live TV pill; Back on the pill goes Home.
    BackHandler(enabled = inside) {
        when (column) {
            2 -> channelFocus[vm.focusedIndex]?.let { runCatching { it.requestFocus() } }
            1 -> vm.groupFocusRequest = shownGroupIndex()
            else -> if (!vm.up()) runCatching { tabFocus.requestFocus() }
        }
    }

    // Watch: the preview tile grows to fill the screen, then the full player takes over from there.
    // Where the preview picture sits; kept outside Compose state, as it changes whenever a tile glides.
    val previewBounds = remember { arrayOfNulls<Rect>(1) }
    var growing by remember { mutableStateOf<Int?>(null) }
    fun watch(index: Int) {
        if (index !in vm.channels.indices || growing != null) return
        if (Motion.enabled && previewBounds[0] != null) growing = index else onWatch(vm.channels, index)
    }

    Box(
        Modifier.fillMaxSize().screenBackground().then(digits)
            // Keys wait while the preview grows into the player.
            .onPreviewKeyEvent { growing != null },
    ) {
        Column(Modifier.fillMaxSize()) {
            TopBar(if (vm.radio) Tab.RADIO else Tab.LIVE, nav, tabFocus)
            Row(
                Modifier.fillMaxSize().padding(start = 42.dp, end = 42.dp, top = 6.dp, bottom = 28.dp)
                    // ▼ from the pill comes into the channel that's showing.
                    .sectionContent(tabFocus) { channelFocus[vm.focusedIndex] }
                    .onFocusChanged { inside = it.hasFocus },
                horizontalArrangement = Arrangement.spacedBy(15.dp),
            ) {
                // Groups
                Column(
                    Modifier.width(groupsW).glideOnMove().fillMaxHeight()
                        .onFocusChanged { if (it.hasFocus) column = 0 }
                        .lift(inside && column == 0, tile, scale = 1.01f, elevation = 0.dp)
                        .glass(tile).padding(horizontal = 8.dp, vertical = 12.dp),
                ) {
                    // Outer levels fold into the heading ("UK", "… › UK"); the opened one is the "‹" row.
                    if (layout == 0) Kicker(vm.levels.folded() ?: tr("Groups"), modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
                    LazyColumn(state = groupState, modifier = Modifier.weight(1f).dragScroll(groupState), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        itemsIndexed(vm.groups, key = { _, g -> g.id }) { index, g ->
                            val id = if (g.id == LiveViewModel.ALL) null else g.id
                            val selected = vm.selectedGroup == id
                            val fr = remember { FocusRequester() }
                            DisposableEffect(index, fr) {
                                groupFocus[index] = fr
                                onDispose { if (groupFocus[index] === fr) groupFocus.remove(index) }
                            }
                            GroupRow(
                                name = g.name,
                                compact = compactGroups,
                                trailing = when {
                                    layout != 0 || g.isUp -> null
                                    g.locked -> tr("Locked")
                                    g.hasChildren -> "%,d  ›".format(g.count)
                                    else -> "%,d".format(g.count)
                                },
                                selected = selected,
                                up = g.isUp,
                                modifier = Modifier.focusRequester(fr)
                                    // Not while focus is being put back on a channel: landing on a group then
                                    // (on the way) mustn't switch the list.
                                    .onFocusChanged { if (it.isFocused && vm.focusRequest == null) vm.showGroup(id) }
                                    // ◀ inside an opened level goes back out to the level before.
                                    .onPreviewKeyEvent { e ->
                                        e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft && vm.up()
                                    },
                            ) {
                                when {
                                    g.isUp -> vm.up()
                                    g.locked -> onUnlock()
                                    g.hasChildren -> vm.open(g.id)
                                    else -> channelFocus[0]?.let { runCatching { it.requestFocus() } }
                                }
                            }
                        }
                    }
                    if (layout == 0 && !pointer) Text(
                        tr("Type a number to jump to a channel"),
                        color = Tokens.Muted, fontSize = 9.5.sp, lineHeight = 14.sp,
                        modifier = Modifier.padding(start = 6.dp, top = 7.dp),
                    )
                }
                // Channels
                Column(
                    Modifier.weight(1f).glideOnMove().fillMaxHeight()
                        .onFocusChanged { if (it.hasFocus) column = 1 }
                        .lift(inside && column == 1, tile, scale = 1.01f, elevation = 0.dp)
                        .glass(tile).padding(horizontal = 10.dp, vertical = 12.dp),
                ) {
                    Kicker(
                        listOfNotNull(vm.groupName(vm.selectedGroup), if (vm.loading) null else "${"%,d".format(vm.channels.size)} channels").joinToString(" · "),
                        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
                    )
                    Box(Modifier.weight(1f)) {
                    // Messages sit in the middle of the channels tile, where the list will be.
                    val message = when {
                        vm.loading -> tr("Loading channels…")
                        vm.groups.firstOrNull { it.id == LiveViewModel.ALL }?.count == 0 -> tr("No live channels in your list.")
                        else -> null
                    }
                    if (message != null) Text(message, color = Tokens.Muted, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center))
                    if (!vm.loading && vm.channels.isEmpty() && vm.selectedGroup == LiveViewModel.FAVOURITES) {
                        Text(
                            tr("No favourites yet. Choose a channel, then ♥ in the panel."),
                            color = Tokens.Muted, fontSize = 13.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
                        )
                    }
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().dragScroll(listState), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(vm.channels, key = { _, c -> c.id }) { index, c ->
                            val fr = remember { FocusRequester() }
                            DisposableEffect(index, fr) {
                                channelFocus[index] = fr
                                onDispose { if (channelFocus[index] === fr) channelFocus.remove(index) }
                            }
                            ChannelRow(
                                channel = c,
                                onNow = vm.nowPlaying[c.id],
                                current = index == vm.focusedIndex,
                                images = images,
                                onMenu = { menuFor = c },
                                modifier = Modifier
                                    .focusRequester(fr)
                                    .onFocusChanged { if (it.isFocused) vm.onFocusChannel(index) }
                                    .onPreviewKeyEvent { e ->
                                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                        when (e.key) {
                                            // ◀ goes back to the group being shown, not whichever group sits alongside.
                                            Key.DirectionLeft -> { vm.groupFocusRequest = shownGroupIndex(); true }
                                            // ▶ goes to the preview panel's Watch button.
                                            Key.DirectionRight -> runCatching { watchFocus.requestFocus() }.isSuccess
                                            else -> false
                                        }
                                    },
                            ) { watch(index) }
                        }
                    }
                    }
                }
                // Preview
                PreviewPanel(
                    channel = focused,
                    guide = vm.focusedGuide,
                    favourite = focused != null && focused.id in vm.favouriteIds,
                    images = images,
                    onPictureBounds = { previewBounds[0] = it },
                    watchFocus = watchFocus,
                    onWatch = { if (focused != null) watch(vm.focusedIndex) },
                    onGuide = { onGuide(focused) },
                    onFavourite = { focused?.let(vm::toggleFavourite) },
                    onBackToList = { channelFocus[vm.focusedIndex]?.let { runCatching { it.requestFocus() } } },
                    tabFocus = tabFocus,
                    narrow = layout == 0,
                    modifier = Modifier.width(previewW).glideOnMove().fillMaxHeight()
                        .onFocusChanged { if (it.hasFocus) column = 2 }
                        .lift(inside && column == 2, tile, scale = 1.01f, elevation = 0.dp),
                )
            }
        }
        if (vm.numberEntry.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(top = 80.dp, end = 42.dp).glass(RoundedCornerShape(18.dp)).padding(horizontal = 22.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Text(tr("Channel"), color = Tokens.Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(vm.numberEntry, color = Tokens.Text, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
            }
        }
        growing?.let { index ->
            val from = previewBounds[0]
            val grow = remember { Animatable(0f) }
            LaunchedEffect(index) {
                grow.animateTo(1f, Motion.spec(GROW_MS))
                onWatch(vm.channels, index)
                growing = null
            }
            // Drawn, not laid out: one dark rectangle moving from the preview tile to the whole screen.
            if (from != null) Box(
                Modifier.fillMaxSize().drawBehind {
                    val p = grow.value
                    val left = from.left * (1 - p)
                    val top = from.top * (1 - p)
                    val right = from.right + (size.width - from.right) * p
                    val bottom = from.bottom + (size.height - from.bottom) * p
                    val corner = 12.dp.toPx() * (1 - p)
                    drawRoundRect(Color.Black, Offset(left, top), Size(right - left, bottom - top), CornerRadius(corner))
                },
            )
        }
        menuFor?.let { c ->
            ChannelMenu(vm, c) {
                menuFor = null
                // Back on the channel the menu was for, wherever it now sits in the list.
                vm.returnTo(c.id)
            }
        }
    }

    // Opened from the top bar, Live TV waits on its pill: the list scrolls to the channel, but focus
    // moves there only once you go in (or type a number).
    LandOnTab(nav, tabFocus)
    LaunchedEffect(inside) { if (inside) holdOnTab = false }
    // Move focus when asked (first load, a number jump, or coming back from the player).
    LaunchedEffect(vm.focusRequest, vm.channels) {
        val target = vm.focusRequest ?: return@LaunchedEffect
        if (target !in vm.channels.indices) return@LaunchedEffect
        listState.scrollToItem((target - 3).coerceAtLeast(0))
        // The group showing, in view in its column too.
        groupState.scrollToItem((shownGroupIndex() - 2).coerceAtLeast(0))
        if (!holdOnTab) {
            // The row can take a few frames to appear (a busy TV, just back from the player): keep
            // trying for about a second rather than once.
            for (attempt in 0 until 60) {
                val row = channelFocus[target]
                if (row != null && runCatching { row.requestFocus() }.isSuccess) break
                delay(16)
            }
        }
        vm.focusRequest = null
    }
}

/**
 * A group in the Groups tile, as on the canvas: its initial in a chip (violet for the group being
 * shown) and its name; the group being shown sits on a soft band, and focus turns the row dark.
 * Squeezed beside the preview, only the chip shows.
 */
@Composable
internal fun GroupRow(
    name: String,
    compact: Boolean,
    trailing: String?,
    selected: Boolean,
    up: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(38.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(11.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Tokens.Bg else Color.Transparent,
            contentColor = if (selected) Tokens.Text else Tokens.Muted,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.size(28.dp).background(if (selected) Tokens.Accent else Tokens.Surface2, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (up) "‹" else name.trim().take(1).uppercase(), color = if (selected) Tokens.OnAccent else Tokens.Text, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
            if (!compact) {
                Text(if (up) "‹ ${name}" else name, fontSize = 11.5.sp, fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (trailing != null) Text(trailing, fontSize = 9.5.sp, modifier = Modifier.alpha(0.6f))
            }
        }
    }
}

@Composable
private fun ChannelRow(channel: LiveChannel, onNow: GuideEntry?, current: Boolean, images: ImageLoader, modifier: Modifier, onMenu: () -> Unit, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        // OK held (or Menu, a finger held, a right-click): what can be done with the channel.
        onLongClick = onMenu,
        modifier = modifier.fillMaxWidth().height(52.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(13.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (current) Tokens.Surface2 else Tokens.Bg,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(channel.number?.toString() ?: "", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(25.dp).alpha(0.6f))
            Logo(channel, images, 31.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(channel.name, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (onNow != null) Text(GuideFormat.range(onNow), fontSize = 9.5.sp, modifier = Modifier.alpha(0.65f))
                }
                if (onNow != null) {
                    Text(onNow.title, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(0.72f))
                    Track(GuideFormat.progress(onNow))
                }
            }
        }
    }
}

/** The canvas's preview panel: the channel on a 16:9 tile, what's on and next, and its buttons. */
@Composable
private fun PreviewPanel(
    channel: LiveChannel?,
    guide: List<GuideEntry>,
    favourite: Boolean,
    images: ImageLoader,
    onPictureBounds: (Rect) -> Unit,
    watchFocus: FocusRequester,
    onWatch: () -> Unit,
    onGuide: () -> Unit,
    onFavourite: () -> Unit,
    onBackToList: () -> Unit,
    tabFocus: FocusRequester,
    narrow: Boolean,
    modifier: Modifier,
) {
    Column(
        modifier.glass(RoundedCornerShape(18.dp)).padding(14.dp)
            // ▲ from the buttons goes to the Live TV pill, not into the channel list alongside.
            .focusProperties {
                onExit = { if (requestedFocusDirection == FocusDirection.Up && runCatching { tabFocus.requestFocus() }.isFailure) cancelFocusChange() }
            }
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        if (channel == null) return@Column
        val (bg, _) = Tokens.tint(channel.name)
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(bg)
                .onGloballyPositioned { onPictureBounds(it.boundsInRoot()) },
            contentAlignment = Alignment.Center,
        ) {
            Logo(channel, images, 92.dp)
            Text(
                "LIVE", color = Color.White, fontSize = 8.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.7.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(9.dp).background(Tokens.Live, RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
        val nowSec = System.currentTimeMillis() / 1000
        val now = guide.firstOrNull()?.takeIf { it.start <= nowSec }
        val next = if (now != null) guide.getOrNull(1) else guide.firstOrNull()
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(listOfNotNull(channel.number?.toString(), channel.name).joinToString(" · "), color = Tokens.Muted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(now?.title ?: channel.name, color = Tokens.Text, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val when_ = listOfNotNull(now?.let { GuideFormat.range(it) }, next?.let { tr("Next: ") + it.title + " at " + GuideFormat.time(it.start) })
            Text(when_.joinToString(" · ").ifEmpty { tr("No guide information for this channel.") }, color = Tokens.Muted, fontSize = 10.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            PillButton(
                tr("Watch"), onWatch,
                // ◀ from Watch returns to the channel that was focused.
                Modifier.focusRequester(watchFocus).onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft) { onBackToList(); true } else false
                },
                icon = Icons.play, rest = Tokens.Accent, restText = Tokens.OnAccent,
            )
            PillButton(if (narrow) null else tr("TV Guide"), onGuide, icon = Icons.guide)
            PillButton(null, onFavourite, icon = if (favourite) Icons.heartFilled else Icons.heart, restText = if (favourite) Tokens.Accent else Tokens.Text)
        }
    }
}

/** The channel's logo on a soft tile, or its initials when there's no logo or it can't load. */
@Composable
fun Logo(channel: LiveChannel, images: ImageLoader, size: Dp) {
    val (bg, fg) = Tokens.tint(channel.name)
    var loaded by remember(channel.image) { mutableStateOf(false) }
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(bg), contentAlignment = Alignment.Center) {
        if (!loaded) Text(Tokens.monogram(channel.name), color = fg, fontSize = (size.value / 3.2f).sp, fontWeight = FontWeight.ExtraBold)
        if (channel.image != null) {
            AsyncImage(
                model = channel.image,
                imageLoader = images,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                onError = { loaded = false },
                modifier = Modifier.size(size).padding(size / 10),
            )
        }
    }
}

/** The preview tile growing into the full player. */
private const val GROW_MS = 280
