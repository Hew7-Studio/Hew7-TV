package dev.hew7.tv.player

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecList
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.KeyHints
import dev.hew7.tv.ui.SidePanel
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicReference

/**
 * Whether this device can play two channels at once: not a low-memory device, and its video
 * decoder takes two streams at a time. Budget TVs often can't, and then multi-view isn't offered.
 */
fun canShowTwo(context: Context): Boolean {
    if ((context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice) return false
    return runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals("video/avc", true) } && !it.name.startsWith("OMX.google") && !it.name.startsWith("c2.android") }
            .any { it.getCapabilitiesForType("video/avc").maxSupportedInstances >= 2 }
    }.getOrDefault(false)
}

/**
 * Two channels side by side on a TV or phone. Each is its own player through the guarded network;
 * only the highlighted one is heard. ◀ ▶ choose; OK watches it full screen (or adds a channel to an
 * empty side); Back goes back to the channel highlighted.
 */
@OptIn(UnstableApi::class)
@Composable
fun MultiView(repo: ProviderRepository, channels: List<LiveChannel>, start: Int, onExit: (Int) -> Unit) {
    val slots = remember { mutableStateListOf<Int?>(start, null) }
    var focused by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<Int?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(picking) { if (picking == null) { delay(60); runCatching { focus.requestFocus() } } }
    fun leave() = onExit(slots.getOrNull(focused) ?: slots.firstOrNull { it != null } ?: start)
    fun open(slot: Int) { val c = slots[slot]; if (c == null) picking = slot else onExit(c) }
    BackHandler(enabled = picking == null) { leave() }

    Box(
        Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || picking != null) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { focused = 0; true }
                    Key.DirectionRight -> { focused = 1; true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { open(focused); true }
                    else -> false
                }
            },
    ) {
        Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            for (slot in 0..1) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 60.dp)) {
                    Side(repo, slots[slot]?.let { channels.getOrNull(it) }, slot == focused) { if (focused == slot) open(slot) else focused = slot }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).background(Color(0xCC0A0E18), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 7.dp)) {
            KeyHints("◀ ▶" to "Choose", "OK" to "Full Screen", "Back" to "Back", color = Color(0xFFB9B9BE), chip = Color(0x33FFFFFF), chipText = Color.White)
        }
    }
    picking?.let { slot ->
        Picker(channels, slots.filterNotNull().toSet()) { picked ->
            if (picked != null) { slots[slot] = picked; focused = slot }
            picking = null
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun Side(repo: ProviderRepository, channel: LiveChannel?, focused: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val edge = if (focused) Tokens.Accent else Color(0x33FFFFFF)
    val frame = Modifier.fillMaxSize().border(if (focused) 3.dp else 1.dp, edge, shape).clickable(onClick = onClick)
    if (channel == null) {
        Box(frame.background(Color(0xFF0A0E18), shape), contentAlignment = Alignment.Center) {
            Text("＋  " + tr("Add a Channel"), color = if (focused) Color.White else Color(0xFFB9B9BE), fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        return
    }
    val context = LocalContext.current
    val origin = remember(channel.id) { AtomicReference<String?>(null) }
    // Not tunnelled: two pictures at once go through the normal path.
    val player = remember(channel.id) { buildPlayer(context, repo, origin, tunnel = false) }
    var failed by remember(channel.id) { mutableStateOf(false) }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, focused) { player.volume = if (focused) 1f else 0f }
    LaunchedEffect(player) {
        var extension = "ts"
        while (true) {
            val url = repo.streamAddress(channel.locator, extension)
            if (url == null) { failed = true; return@LaunchedEffect }
            origin.set(url.host)
            if (!loadOrReport(player, MediaItem.Builder().setUri(url.full()).streamType(url.path, null).build(), 0)) { failed = true; return@LaunchedEffect }
            player.playWhenReady = true
            // As the player does: an Xtream channel that won't come as .ts is tried as HLS.
            val error = kotlinx.coroutines.suspendCancellableCoroutine<PlaybackException?> { cont ->
                val listener = object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) { player.removeListener(this); if (cont.isActive) cont.resumeWith(Result.success(error)) }
                }
                player.addListener(listener)
                cont.invokeOnCancellation { player.removeListener(listener) }
            }
            if (error != null && extension == "ts" && channel.locator is StreamLocator.Xtream) extension = "m3u8" else { failed = true; return@LaunchedEffect }
        }
    }
    Box(frame.background(Color.Black, shape)) {
        if (!failed) VideoFrame(player, PictureShape.FIT)
        else Text(tr("Couldn't play. Your provider may allow fewer streams at once."), color = Color(0xFFB9B9BE), fontSize = 12.sp,
            modifier = Modifier.align(Alignment.Center).padding(16.dp))
        Text((if (focused) "🔊  " else "") + listOfNotNull(channel.number?.toString(), channel.name).joinToString(" · "),
            color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(Color(0xB30A0E18), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

/** A channel for the empty side, from the list the player came from (minus the one already showing). */
@Composable
private fun Picker(channels: List<LiveChannel>, showing: Set<Int>, onDone: (Int?) -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
    BackHandler { onDone(null) }
    val choices = channels.indices.filter { it !in showing }
    SidePanel(tr("Add a Channel"), onDismiss = { onDone(null) }) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            itemsIndexed(choices) { n, i ->
                val c = channels[i]
                Surface(
                    onClick = { onDone(i) },
                    modifier = Modifier.fillMaxWidth().then(if (n == 0) Modifier.focusRequester(first) else Modifier),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Tokens.Surface2, contentColor = Tokens.Text,
                        focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                ) {
                    Text(listOfNotNull(c.number?.toString(), c.name).joinToString("  ·  "), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                }
            }
        }
        KeyHints("OK" to "Choose", "Back" to "Back")
    }
}
