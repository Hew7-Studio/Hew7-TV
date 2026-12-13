package dev.hew7.tv.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.BaseTSD.LONG_PTR
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.win32.StdCallLibrary
import java.awt.Rectangle
import javax.swing.SwingUtilities

/**
 * Makes Hew7 TV's title-bar-less window a proper Windows window, so Windows' own window management
 * works on it: Snap (drag to an edge or corner, Win + arrows, Win + Z), the snap layouts that appear
 * over the maximise button, and resizing from the edges. The window keeps drawing all of itself: the
 * frame Windows would add is taken away again ([WM_NCCALCSIZE]), and Windows is told which parts of
 * the window act as its title bar, edges and maximise button ([WM_NCHITTEST]).
 *
 * Windows only: everything here is guarded, and if any of it can't be set up the window works as
 * before (moved and resized by the app itself), just without Snap.
 */
internal object NativeFrame {
    /** True once Windows manages the window's edges and dragging (the app's own handles then stand down). */
    @Volatile var active = false
        private set

    /** What the window looks like now, in window pixels, kept up to date by [WindowChrome]. */
    @Volatile var maxButton: Rectangle? = null
    @Volatile var controls: Rectangle? = null
    /** The bar's search box (the app's to click, not Windows' title bar). */
    @Volatile var searchBox: Rectangle? = null
    @Volatile var captionHeight = 0
    @Volatile var edge = 0
    /** While Hew7 TV covers the screen (its own maximise): no dragging or resizing from the edges. */
    @Volatile var maximised = true

    /** The pointer is over the maximise button (Windows then shows its snap layouts). */
    @Volatile var maxHot = false
        private set

    /** Called on the Swing thread: maximise or restore, as the app's own button does. */
    var onToggleMaximised: () -> Unit = {}
    /** Called on the Swing thread when Windows maximised the window its own way (Win + ↑). */
    var onSystemMaximised: () -> Unit = {}
    /** Called on the Swing thread when the pointer moves onto or off the maximise button. */
    var onMaxHot: (Boolean) -> Unit = {}

    private var hwnd: HWND? = null
    private var previous: Pointer? = null
    // Held for as long as the window lives: the native side calls them, and they must never be collected.
    private var proc: WndProc? = null
    private val children = ArrayList<Pair<WndProc, Pointer>>()
    private val user32: U32? by lazy { runCatching { Native.load("user32", U32::class.java) }.getOrNull() }

    fun install(window: java.awt.Window) {
        if (active || !System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        runCatching {
            val u = user32 ?: return
            val h = HWND(Native.getComponentPointer(window))
            // A named object, not a lambda: JNA needs a plain class behind a callback.
            val callback = object : WndProc {
                override fun callback(hwnd: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT = handle(u, hwnd, msg, wParam, lParam)
            }
            val style = u.GetWindowLongPtrW(h, GWL_STYLE).toLong()
            // Resizable, with minimise and maximise: what Windows looks for before it will snap a window.
            // A title bar too (calculated away below): Windows 11 offers snap layouts only to windows with one.
            u.SetWindowLongPtrW(h, GWL_STYLE, LONG_PTR(style or WS_CAPTION or WS_THICKFRAME or WS_MAXIMIZEBOX or WS_MINIMIZEBOX or WS_SYSMENU))
            val old = u.SetWindowLongPtrW(h, GWLP_WNDPROC, callback)
            if (old.toLong() == 0L) {
                u.SetWindowLongPtrW(h, GWL_STYLE, LONG_PTR(style))
                return
            }
            hwnd = h
            proc = callback
            previous = Pointer(old.toLong())
            active = true
            // Has Windows measure the window again, now with no frame of its own.
            u.SetWindowPos(h, null, 0, 0, 0, 0, SWP_FRAMECHANGED or SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE)
            passThroughChildren(u, h)
        }
    }

    /**
     * The app's picture is drawn in a window inside this one (Java's canvas), and Windows asks the
     * window under the pointer which part it's on: the canvas would always say "the app's own area".
     * Over the title bar, the edges and the maximise button it now says "ask the window behind me"
     * (HTTRANSPARENT), so Windows asks this window, which answers as a title bar would.
     */
    private fun passThroughChildren(u: U32, frame: HWND) {
        var child = u.FindWindowExW(frame, null, null, null)
        while (child != null) {
            val holder = arrayOfNulls<Pointer>(1)
            val callback = object : WndProc {
                override fun callback(hwnd: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT {
                    try {
                        if (msg == WM_NCHITTEST) {
                            val hit = hitTest(u, frame, lParam)
                            if (hit != HTCLIENT) return LRESULT(HTTRANSPARENT.toLong())
                            // Off the maximise button (onto the app's own area): no longer lit.
                            setMaxHot(false)
                        }
                    } catch (_: Throwable) {
                        // Fall through to the usual handling.
                    }
                    return u.CallWindowProcW(holder[0] ?: return LRESULT(0), hwnd, msg, wParam, lParam)
                }
            }
            val old = u.SetWindowLongPtrW(child, GWLP_WNDPROC, callback)
            if (old.toLong() != 0L) {
                holder[0] = Pointer(old.toLong())
                children += callback to holder[0]!!
            }
            child = u.FindWindowExW(frame, child, null, null)
        }
    }

    private fun setMaxHot(hot: Boolean) {
        if (hot == maxHot) return
        maxHot = hot
        SwingUtilities.invokeLater { onMaxHot(hot) }
    }

    /** Starts Windows' own move of the window from the current pointer position (so Snap works). */
    fun startMove() {
        val h = hwnd ?: return
        // Done on the window's own thread (see WM_START_MOVE): only it can let go of the mouse, and
        // Windows' move ends at once while the app still holds it.
        val ok = user32?.PostMessageW(h, WM_START_MOVE, WPARAM(0), LPARAM(0))
    }

    private fun handle(u: U32, w: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT {
        try {
            when (msg) {
                WM_START_MOVE -> {
                    u.ReleaseCapture()
                    // Windows' own move, as if the title bar were dragged: Snap works from here.
                    u.SendMessageW(w, WM_SYSCOMMAND, WPARAM(SC_DRAGMOVE), LPARAM(0))
                    return LRESULT(0)
                }
                // No frame: the whole window is the app's to draw.
                WM_NCCALCSIZE -> if (wParam.toLong() != 0L) return LRESULT(0)
                WM_NCHITTEST -> {
                    val hit = hitTest(u, w, lParam)
                    setMaxHot(hit == HTMAXBUTTON)
                    if (hit != HTCLIENT) return LRESULT(hit.toLong())
                }
                // The maximise button: Windows shows snap layouts while the pointer rests on it; a click is the app's.
                WM_NCLBUTTONDOWN, WM_NCLBUTTONDBLCLK -> if (wParam.toLong() == HTMAXBUTTON.toLong()) return LRESULT(0)
                WM_NCLBUTTONUP -> if (wParam.toLong() == HTMAXBUTTON.toLong()) {
                    SwingUtilities.invokeLater { onToggleMaximised() }
                    return LRESULT(0)
                }
                // Double-clicking the title strip (or the system menu) maximises or restores the app's way.
                WM_SYSCOMMAND -> {
                    val command = wParam.toLong() and 0xFFF0
                    if (command == SC_MAXIMIZE || (command == SC_RESTORE && !u.IsIconic(w) && maximised)) {
                        SwingUtilities.invokeLater { onToggleMaximised() }
                        return LRESULT(0)
                    }
                }
                // Maximised by Windows itself (Win + ↑): turned into the app's own full-screen maximise.
                WM_SIZE -> if (wParam.toLong() == SIZE_MAXIMIZED) SwingUtilities.invokeLater {
                    u.ShowWindow(w, SW_RESTORE)
                    onSystemMaximised()
                }
            }
        } catch (e: Throwable) {
            // Never let an error escape into Windows' message handling; fall through to the usual handling.
        }
        return u.CallWindowProcW(previous ?: return LRESULT(0), w, msg, wParam, lParam)
    }

    /** Which part of the window the pointer at [lParam] (screen pixels) is over, for Windows. */
    private fun hitTest(u: U32, w: HWND, lParam: LPARAM): Int {
        val r = RECT()
        if (!u.GetWindowRect(w, r)) return HTCLIENT
        val v = lParam.toLong()
        val x = (v and 0xFFFF).toShort().toInt() - r.left
        val y = ((v shr 16) and 0xFFFF).toShort().toInt() - r.top
        val width = r.right - r.left
        val height = r.bottom - r.top
        maxButton?.let { if (it.contains(x, y)) return HTMAXBUTTON }
        if (controls?.contains(x, y) == true || searchBox?.contains(x, y) == true) return HTCLIENT
        if (maximised) return HTCLIENT
        val e = edge
        val left = x < e
        val right = x >= width - e
        val top = y < e
        val bottom = y >= height - e
        return when {
            top && left -> HTTOPLEFT
            top && right -> HTTOPRIGHT
            bottom && left -> HTBOTTOMLEFT
            bottom && right -> HTBOTTOMRIGHT
            left -> HTLEFT
            right -> HTRIGHT
            top -> HTTOP
            bottom -> HTBOTTOM
            y < captionHeight -> HTCAPTION
            else -> HTCLIENT
        }
    }

    private fun interface WndProc : StdCallLibrary.StdCallCallback {
        fun callback(hwnd: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT
    }

    @Suppress("FunctionName")
    private interface U32 : StdCallLibrary {
        fun GetWindowLongPtrW(hwnd: HWND, index: Int): LONG_PTR
        fun SetWindowLongPtrW(hwnd: HWND, index: Int, value: LONG_PTR): LONG_PTR
        fun SetWindowLongPtrW(hwnd: HWND, index: Int, proc: WndProc): LONG_PTR
        fun CallWindowProcW(previous: Pointer, hwnd: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT
        fun SetWindowPos(hwnd: HWND, after: HWND?, x: Int, y: Int, cx: Int, cy: Int, flags: Int): Boolean
        fun GetWindowRect(hwnd: HWND, rect: RECT): Boolean
        fun PostMessageW(hwnd: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): Boolean
        fun ShowWindow(hwnd: HWND, cmd: Int): Boolean
        fun IsIconic(hwnd: HWND): Boolean
        fun ReleaseCapture(): Boolean
        fun FindWindowExW(parent: HWND, childAfter: HWND?, className: String?, windowName: String?): HWND?
        fun SendMessageW(hwnd: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT
    }

    private const val GWL_STYLE = -16
    private const val GWLP_WNDPROC = -4
    private const val WS_CAPTION = 0x00C00000L
    private const val WS_THICKFRAME = 0x00040000L
    private const val WS_MAXIMIZEBOX = 0x00010000L
    private const val WS_MINIMIZEBOX = 0x00020000L
    private const val WS_SYSMENU = 0x00080000L
    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOMOVE = 0x0002
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010
    private const val SWP_FRAMECHANGED = 0x0020
    private const val WM_SIZE = 0x0005
    private const val WM_NCCALCSIZE = 0x0083
    private const val WM_NCHITTEST = 0x0084
    private const val WM_NCLBUTTONDOWN = 0x00A1
    private const val WM_NCLBUTTONUP = 0x00A2
    private const val WM_NCLBUTTONDBLCLK = 0x00A3
    private const val WM_SYSCOMMAND = 0x0112
    /** The app's own message: start Windows' move of the window (WM_APP + 1). */
    private const val WM_START_MOVE = 0x8001
    private const val SC_MAXIMIZE = 0xF030L
    private const val SC_RESTORE = 0xF120L
    private const val SC_DRAGMOVE = 0xF012L
    private const val SIZE_MAXIMIZED = 2L
    private const val SW_RESTORE = 9
    private const val HTTRANSPARENT = -1
    private const val HTCLIENT = 1
    private const val HTCAPTION = 2
    private const val HTMAXBUTTON = 9
    private const val HTLEFT = 10
    private const val HTRIGHT = 11
    private const val HTTOP = 12
    private const val HTTOPLEFT = 13
    private const val HTTOPRIGHT = 14
    private const val HTBOTTOM = 15
    private const val HTBOTTOMLEFT = 16
    private const val HTBOTTOMRIGHT = 17
}
