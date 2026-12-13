package dev.hew7.tv.player

import dev.hew7.tv.i18n.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.LineIcon
import dev.hew7.tv.ui.Text
import kotlinx.coroutines.delay
import kotlin.math.abs

/*
 * Touch gestures on the picture, the same on a phone and a PC (mouse too, where it makes sense):
 * tap shows or hides the info bar; double-tap left/right steps back/on (a channel, or 10 s that adds
 * up with each double-tap), in the middle plays or pauses; a sideways swipe changes channel or scrubs
 * a film; swipe up opens Options, swipe down goes back. A lock makes the picture ignore touch (only
 * three quick taps, or a press-and-hold, on the unlock button undo it); the remote, keyboard and
 * system Back still work.
 */

/** What a player does for each gesture. [seek] is null for live TV, where sideways steps change channel. */
class PlayerGestureActions(
    val onTap: () -> Unit,
    val onPlayPause: () -> Unit,
    val onStep: (Int) -> Unit,
    val onOptions: () -> Unit,
    val onBack: () -> Unit,
    val seek: SeekActions? = null,
    /** A finger held down (not while locked); null when it does nothing here. */
    val onLongPress: (() -> Unit)? = null,
)

class SeekActions(
    val position: () -> Long,
    val duration: () -> Long,
    val seekTo: (Long) -> Unit,
    /** While a finger slides: where the film would land ([jumpMs] from where it was), for the seek bar. */
    val preview: ((jumpMs: Long, atMs: Long) -> Unit)? = null,
)

/** A player's touch lock and the brief hint that names what a gesture just did. */
@Stable
class PlayerTouch {
    var locked by mutableStateOf(false)
    /** When the unlock button was last asked for (it shows for a few seconds). */
    internal var unlockShownAt by mutableLongStateOf(0L)
    internal var hint by mutableStateOf<String?>(null)
    internal var hintAt by mutableLongStateOf(0L)
    /**
     * The player's current actions. The gesture detectors read them from here rather than restarting
     * whenever the screen updates (a film's time moves twice a second), which would break double-taps.
     */
    internal var actions: PlayerGestureActions? = null
    // Double-tap seeks in a row add up ("+10 s", "+20 s"...).
    private var seekRun = 0L
    private var seekRunAt = 0L

    fun lock() { locked = true; unlockShownAt = 0L; say(tr("Touch locked")) }

    internal fun say(text: String) { hint = text; hintAt = System.currentTimeMillis() }

    internal fun seekRun(step: Long): Long {
        val now = System.currentTimeMillis()
        seekRun = if (now - seekRunAt < 1500 && (seekRun > 0) == (step > 0)) seekRun + step else step
        seekRunAt = now
        return seekRun
    }
}

@Composable
fun rememberPlayerTouch(): PlayerTouch = remember { PlayerTouch() }

private const val STEP_MS = 10_000L
// A full-width swipe moves a film this far (less for a short one), so scrubbing stays fine-grained.
private const val SCRUB_WIDTH_MS = 5 * 60_000L

fun Modifier.playerGestures(
    touch: PlayerTouch,
    actions: PlayerGestureActions,
    onWake: () -> Unit,
    onInput: () -> Unit,
): Modifier = this.also { touch.actions = actions }
    .pointerInput(touch) {
        // Only watches (nothing consumed): the pointer wakes the bar, any press keeps it up, right-click opens Options.
        // Windows sends a "moved" right after a click without the pointer going anywhere: only a real
        // move wakes the bar, or a click on the picture could never hide it.
        var last = Offset.Unspecified
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val at = e.changes.firstOrNull()?.position ?: continue
                val moved = last == Offset.Unspecified || (at - last).getDistance() > 6f
                last = at
                if (touch.locked) continue
                when {
                    // A mouse moving wakes the bar; a finger moving is a swipe (seeking, changing channel),
                    // which shows only its own seek bar or hint, never the whole info card.
                    e.type == PointerEventType.Move -> if (moved && e.changes.first().type != PointerType.Touch) onWake()
                    e.type == PointerEventType.Press && e.buttons.isSecondaryPressed -> touch.actions?.onOptions()
                    e.type == PointerEventType.Press -> onInput()
                }
            }
        }
    }
    .pointerInput(touch) {
        detectTapGestures(
            onTap = {
                if (touch.locked) touch.unlockShownAt = System.currentTimeMillis() else touch.actions?.onTap()
            },
            onLongPress = { if (!touch.locked) touch.actions?.onLongPress?.invoke() },
            onDoubleTap = { at ->
                val actions = touch.actions
                if (touch.locked || actions == null) return@detectTapGestures
                val third = size.width / 3f
                val step = when {
                    at.x < third -> -1
                    at.x > third * 2 -> 1
                    else -> 0
                }
                val seek = actions.seek
                when {
                    step == 0 -> actions.onPlayPause()
                    seek != null -> {
                        val duration = seek.duration()
                        val target = (seek.position() + step * STEP_MS).coerceIn(0, if (duration > 0) duration - 1000 else Long.MAX_VALUE)
                        seek.seekTo(target)
                        // A player with the slim seek bar shows the jump there; otherwise a hint in the middle.
                        if (seek.preview == null) {
                            val run = touch.seekRun(step * STEP_MS)
                            touch.say((if (run > 0) "⏩ +" else "⏪ −") + "${abs(run) / 1000} s")
                        }
                    }
                    else -> {
                        actions.onStep(step)
                        touch.say(if (step > 0) tr("Next channel") else tr("Previous channel"))
                    }
                }
            },
        )
    }
    .pointerInput(touch) {
        var total = Offset.Zero
        var startAt = 0L
        // A swipe that starts at the screen's edge is the phone's own (Back, Home, notifications): left to it.
        var fromEdge = false
        val edge = 40.dp.toPx()
        val threshold = 48.dp.toPx()
        fun scrubTarget(seek: SeekActions): Long {
            val duration = seek.duration()
            val span = if (duration > 0) minOf(duration, SCRUB_WIDTH_MS) else SCRUB_WIDTH_MS
            val moved = (total.x / size.width * span).toLong()
            return (startAt + moved).coerceIn(0, if (duration > 0) duration - 1000 else Long.MAX_VALUE)
        }
        detectDragGestures(
            onDragStart = { at ->
                fromEdge = at.x < edge || at.y < edge || at.x > size.width - edge || at.y > size.height - edge
                total = Offset.Zero
                startAt = touch.actions?.seek?.position() ?: 0L
            },
            onDrag = { change, amount ->
                if (touch.locked || fromEdge) return@detectDragGestures
                change.consume()
                total += amount
                val seek = touch.actions?.seek
                // A film follows the finger sideways, showing where it will land.
                if (seek != null && abs(total.x) > abs(total.y) && abs(total.x) > threshold) {
                    val target = scrubTarget(seek)
                    val preview = seek.preview
                    if (preview != null) preview(target - startAt, target)
                    else {
                        val duration = seek.duration()
                        touch.say(clock(target) + if (duration > 0) " / " + clock(duration) else "")
                    }
                }
            },
            onDragEnd = {
                val actions = touch.actions
                if (touch.locked || fromEdge || actions == null) return@detectDragGestures
                val seek = actions.seek
                when {
                    abs(total.x) > abs(total.y) && abs(total.x) > threshold ->
                        if (seek != null) seek.seekTo(scrubTarget(seek))
                        else {
                            // Swiping left brings in the next channel, as pages turn.
                            val step = if (total.x < 0) 1 else -1
                            actions.onStep(step)
                            touch.say(if (step > 0) tr("Next channel") else tr("Previous channel"))
                        }
                    abs(total.y) > threshold && total.y < 0 -> actions.onOptions()
                    abs(total.y) > threshold -> actions.onBack()
                }
            },
        )
    }

/**
 * The gesture hint in the middle of the picture, and while touch is locked the unlock button (shown
 * for a few seconds after a tap; tap it three times, or press and hold it, to unlock).
 */
@Composable
fun BoxScope.PlayerTouchOverlay(touch: PlayerTouch) {
    var hintVisible by remember { mutableStateOf(false) }
    LaunchedEffect(touch.hintAt) {
        if (touch.hint == null) return@LaunchedEffect
        hintVisible = true
        delay(1100)
        hintVisible = false
    }
    AnimatedVisibility(hintVisible, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
        Text(
            touch.hint.orEmpty(), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.background(Color(0xCC0A0E18), RoundedCornerShape(16.dp)).padding(horizontal = 22.dp, vertical = 12.dp),
        )
    }
    var unlockVisible by remember { mutableStateOf(false) }
    LaunchedEffect(touch.unlockShownAt, touch.locked) {
        unlockVisible = touch.locked && touch.unlockShownAt > 0
        if (!unlockVisible) return@LaunchedEffect
        delay(3000)
        unlockVisible = false
    }
    val unlock by rememberUpdatedState { touch.locked = false; touch.say(tr("Touch unlocked")) }
    AnimatedVisibility(unlockVisible, Modifier.align(Alignment.TopStart), enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier.padding(start = 32.dp, top = 23.dp)
                .background(Color(0xCC0A0E18), RoundedCornerShape(50))
                // Three quick taps unlock (a Windows touchscreen doesn't pass a held finger on reliably);
                // press-and-hold still works where it does. A stray touch can't do either.
                .pointerInput(Unit) {
                    var taps = 0
                    var firstAt = 0L
                    detectTapGestures(
                        onLongPress = { unlock() },
                        onTap = {
                            val now = System.currentTimeMillis()
                            if (now - firstAt > 1500) { taps = 0; firstAt = now }
                            taps++
                            touch.unlockShownAt = now // stays up while being tapped
                            if (taps >= 3) { taps = 0; unlock() } else touch.say(tr("Tap {} more", 3 - taps))
                        },
                    )
                }
                // On a Windows touchscreen a held finger can arrive as a right-click instead: that unlocks too.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) unlock()
                        }
                    }
                }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box { LineIcon(Icons.lock, 16.dp, Color.White) }
            Text(tr("Tap 3 times to unlock"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}
