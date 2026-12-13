package dev.hew7.tv.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.ui.WindowBar
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.ui.Backdrop
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.ui.window.WindowState
import java.awt.Cursor
import java.awt.Toolkit
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.window.WindowPosition
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle

/**
 * Hew7 TV's window, drawn by the app: a slim title bar along the top (the app's icon and name on the
 * left, minimise / maximise / close on the right) over the TV-style screens. Drag the bar to move the
 * window, double-click it to maximise or restore, drag an edge to resize. Windows manages the moving
 * and resizing ([NativeFrame]), so Snap works as on any window: drag to an edge or corner, Win +
 * arrows, Win + Z, or rest the pointer on the maximise button for its layouts. Maximised, the window
 * fills the screen above the taskbar; a video playing in a maximised window covers the whole screen,
 * with no title bar or taskbar. None of this takes keyboard focus, so arrow keys work as on the TV.
 */
@Composable
fun FrameWindowScope.WindowChrome(state: WindowState, repo: ProviderRepository, onClose: () -> Unit, content: @Composable () -> Unit) {
    // Maximising is done here rather than by Windows, so the window fits the screen exactly (Java sizes
    // a frameless window wrongly when the display is scaled). The window starts maximised; restoring
    // gives a 16:9 window in the middle.
    var maximised by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var restoreTo by remember { mutableStateOf<Rectangle?>(null) }
    // When the app itself last moved the window: the move events that follow are its own, not Windows' Snap.
    var placedAt by remember { mutableStateOf(0L) }
    fun place(r: Rectangle) {
        placedAt = System.currentTimeMillis()
        if (window.bounds != r) window.bounds = r
    }
    /** Where a maximised window goes: the whole screen while a video plays, else the part above the taskbar. */
    fun maximisedArea(): Rectangle = window.graphicsConfiguration.let { if (playing) screenArea(it) else workArea(it) }
    fun maximise() {
        if (!maximised) restoreTo = window.bounds
        maximised = true
        place(maximisedArea())
    }
    fun restore() {
        maximised = false
        place(restoreTo ?: centred(window.graphicsConfiguration))
    }
    fun toggleMaximised() = if (maximised) restore() else maximise()

    PlayerWindow.window = window
    PlayerWindow.fullScreen = { on ->
        playing = on
        if (maximised) place(maximisedArea())
    }
    LaunchedEffect(Unit) {
        // Windows turns a held finger into a right-click (the press-and-hold circle); switched off for this
        // window, so holds reach the app as holds (hold to unlock the player's touch lock).
        runCatching { TouchHold.disablePressAndHold(window) }
        NativeFrame.onToggleMaximised = { toggleMaximised() }
        NativeFrame.onSystemMaximised = { maximise() }
        NativeFrame.install(window)
        place(maximisedArea())
    }
    // Moved or resized by Windows (Snap, Win + arrows, an edge dragged): no longer maximised.
    DisposableEffect(Unit) {
        val listener = object : ComponentAdapter() {
            override fun componentMoved(e: ComponentEvent) = check()
            override fun componentResized(e: ComponentEvent) = check()
            fun check() {
                if (!maximised || System.currentTimeMillis() - placedAt < 800 || state.isMinimized) return
                val expected = maximisedArea()
                val b = window.bounds
                // A few pixels out is rounding (display scaling), not a move.
                val off = maxOf(kotlin.math.abs(b.x - expected.x), kotlin.math.abs(b.y - expected.y), kotlin.math.abs(b.width - expected.width), kotlin.math.abs(b.height - expected.height))
                if (off > 4) maximised = false
            }
        }
        window.addComponentListener(listener)
        onDispose { window.removeComponentListener(listener) }
    }
    // The title bar, except over a video filling the screen.
    val bar = !(maximised && playing)
    val density = LocalDensity.current
    SideEffect {
        NativeFrame.maximised = maximised
        with(density) {
            NativeFrame.captionHeight = if (bar) TITLE_BAR.roundToPx() else 0
            NativeFrame.edge = 6.dp.roundToPx()
        }
        if (!bar) { NativeFrame.controls = null; NativeFrame.maxButton = null; NativeFrame.searchBox = null }
    }
    var maxHot by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { NativeFrame.onMaxHot = { maxHot = it } }

    // The screens' height, for the title bar to show the background picture at the same scale.
    var screensHeight by remember { mutableStateOf(1f) }
    Column(Modifier.fillMaxSize()) {
        if (bar) TitleBar(
            repo = repo,
            screensHeight = { screensHeight },
            maximised = maximised,
            maxHot = maxHot,
            onDoubleClick = ::toggleMaximised,
            onDragFromMaximised = { restoreUnderPointer(maximised, restoreTo) { restore() } },
            onMinimise = { state.isMinimized = true },
            onMaximise = ::toggleMaximised,
            onClose = onClose,
        )
        Box(Modifier.fillMaxWidth().weight(1f).onSizeChanged { screensHeight = it.height.toFloat().coerceAtLeast(1f) }) {
            content()
            if (!maximised && !NativeFrame.active) ResizeEdges(window)
        }
    }
}

/** The title bar's height. */
private val TITLE_BAR = 34.dp

/**
 * The bar along the top: the search box in the middle, the window buttons on the right. Dragging the
 * rest of it moves the window (Windows does that: see [NativeFrame]); a double-click maximises or
 * restores.
 */
@Composable
private fun FrameWindowScope.TitleBar(
    repo: ProviderRepository,
    screensHeight: () -> Float,
    maximised: Boolean,
    maxHot: Boolean,
    onDoubleClick: () -> Unit,
    onDragFromMaximised: () -> Unit,
    onMinimise: () -> Unit,
    onMaximise: () -> Unit,
    onClose: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().height(TITLE_BAR).barBackground(screensHeight)) {
        DragArea(Modifier.fillMaxSize(), maximised, onDoubleClick, onDragFromMaximised)
        // In the middle: search, once there's a provider to search.
        if (WindowBar.ready) {
            SearchBox(
                repo,
                Modifier.align(Alignment.Center).width(380.dp).onGloballyPositioned { NativeFrame.searchBox = it.boundsInWindow().toAwt() },
            )
            DisposableEffect(Unit) { onDispose { NativeFrame.searchBox = null } }
        }
        Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            Controls(maximised, maxHot, onMinimise, onMaximise, onClose)
        }
    }
}

/**
 * The title bar in the app's own colours: the top of the background picture the screens below show
 * (theme and design alike, at the same scale), or the theme's plain colour when there's no picture.
 * While a video plays behind the window there's no picture: the bar then takes the theme colour.
 */
private fun Modifier.barBackground(screensHeight: () -> Float): Modifier = drawBehind {
    val picture = Backdrop.image
    if (picture == null || PlayerWindow.videoBehind) {
        drawRect(Tokens.Bg)
        return@drawBehind
    }
    val rows = (picture.height * size.height / screensHeight()).toInt().coerceIn(1, picture.height)
    drawImage(
        picture, srcOffset = IntOffset.Zero, srcSize = IntSize(picture.width, rows),
        dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Low,
    )
}

/**
 * Dragging the title bar of a maximised window: it's restored first, under the pointer, the way a
 * title bar does it, then moved.
 */
private fun FrameWindowScope.restoreUnderPointer(maximised: Boolean, restoreTo: Rectangle?, restore: () -> Unit) {
    if (!maximised) return
    val pointer = MouseInfo.getPointerInfo()?.location ?: return
    val before = window.bounds
    val fraction = if (before.width > 0) (pointer.x - before.x).toDouble() / before.width else 0.5
    restore()
    val size = restoreTo ?: window.bounds
    window.setLocation((pointer.x - size.width * fraction).toInt(), pointer.y - 12)
}

private interface TabletPropsprivate interface TabletProps : com.sun.jna.win32.StdCallLibrary {
    fun SetPropW(hwnd: com.sun.jna.platform.win32.WinDef.HWND, name: com.sun.jna.WString, data: com.sun.jna.Pointer?): Boolean
}

private object TouchHold {
    private const val TABLET_DISABLE_PRESSANDHOLD = 0x00000001L

    fun disablePressAndHold(window: java.awt.Window) {
        val lib = com.sun.jna.Native.load("user32", TabletProps::class.java, com.sun.jna.win32.W32APIOptions.UNICODE_OPTIONS)
        val hwnd = com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Native.getComponentPointer(window))
        lib.SetPropW(hwnd, com.sun.jna.WString("MicrosoftTabletPenServiceProperty"), com.sun.jna.Pointer.createConstant(TABLET_DISABLE_PRESSANDHOLD))
    }
}

/** What a player screen asks of the window (set by [WindowChrome]). */
object PlayerWindow {
    internal var fullScreen: (Boolean) -> Unit = {}
    /** Hew7 TV's window, for libmpv's video window to sit behind. */
    internal var window: java.awt.Window? = null
    /** True while libmpv's picture is behind the window: the app then paints no background of its own. */
    internal var videoBehind by androidx.compose.runtime.mutableStateOf(false)
}

private fun defaultScreen(): GraphicsConfiguration = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration

/** The whole of [screen], taskbar included, in window units (Java's, which already allow for display scaling). */
fun screenArea(screen: GraphicsConfiguration = defaultScreen()): Rectangle = Rectangle(screen.bounds)

/** The part of [screen] above the taskbar. */
fun workArea(screen: GraphicsConfiguration = defaultScreen()): Rectangle {
    val b = screen.bounds
    val inset = Toolkit.getDefaultToolkit().getScreenInsets(screen)
    return Rectangle(b.x + inset.left, b.y + inset.top, b.width - inset.left - inset.right, b.height - inset.top - inset.bottom)
}

/** A 16:9 window in the middle of [screen]'s work area, for restoring when there's nothing to go back to. */
private fun centred(screen: GraphicsConfiguration): Rectangle {
    val w = workArea(screen)
    val width = minOf(1280, w.width * 4 / 5)
    val height = width * 9 / 16
    return Rectangle(w.x + (w.width - width) / 2, w.y + (w.height - height) / 2, width, height)
}

/**
 * Moves the window when dragged; a double-click maximises or restores. Windows does the moving
 * ([NativeFrame.startMove]), so dragging to an edge or corner snaps; a maximised window is restored
 * under the pointer first ([onDragFromMaximised]).
 */
@Composable
private fun FrameWindowScope.DragArea(modifier: Modifier, maximised: Boolean, onDoubleClick: () -> Unit, onDragFromMaximised: () -> Unit) {
    val tap = modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { onDoubleClick() }) }
    if (!NativeFrame.active) {
        if (maximised) Box(tap) else WindowDraggableArea(tap) { Box(Modifier.fillMaxSize()) }
        return
    }
    // Restored, Windows has the bar outright (see NativeFrame.hitTest). Maximised, the app restores the
    // window under the pointer first, then hands the move to Windows.
    Box(tap.pointerInput(maximised) {
        detectDragGestures(onDragStart = {
            onDragFromMaximised()
            NativeFrame.startMove()
        }) { change, _ -> change.consume() }
    })
}

@Composable
private fun Controls(maximised: Boolean, maxHot: Boolean, onMinimise: () -> Unit, onMaximise: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxHeight().onGloballyPositioned { NativeFrame.controls = it.boundsInWindow().toAwt() }) {
        ControlButton(onMinimise) { minimise() }
        // Windows takes the pointer over this one (for its snap layouts), so it's lit from there.
        ControlButton(onMaximise, lit = maxHot, modifier = Modifier.onGloballyPositioned { NativeFrame.maxButton = it.boundsInWindow().toAwt() }) {
            if (maximised) restore() else maximise()
        }
        ControlButton(onClose, hoverColour = Color(0xFFC42B1C)) { close() }
    }
}

private fun androidx.compose.ui.geometry.Rect.toAwt() = Rectangle(left.toInt(), top.toInt(), width.toInt(), height.toInt())

@Composable
private fun ControlButton(onClick: () -> Unit, hoverColour: Color = Tokens.Surface2, lit: Boolean = false, modifier: Modifier = Modifier, icon: DrawScope.() -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box(
        modifier.fillMaxHeight().width(46.dp)
            .background(if (hovered || lit) hoverColour else Color.Transparent)
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Default)
            // Mouse only: not focusable, so arrow keys never land here.
            .pointerInput(Unit) { detectTapGestures(onTap = { onClick() }) },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(10.dp), onDraw = icon)
    }
}

/** The buttons' lines, in the theme's text colour (read as they're drawn, so a theme change follows). */
private val line get() = Tokens.Text

private fun DrawScope.minimise() = drawLine(line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.2.dp.toPx())

private fun DrawScope.maximise() = drawRect(line, style = Stroke(1.2.dp.toPx()))

private fun DrawScope.restore() {
    val s = size.width * 0.78f
    val w = 1.2.dp.toPx()
    drawRect(line, Offset(size.width - s, 0f), Size(s, s), style = Stroke(w))
    drawRect(Tokens.Bg, Offset(0f, size.height - s), Size(s, s))
    drawRect(line, Offset(0f, size.height - s), Size(s, s), style = Stroke(w))
}

private fun DrawScope.close() {
    val w = 1.2.dp.toPx()
    drawLine(line, Offset.Zero, Offset(size.width, size.height), w)
    drawLine(line, Offset(size.width, 0f), Offset(0f, size.height), w)
}

/** Invisible handles along the edges and corners that resize the window, as a title-barred window's would. */
@Composable
private fun BoxScope.ResizeEdges(window: java.awt.Window) {
    val edge = 6.dp
    fun Modifier.handle(cursor: Int, left: Boolean = false, top: Boolean = false, right: Boolean = false, bottom: Boolean = false) =
        pointerHoverIcon(PointerIcon(Cursor(cursor))).pointerInput(Unit) {
            var start = Rectangle()
            var from = Point()
            detectDragGestures(onDragStart = {
                start = window.bounds
                from = MouseInfo.getPointerInfo().location
            }) { change, _ ->
                change.consume()
                val now = MouseInfo.getPointerInfo().location
                val dx = now.x - from.x
                val dy = now.y - from.y
                val min = window.minimumSize
                var x = start.x; var y = start.y; var w = start.width; var h = start.height
                if (right) w = maxOf(min.width, start.width + dx)
                if (bottom) h = maxOf(min.height, start.height + dy)
                if (left) { w = maxOf(min.width, start.width - dx); x = start.x + start.width - w }
                if (top) { h = maxOf(min.height, start.height - dy); y = start.y + start.height - h }
                window.setBounds(x, y, w, h)
            }
        }
    Box(Modifier.align(Alignment.CenterStart).width(edge).fillMaxHeight().handle(Cursor.W_RESIZE_CURSOR, left = true))
    Box(Modifier.align(Alignment.CenterEnd).width(edge).fillMaxHeight().handle(Cursor.E_RESIZE_CURSOR, right = true))
    Box(Modifier.align(Alignment.TopCenter).height(edge).fillMaxWidth().handle(Cursor.N_RESIZE_CURSOR, top = true))
    Box(Modifier.align(Alignment.BottomCenter).height(edge).fillMaxWidth().handle(Cursor.S_RESIZE_CURSOR, bottom = true))
    Box(Modifier.align(Alignment.TopStart).size(edge * 2).handle(Cursor.NW_RESIZE_CURSOR, left = true, top = true))
    Box(Modifier.align(Alignment.TopEnd).size(edge * 2).handle(Cursor.NE_RESIZE_CURSOR, right = true, top = true))
    Box(Modifier.align(Alignment.BottomStart).size(edge * 2).handle(Cursor.SW_RESIZE_CURSOR, left = true, bottom = true))
    Box(Modifier.align(Alignment.BottomEnd).size(edge * 2).handle(Cursor.SE_RESIZE_CURSOR, right = true, bottom = true))
}
