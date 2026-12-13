package dev.hew7.tv.ui

import dev.hew7.tv.i18n.tr
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import dev.hew7.tv.ui.glass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.home.Nav
import kotlinx.coroutines.delay

/*
 * The pieces every main screen shares, from the "clean look" canvas. The canvas is drawn at
 * 1920x1080 px; the TV lays out at 960x540 dp, so every canvas size here is halved.
 */

/** Line icons from the canvas (24x24 paths, drawn with round strokes). */
object Icons {
    val search = icon("M11 4a7 7 0 1 0 0 14a7 7 0 0 0 0-14zM20 20l-3.5-3.5")
    val reload = icon("M20 12a8 8 0 1 1-2.34-5.66M20 4v5h-5")
    val settings = icon("M4 7h10M18 7h2M4 17h4M12 17h8M16 5a2 2 0 1 0 0 4a2 2 0 0 0 0-4zM10 15a2 2 0 1 0 0 4a2 2 0 0 0 0-4z")
    val play = icon("M7 4.5v15l13-7.5z", filled = true)
    val guide = icon("M4 5h16v14H4zM4 10h16M10 10v9")
    val heart = icon("M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z")
    val heartFilled = icon("M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z", filled = true)
    val tv = icon("M5 6h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2zM8 2l4 4 4-4")
    val account = icon("M4 6h16M4 12h10M4 18h7M16 14l5 3-5 3z")
    val theme = icon("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18zM12 3v18")
    val lock = icon("M6 11h12v9H6zM8 11V8a4 4 0 0 1 8 0v3")
    val hide = icon("M3 12s3.5-6 9-6 9 6 9 6-3.5 6-9 6-9-6-9-6zM4 4l16 16")
    val show = icon("M3 12s3.5-6 9-6 9 6 9 6-3.5 6-9 6-9-6-9-6zM12 9a3 3 0 1 0 0 6a3 3 0 0 0 0-6z")
    val check = icon("M5 12.5l4.5 4.5L19 7.5")
    val plus = icon("M12 5v14M5 12h14")
    val link = icon("M10 14a4 4 0 0 0 5.66 0l3-3a4 4 0 0 0-5.66-5.66l-1 1M14 10a4 4 0 0 0-5.66 0l-3 3a4 4 0 0 0 5.66 5.66l1-1")
    val back = icon("M15 5l-7 7 7 7")
    val pause = icon("M8 5v14M16 5v14")
    val previous = icon("M17 5l-9 7 9 7zM6 5v14")
    val next = icon("M7 5l9 7-9 7zM18 5v14")
    val rewind = icon("M11 6l-6 6 6 6M19 6l-6 6 6 6")
    val forward = icon("M5 6l6 6-6 6M13 6l6 6-6 6")
    val info = icon("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18zM12 11v6M12 7.5v.01")
    val power = icon("M12 3v8M7.05 6.05a7 7 0 1 0 9.9 0")

    private fun icon(d: String, filled: Boolean = false): ImageVector = ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(
        pathData = PathParser().parsePathString(d).toNodes(),
        fill = if (filled) SolidColor(Color.Black) else null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2.2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}

/** An icon in the surrounding content colour (so it turns light on a focused, dark button). */
@Composable
fun LineIcon(icon: ImageVector, size: Dp, color: Color = LocalContentColor.current) {
    Image(rememberVectorPainter(icon), contentDescription = null, colorFilter = ColorFilter.tint(color), modifier = Modifier.size(size))
}

/** The main sections in the top bar's capsule. */
enum class Tab(private val labelEn: String) { HOME("Home"), LIVE("Live TV"), MOVIES("Movies"), SERIES("Series"), RADIO("Radio"), ARCHIVE("TV Archive"), ADULT("Adult");

    val label: String get() = tr(labelEn)
}

/*
 * How the remote moves around a main screen (Home, Live TV, Movies, Series):
 *  - A section opens with its pill in the top bar highlighted. ◀ ▶ move along the pills (OK opens
 *    one); ▼ goes into the section.
 *  - Inside a section, the arrows stay inside it. ▲ from its top row goes to the section's own pill,
 *    never to whatever happens to sit above.
 *  - Search, Reload and Settings are reached only from the pills (▶ past Series), and lead back the
 *    same way: ◀ to the pills.
 */

/**
 * Marks a section's content: the arrows can't leave it sideways or downwards, and ▲ off its top goes
 * to [tab] (the section's pill). Coming in with ▼, focus lands on [entry] when it gives a target.
 */
fun Modifier.sectionContent(tab: FocusRequester, entry: (() -> FocusRequester?)? = null): Modifier =
    focusProperties {
        onExit = {
            when (requestedFocusDirection) {
                FocusDirection.Up -> if (runCatching { tab.requestFocus() }.isFailure) cancelFocusChange()
                FocusDirection.Down, FocusDirection.Left, FocusDirection.Right -> cancelFocusChange()
                else -> Unit
            }
        }
        onEnter = {
            if (requestedFocusDirection == FocusDirection.Down) entry?.invoke()?.let { runCatching { it.requestFocus() } }
        }
    }.focusGroup()

/** Puts focus on a section's pill when the section has just been opened (not when coming back to it). */
@Composable
fun LandOnTab(nav: Nav, tab: FocusRequester) {
    LaunchedEffect(Unit) {
        if (!nav.landOnTab) return@LaunchedEffect
        // The pill may not be placed on the very first frame; try for a moment.
        repeat(10) {
            if (runCatching { tab.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(16)
        }
    }
}

/**
 * The top bar: logo and name on the left, the sections in a capsule in the middle (the current one
 * a white pill), and the round Search, Reload and Settings buttons, then the clock, on the right.
 * [tabFocus] is the current section's pill.
 */
@Composable
fun TopBar(current: Tab?, nav: Nav, tabFocus: FocusRequester? = null) {
    Row(Modifier.fillMaxWidth().height(66.dp).padding(horizontal = 42.dp), verticalAlignment = Alignment.CenterVertically) {
        // On a PC with a mouse, the back button sits just left of the logo.
        Row(Modifier.width(210.dp), verticalAlignment = Alignment.CenterVertically) {
            TopBarBackButton()
            Brand()
        }
        Spacer(Modifier.weight(1f))
        Row(
            // More sections than fit (a portal's extras) scroll along; focus moving brings each into view.
            Modifier.widthIn(max = 560.dp).glass(RoundedCornerShape(50)).horizontalScroll(rememberScrollState()).padding(4.dp)
                // Nothing above the bar, and nothing left of Home.
                .focusProperties {
                    onExit = {
                        if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Left) cancelFocusChange()
                    }
                }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Tab.entries.filter(Sections::shown).forEach { tab ->
                val cur = tab == current
                Surface(
                    onClick = { nav.tab(tab) },
                    modifier = (if (cur && tabFocus != null) Modifier.focusRequester(tabFocus) else Modifier).height(32.dp),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (cur) Tokens.Surface else Color.Transparent,
                        contentColor = if (cur) Tokens.Text else Tokens.Muted,
                        focusedContainerColor = Tokens.Focus,
                        focusedContentColor = Tokens.OnFocus,
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
                ) {
                    Box(Modifier.height(32.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Text(Sections.label(tab), fontSize = 12.sp, fontWeight = if (cur) FontWeight.ExtraBold else FontWeight.SemiBold)
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.width(210.dp)
                // Back the way they came: only ◀, along to the pills; nothing above, below or to the right.
                .focusProperties {
                    onExit = {
                        when (requestedFocusDirection) {
                            FocusDirection.Up, FocusDirection.Right, FocusDirection.Down -> cancelFocusChange()
                            else -> Unit
                        }
                    }
                }
                .focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            // On a PC, search is the box in the window's own bar instead.
            if (!WindowBar.hasSearch) RoundIconButton(Icons.search, nav.search, nav.searchFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
            RoundIconButton(Icons.reload, nav.reload)
            RoundIconButton(Icons.settings, nav.settings, nav.settingsFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
            // The time sits last, in the top-right corner, as on every screen.
            Clock(Modifier.padding(start = 6.dp))
        }
    }
}

/** The logo square and name, as in the top bar's left corner. */
@Composable
fun Brand(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        // Hidden while the opening animation flies the big icon into this spot.
        HewIcon(BrandIconSize, Modifier.graphicsLayer { alpha = if (introRunning) 0f else 1f })
        Text("Hew7 TV", color = Tokens.Text, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** A white card on the page background, the canvas's base layer for everything you can select. */
@Composable
fun SurfaceCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.glass(RoundedCornerShape(22.dp)).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
        content = content,
    )
}

@Composable
fun RoundIconButton(icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(34.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface2,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.14f),
    ) {
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { LineIcon(icon, 14.dp) }
    }
}

/**
 * The canvas's pill button: light grey at rest, dark and slightly larger when focused. A screen's main
 * button (Watch, Resume, Connect) rests in the signature violet: pass [Tokens.Accent] and [Tokens.OnAccent].
 */
@Composable
fun PillButton(
    text: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    rest: Color = Tokens.Surface2,
    restText: Color = Tokens.Text,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(36.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = rest,
            contentColor = restText,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
    ) {
        Row(
            Modifier.height(36.dp).padding(horizontal = if (text == null) 11.dp else 17.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) LineIcon(icon, 12.dp)
            if (text != null) Text(text, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        }
    }
}

/** A thin progress track as on the canvas cards. */
@Composable
fun Track(fraction: Float, modifier: Modifier = Modifier, height: Dp = 2.dp, fill: Color = Tokens.Accent, track: Color = Tokens.Surface2) {
    ProgressLine(fraction, track, fill, modifier, height)
}

/** A remote key as drawn in the canvas's hints ("OK", "Back", "◀ ▶"). */
@Composable
fun KeyChip(text: String, background: Color = Tokens.Surface2, color: Color = Tokens.Text) {
    Box(Modifier.height(17.dp).background(background, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text(text, color = color, fontSize = 8.5.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** Key chips with what they do: ("OK", "Change"), ("Back", "Close"). */
@Composable
fun KeyHints(vararg hints: Pair<String, String>, color: Color = Tokens.Muted, chip: Color = Tokens.Surface2, chipText: Color = Tokens.Text) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        hints.forEachIndexed { i, (key, what) ->
            if (i > 0) Spacer(Modifier.width(6.dp))
            // Key names and what they do are both looked up here (keys like "Back" stay English in the code).
            KeyChip(tr(Device.key(key)), chip, chipText)
            Text(tr(what), color = color, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * The canvas's side panel: a rounded card on the right over a dimmed copy of the screen below.
 * Focus can't leave the panel, so the screen underneath stays as it was until the panel closes.
 */
@Composable
fun SidePanel(title: String, onDismiss: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    // Slides in from the right, where the buttons that open it are (the dimming fades in around it).
    val enter = remember { Animatable(if (Motion.enabled) 0f else 1f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, Motion.spec(300)) }
    // A tap or click on the dimmed screen outside the panel closes it.
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f))
            .then(if (onDismiss != null) Modifier.pointerInput(onDismiss) { detectTapGestures { onDismiss() } } else Modifier),
    ) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .graphicsLayer { translationX = (1f - enter.value) * 64.dp.toPx() }
                .padding(end = 20.dp, top = 16.dp, bottom = 16.dp)
                .width(420.dp)
                .fillMaxHeight()
                .glass(RoundedCornerShape(22.dp), Tokens.GlassStrong, glow = Tokens.Accent)
                .padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 18.dp)
                // Taps on the panel's own empty space stay in the panel.
                .pointerInput(Unit) { detectTapGestures { } }
                // The remote's arrows can't leave the panel; closing it may still hand focus back to its button.
                .focusProperties {
                    onExit = {
                        when (requestedFocusDirection) {
                            FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right,
                            FocusDirection.Next, FocusDirection.Previous -> cancelFocusChange()
                            else -> Unit
                        }
                    }
                }
                .focusGroup(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PanelBackButton()
                Text(title, color = Tokens.Text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

/** Section kicker: small, bold, spaced capitals. */
@Composable
fun Kicker(text: String, color: Color = Tokens.Muted, modifier: Modifier = Modifier) {
    Text(text.uppercase(), color = color, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** Whether the system shows a 24-hour clock; each system's app sets this (a TV follows its own setting). */
object ClockFormat {
    var is24Hour: () -> Boolean = { true }
}

/**
 * The time, top right on every screen. It changes on the minute (one tiny redraw a minute), and
 * follows the TV's own 12- or 24-hour setting.
 */
@Composable
fun Clock(modifier: Modifier = Modifier, color: Color = Tokens.Muted) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - System.currentTimeMillis() % 60_000)
            now = System.currentTimeMillis()
        }
    }
    val pattern = if (ClockFormat.is24Hour()) "HH:mm" else "h:mm a"
    Text(java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(java.util.Date(now)), color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = modifier)
}
