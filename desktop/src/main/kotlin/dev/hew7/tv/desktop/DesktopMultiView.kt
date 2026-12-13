package dev.hew7.tv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.KeyHints
import dev.hew7.tv.ui.SidePanel
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import kotlinx.coroutines.delay
import java.awt.Rectangle
import kotlin.math.roundToInt

/** Most channels at once: each is its own stream and picture, so the PC (and provider) must keep up. */
private const val MAX_TILES = 4

/**
 * Several channels at once, 2 side by side or 4 in a grid. Each tile is its own locked-down libmpv
 * and stream relay (exactly as the player), its picture in its own window placed behind the tile.
 * Only the highlighted tile is heard. Arrows move between tiles; Enter on a channel watches it full
 * screen, on an empty tile adds one; L changes the layout, Delete empties a tile, Esc goes back.
 */
@Composable
internal fun DesktopMultiView(repo: ProviderRepository, channels: List<LiveChannel>, start: Int, images: ImageLoader, limit: Int?, onExit: (Int) -> Unit) {
    // No more channels than the provider's plan allows at once (four when it doesn't say).
    val most = (limit ?: MAX_TILES).coerceIn(1, MAX_TILES)
    val slots = remember { mutableStateListOf<Int?>(start, null, null, null) }
    var four by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<Int?>(null) }
    val focus = remember { FocusRequester() }
    val shown = if (four) MAX_TILES else 2
    KeepAwake()
    PlayerFullScreen()
    // The window is see-through where the tiles' pictures are.
    DisposableEffect(Unit) {
        PlayerWindow.videoBehind = true
        onDispose { PlayerWindow.videoBehind = false }
    }
    LaunchedEffect(picking) { if (picking == null) { delay(60); runCatching { focus.requestFocus() } } }

    fun leave() = onExit(slots.getOrNull(focused) ?: slots.firstOrNull { it != null } ?: start)
    fun open(slot: Int) {
        val c = slots[slot]
        when {
            c != null -> onExit(c)
            slots.count { it != null } >= most -> note = tr("Your provider's plan allows {} streams at once.", most)
            else -> picking = slot
        }
    }
    BackHandler(enabled = picking == null) { leave() }

    Box(
        Modifier.fillMaxSize().background(VideoHole)
            .focusRequester(focus).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || picking != null) return@onKeyEvent false
                val cols = 2
                when (e.key) {
                    Key.DirectionRight -> { if (focused % cols == 0 && focused + 1 < shown) focused++; true }
                    Key.DirectionLeft -> { if (focused % cols == 1) focused--; true }
                    Key.DirectionDown -> { if (focused + cols < shown) focused += cols; true }
                    Key.DirectionUp -> { if (focused - cols >= 0) focused -= cols; true }
                    Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> { open(focused); true }
                    // Four tiles only when the plan allows three or more streams.
                    Key.L -> { if (most >= 3) { four = !four; if (focused >= (if (four) MAX_TILES else 2)) focused = 0 }; true }
                    Key.Delete, Key.Backspace -> { if (slots.count { it != null } > 1) slots[focused] = null; true }
                    else -> false
                }
            },
    ) {
        Column(Modifier.fillMaxSize().padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val rows = if (four) listOf(0 to 1, 2 to 3) else listOf(0 to 1)
            rows.forEach { (a, b) ->
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (slot in listOf(a, b)) {
                        Box(Modifier.weight(1f).fillMaxSize()) {
                            Tile(repo, slots[slot]?.let { channels.getOrNull(it) }, slot == focused,
                                onClick = { if (focused == slot) open(slot) else focused = slot })
                        }
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).background(Color(0xCC0A0E18), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 7.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                note?.let { Text(it, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp)) }
                if (most >= 3) KeyHints("Enter" to "Full Screen", "L" to if (four) "2 Channels" else "4 Channels", "Del" to "Remove", "Esc" to "Back",
                    color = Color(0xFFB9B9BE), chip = Color(0x33FFFFFF), chipText = Color.White)
                else KeyHints("Enter" to "Full Screen", "Del" to "Remove", "Esc" to "Back",
                    color = Color(0xFFB9B9BE), chip = Color(0x33FFFFFF), chipText = Color.White)
            }
        }
    }

    picking?.let { slot ->
        ChannelPicker(channels, slots.filterNotNull().toSet()) { picked ->
            if (picked != null) { slots[slot] = picked; focused = slot }
            picking = null
        }
    }
}

/** One tile: its channel playing (heard only when [focused]), or a place to add one. */
@Composable
private fun Tile(repo: ProviderRepository, channel: LiveChannel?, focused: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val edge = if (focused) Tokens.Accent else Color(0x33FFFFFF)
    if (channel == null) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFF0A0E18), shape).border(if (focused) 3.dp else 1.dp, edge, shape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text("＋  " + tr("Add a Channel"), color = if (focused) Color.White else Color(0xFFB9B9BE), fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        return
    }
    val playback = remember(channel.id) { Playback(repo) }
    DisposableEffect(playback) { onDispose { playback.close() } }
    val engine = playback.engine as? MpvEngine ?: return
    var failed by remember(channel.id) { mutableStateOf(false) }
    val density = LocalDensity.current.density
    // Its picture sits behind this tile, in the window's own units.
    DisposableEffect(engine) {
        engine.attach(PlayerWindow.window)
        onDispose { engine.attach(null) }
    }
    LaunchedEffect(engine, focused) { engine.setMuted(!focused) }
    LaunchedEffect(playback, channel.id) {
        var extension = "ts"
        while (true) {
            val url = repo.streamAddress(channel.locator, extension)
            if (url == null || !playback.start(url.full(), url.host, 0)) { failed = true; return@LaunchedEffect }
            // As the player does: an Xtream channel that won't come as .ts is tried as HLS.
            while (engine.failed == null && !engine.ended) delay(500)
            if (extension == "ts" && channel.locator is StreamLocator.Xtream) extension = "m3u8" else { failed = true; return@LaunchedEffect }
        }
    }
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { c ->
                val b = c.boundsInWindow()
                engine.setArea(Rectangle((b.left / density).roundToInt(), (b.top / density).roundToInt(),
                    (b.width / density).roundToInt(), (b.height / density).roundToInt()))
            }
            .background(if (engine.showingPicture && !failed) VideoHole else Color(0xFF05070C), shape)
            .border(if (focused) 3.dp else 1.dp, edge, shape)
            .clickable(onClick = onClick),
    ) {
        if (!engine.showingPicture || failed) {
            Text(if (failed) tr("Couldn't play. Your provider may allow fewer streams at once.") else tr("Loading…"),
                color = Color(0xFFB9B9BE), fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).padding(16.dp))
        }
        Row(
            Modifier.align(Alignment.TopStart).padding(8.dp).background(Color(0xB30A0E18), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text((if (focused) "🔊  " else "") + listOfNotNull(channel.number?.toString(), channel.name).joinToString(" · "),
                color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Picks a channel for a tile, from the list the player came from; channels already showing are left out. */
@Composable
private fun ChannelPicker(channels: List<LiveChannel>, showing: Set<Int>, onDone: (Int?) -> Unit) {
    val first = remember { FocusRequester() }
    val state = rememberLazyListState()
    LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
    BackHandler { onDone(null) }
    val choices = channels.indices.filter { it !in showing }
    SidePanel(tr("Add a Channel"), onDismiss = { onDone(null) }) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = state, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            itemsIndexed(choices) { n, i ->
                val c = channels[i]
                Surface(
                    onClick = { onDone(i) },
                    modifier = Modifier.fillMaxWidth().then(if (n == 0) Modifier.focusRequester(first) else Modifier),
                    shape = dev.hew7.tv.ui.ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                    colors = dev.hew7.tv.ui.ClickableSurfaceDefaults.colors(
                        containerColor = Tokens.Surface2, contentColor = Tokens.Text,
                        focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
                    ),
                    scale = dev.hew7.tv.ui.ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                ) {
                    Text(listOfNotNull(c.number?.toString(), c.name).joinToString("  ·  "), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                }
            }
        }
        KeyHints("Enter" to "Choose", "Esc" to "Back")
    }
}
