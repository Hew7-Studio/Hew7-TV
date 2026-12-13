package dev.hew7.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.runtime.State
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * How Hew7 TV moves. Built for budget TVs: everything animates in the draw phase (scale, offset,
 * alpha, hardware shadows) rather than re-measuring layouts every frame, there is no live blur, and
 * all of it turns off with Settings → Animations or Android's "Remove animations".
 */
object Motion {
    /** False when the viewer turned animations off here or in Android's accessibility settings. */
    var enabled by mutableStateOf(true)
        private set

    /** The opening animation plays once per start of the app, like a TV's boot animation. */
    var introPlayed = false

    /** The deceleration every movement uses: quick out, gentle landing. */
    val Emphasized = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

    /** False when the system itself has animations turned off (Android's "Remove animations"); set by each system's app. */
    var systemAllows: () -> Boolean = { true }

    fun update(appSetting: Boolean) {
        enabled = appSetting && runCatching { systemAllows() }.getOrDefault(true)
    }

    /** A movement of [ms] milliseconds, or an instant change when animations are off. */
    fun <T> spec(ms: Int): FiniteAnimationSpec<T> = if (enabled) tween(ms, easing = Emphasized) else snap()

    /** The same, starting [delay] ms late. */
    fun <T> spec(ms: Int, delay: Int): FiniteAnimationSpec<T> = if (enabled) tween(ms, delay, Emphasized) else snap()
}

/**
 * Focus shown by lift instead of an outline: the item grows a touch and rises off the background
 * on the TV's own hardware shadow, which costs next to nothing to draw.
 */
fun Modifier.lift(lifted: Boolean, shape: Shape, scale: Float = 1f, elevation: Dp = 14.dp, glow: Color? = null): Modifier = composed {
    val t = animateFloatAsState(if (lifted) 1f else 0f, Motion.spec(220), label = "lift")
    graphicsLayer {
        val p = t.value
        val s = 1f + (scale - 1f) * p
        scaleX = s
        scaleY = s
        shadowElevation = elevation.toPx() * p
        this.shape = shape
        clip = false
        if (glow != null) {
            ambientShadowColor = glow
            spotShadowColor = glow
        }
    }
}

/** Hew7 TV's icon (Hew7's seven-band sunrise in a TV screen), drawn so its bands can sweep in. */
@Composable
fun HewIcon(size: Dp, modifier: Modifier = Modifier, bands: Float = 1f) {
    Canvas(modifier.size(size)) { drawHewIcon(Offset.Zero, this.size.width, bands) }
}

/** Draws the icon at [topLeft], [side] pixels square; [bands] (0–1) is how far the sunrise has drawn in. */
fun DrawScope.drawHewIcon(topLeft: Offset, side: Float, bands: Float) {
    val u = side / 108f // the icon's own 108-unit grid
    fun at(x: Float, y: Float) = Offset(topLeft.x + x * u, topLeft.y + y * u)
    drawRoundRect(Color(0xFF191B23), topLeft = topLeft, size = Size(side, side), cornerRadius = CornerRadius(24 * u))
    val white = Color.White
    drawRoundRect(white, topLeft = at(24f, 30f), size = Size(60 * u, 42 * u), cornerRadius = CornerRadius(6 * u), style = Stroke(3.5f * u))
    drawLine(white, at(44f, 80f), at(64f, 80f), strokeWidth = 3.5f * u, cap = StrokeCap.Round)
    // Outer band first, each a moment after the last, sweeping from left to right like a rising sun.
    for (i in 0 until 7) {
        val t = ((bands * 8f) - i).coerceIn(0f, 1f)
        if (t <= 0f) continue
        val r = 19f - 2.4f * i
        drawArc(
            SunriseBands[i], startAngle = 180f, sweepAngle = 180f * t, useCenter = false,
            topLeft = at(54f - r, 63f - r), size = Size(2 * r * u, 2 * r * u),
            style = Stroke(1.7f * u, cap = StrokeCap.Round),
        )
    }
    drawRoundRect(white.copy(alpha = bands.coerceIn(0f, 1f)), topLeft = at(34f, 64.2f), size = Size(40 * u, 2 * u), cornerRadius = CornerRadius(u))
}

private val SunriseBands = listOf(
    Color(0xFFFF4D4D), Color(0xFFFF9F43), Color(0xFFFECA57), Color(0xFF1DD1A1),
    Color(0xFF48DBFB), Color(0xFF54A0FF), Color(0xFFA55EEA),
)

/** Where the small icon sits in the top bar (and the setup header): 42 dp in, centred in 66 dp. */
val BrandIconSize = 23.dp
private val BrandIconLeft = 42.dp
private val BrandIconTop = 21.5.dp

/** True while the opening animation runs; the top bar's own icon stays hidden until it lands. */
var introRunning by mutableStateOf(false)

/**
 * The opening animation, played over the first screen once per start: the icon appears large in
 * the middle and its sunrise draws in, then it shrinks into its place at the top left while the
 * screen beneath rises into view ([progress] drives that rise). Any key press finishes it at once.
 */
@Composable
fun IntroOverlay(skip: Boolean, progress: (Float) -> Unit, onReveal: () -> Unit, onDone: () -> Unit) {
    val bands = remember { Animatable(0f) }
    val fly = remember { Animatable(0f) }
    LaunchedEffect(skip) {
        if (skip || !Motion.enabled) {
            onReveal()
            progress(1f)
            onDone()
            return@LaunchedEffect
        }
        // Like a boot logo: the sunrise draws in while nothing else is being drawn, so it stays
        // smooth. Only then is the screen beneath prepared (its first draw is the slow part on a
        // budget TV), while the finished icon holds still; once frames come smoothly again (or
        // after 1.5 s at most) the icon flies to its corner and the screen rises.
        bands.animateTo(1f, tween(700, easing = LinearOutSlowInEasing))
        onReveal()
        var last = withFrameNanos { it }
        val first = last
        var calm = 0
        while (calm < 3 && last - first < 1_500_000_000L) {
            val now = withFrameNanos { it }
            calm = if (now - last < 20_000_000L) calm + 1 else 0
            last = now
        }
        launch { fly.animateTo(1f, tween(560, easing = Motion.Emphasized)) { progress(value) } }.join()
        onDone()
    }
    // No background of its own: the window behind is already the same colour, and on a budget TV
    // every full-screen fill costs several milliseconds (the screen fades in on its own, IntroHost).
    // The icon is drawn once at full size; once its sunrise is complete it is kept as a picture
    // (an offscreen layer), so the flight only moves and shrinks that picture instead of redrawing
    // its curves every frame. All values are read while drawing, so nothing is rebuilt per frame.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val start = 144.dp
        val left = (maxWidth - start) / 2
        val top = (maxHeight - start) / 2
        Canvas(
            Modifier
                .offset(left, top)
                .size(start)
                .graphicsLayer {
                    val p = fly.value
                    val s = 1f + (BrandIconSize.toPx() / start.toPx() - 1f) * p
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = s
                    scaleY = s
                    translationX = (BrandIconLeft.toPx() - left.toPx()) * p
                    translationY = (BrandIconTop.toPx() - top.toPx()) * p
                    compositingStrategy = if (bands.value >= 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                },
        ) { drawHewIcon(Offset.Zero, size.width, bands.value) }
    }
}

/**
 * Wraps the whole app: plays [IntroOverlay] on the first screen after a start, with the screen
 * beneath rising into view (one hardware layer, only while it plays). Keys work straight away;
 * the first press also finishes the animation.
 */
@Composable
fun IntroHost(content: @Composable () -> Unit) {
    var running by remember { mutableStateOf(!Motion.introPlayed && Motion.enabled) }
    var skip by remember { mutableStateOf(false) }
    // The screen is built only after the sunrise, so its slow first draw never interrupts it.
    var revealed by remember { mutableStateOf(!running) }
    val rise = remember { mutableFloatStateOf(if (running) 0f else 1f) }
    SideEffect { introRunning = running }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { if (running) skip = true; false }) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val p = rise.floatValue
                alpha = p
                // Fades each element as it draws instead of through an extra full-screen buffer.
                compositingStrategy = CompositingStrategy.ModulateAlpha
                translationY = (1f - p) * 18.dp.toPx()
                val s = 0.985f + 0.015f * p
                scaleX = s
                scaleY = s
            },
        ) { if (revealed) content() }
        if (running) {
            IntroOverlay(skip, progress = { rise.floatValue = it }, onReveal = { revealed = true }) {
                rise.floatValue = 1f
                Motion.introPlayed = true
                running = false
            }
        }
    }
}

/** A tile's rounded shape, for lift shadows. */
val TileShape = RoundedCornerShape(22.dp)

/**
 * A width that glides: [width] is read while laying out only, so an animating width re-measures
 * this piece each frame without recomposing the whole screen (cheap enough for budget TVs).
 */
fun Modifier.animatedWidth(width: State<Dp>): Modifier = layout { measurable, constraints ->
    val w = width.value.roundToPx().coerceIn(constraints.minWidth, constraints.maxWidth)
    val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** True while the on-screen keyboard is up for a [TvTextField], so screens can make room. */
var typingNow by mutableStateOf(false)

/**
 * Living tiles, the budget-TV way: a tile's new size is set once per change (one re-measure), and
 * the tile glides from where it was to where it now sits by moving its drawn picture, so no text
 * is re-wrapped during the movement.
 */
fun Modifier.glideOnMove(): Modifier = composed {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val last = remember { FloatArray(1) { Float.NaN } }
    onPlaced { coordinates ->
        val x = coordinates.positionInParent().x
        val previous = last[0]
        last[0] = x
        if (!previous.isNaN() && previous != x && Motion.enabled) {
            scope.launch {
                offset.snapTo(offset.value + (previous - x))
                offset.animateTo(0f, tween(440, easing = Motion.Emphasized))
            }
        }
    }.graphicsLayer { translationX = offset.value }
}

/**
 * How lists follow the remote: they move only when the item in focus is cut off, and then only far
 * enough to show it, in one short even slide (instant with animations off). Moving along a row that
 * is already in full view moves nothing, so the posters around it never shift. Replaces the default
 * spring, which also re-centred on every move and made whole rows jump.
 */
@OptIn(ExperimentalFoundationApi::class)
val CalmScroll: BringIntoViewSpec = object : BringIntoViewSpec {
    @Suppress("DEPRECATION")
    override val scrollAnimationSpec: AnimationSpec<Float> get() = Motion.spec(220)

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
        // Bigger than the list: line its start up with the list's.
        size > containerSize -> offset
        offset < 0 -> offset
        offset + size > containerSize -> offset + size - containerSize
        else -> 0f
    }
}

/** Lists inside [content] follow the remote the calm way (see [CalmScroll]). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CalmScrolling(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides CalmScroll, content = content)
}

/**
 * Brings the whole row (posters and their titles) into view once when focus enters it, so moving
 * along it afterwards finds every poster already in full view and nothing scrolls (see [CalmScroll]).
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.showWholeRowOnEnter(): Modifier = composed {
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    var had by remember { mutableStateOf(false) }
    bringIntoViewRequester(requester).onFocusChanged {
        if (it.hasFocus && !had) scope.launch { requester.bringIntoView() }
        had = it.hasFocus
    }
}
