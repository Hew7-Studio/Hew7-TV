package dev.hew7.tv.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Whether the viewer is using a pointer (mouse or touch) rather than a remote or keyboard right now.
 * The TV look stays as it is; with a pointer, items light up under it and a back button appears.
 */
object Pointer {
    var active by mutableStateOf(false)
        internal set
}

/** Put on the app's root: any pointer movement or press switches to pointer mode, any key back. */
fun Modifier.trackPointerMode(): Modifier = this
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type == PointerEventType.Move || e.type == PointerEventType.Press || e.type == PointerEventType.Scroll) Pointer.active = true
            }
        }
    }
    .onPreviewKeyEvent { Pointer.active = false; false }

/**
 * Lets a finger (or a mouse) drag a list, with a flick carrying on, where the system doesn't already:
 * a PC's touchscreen reaches the app as a mouse, which lists otherwise only scroll with the wheel.
 * Touch on a phone is left to the list's own scrolling: it isn't even looked at, since claiming a
 * finger's drag here (even to ignore it) would stop the list underneath from scrolling. A drag never
 * counts as a click on an item.
 */
fun Modifier.dragScroll(state: ScrollableState, vertical: Boolean = true): Modifier = composed {
    val scope = rememberCoroutineScope()
    val fling = ScrollableDefaults.flingBehavior()
    pointerInput(state, vertical) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.type != PointerType.Mouse) return@awaitEachGesture
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            val moved = if (vertical) awaitVerticalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                else awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
            moved ?: return@awaitEachGesture
            val follow: (PointerInputChange) -> Unit = { change ->
                val delta = change.positionChange()
                change.consume()
                tracker.addPosition(change.uptimeMillis, change.position)
                state.dispatchRawDelta(-(if (vertical) delta.y else delta.x))
            }
            val ended = if (vertical) verticalDrag(moved.id, follow) else horizontalDrag(moved.id, follow)
            if (ended) {
                val v = tracker.calculateVelocity()
                scope.launch { state.scroll { with(fling) { performFling(-(if (vertical) v.y else v.x)) } } }
            }
        }
    }
}

/** Where the PC's back button goes: in the top bar, beside the logo, on screens that have one. */
object PointerBack {
    /** How many top bars are on screen (they show the button themselves). */
    var inTopBar by mutableIntStateOf(0)
        internal set
}

/** True when the PC's back button should show: a pointer in use and somewhere to go back to. */
@Composable
private fun backWanted(): Boolean {
    // Reads version first, so the button follows screens' Back handlers as they come and go.
    val version = BackPresses.version
    return !Device.hasSystemBack && Pointer.active && version >= 0 && BackPresses.wanted
}

@Composable
private fun BackCircle(modifier: Modifier, size: Dp = 30.dp) {
    Surface(
        onClick = { BackPresses.press() },
        modifier = modifier.size(size),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(Tokens.Surface2, Tokens.Text, Tokens.Text, Tokens.Bg),
        scale = ClickableSurfaceDefaults.scale(1.08f),
    ) {
        Box(contentAlignment = Alignment.Center) { LineIcon(Icons.back, size / 2) }
    }
}

/**
 * On a PC only: the ← at the start of a side panel's title (Options, Settings, Search). It does what
 * Esc does there: back a page, or closes the panel. Always shown on a PC, mouse or not, so the way
 * out is plain to see; TVs and phones use their own Back.
 */
@Composable
fun PanelBackButton() {
    if (!Device.hasSystemBack) BackCircle(Modifier.padding(end = 12.dp), size = 34.dp)
}

/**
 * On a PC only (TVs and phones have a system Back): the ← in the top bar, just left of the logo and
 * lined up with it.
 */
@Composable
fun TopBarBackButton() {
    DisposableEffect(Unit) {
        PointerBack.inTopBar++
        onDispose { PointerBack.inTopBar-- }
    }
    if (backWanted()) BackCircle(Modifier.padding(end = 10.dp))
}

/**
 * On a PC only, on screens without a top bar (details, the guide): the ← exactly where the top bar's
 * own ← sits on the screen behind (42 in, 18 down), so going to one of these screens and back it
 * stays put. Those screens leave room for it on a PC ([Device.hasSystemBack] false).
 */
@Composable
fun BoxScope.PointerBackButton(show: Boolean) {
    val wanted = show && PointerBack.inTopBar == 0 && backWanted()
    // Shown once the screen has settled: while one screen gives way to the next (leaving the player,
    // say) there's briefly no top bar yet, and the corner button would flash up for that moment.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(wanted) {
        settled = false
        if (wanted) {
            kotlinx.coroutines.delay(SETTLE_MS)
            settled = true
        }
    }
    if (wanted && settled) BackCircle(Modifier.align(Alignment.TopStart).padding(start = 42.dp, top = 18.dp))
}

/** How long a screen must stay before its corner back button shows (longer than a screen change). */
private const val SETTLE_MS = 350L
