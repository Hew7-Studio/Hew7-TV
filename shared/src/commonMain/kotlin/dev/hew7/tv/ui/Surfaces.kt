package dev.hew7.tv.ui

import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit

/*
 * Hew7 TV's own focusable surfaces and text, in place of Google's Android-only TV library, so the
 * same screens can run on other systems (Windows first). Same names and behaviour as before:
 * a surface takes focus, grows a little and changes colour when focused, and OK (or Enter) clicks it.
 */

/** The colour for text and icons inside the current surface. */
val LocalContentColor = compositionLocalOf { Color.Black }

/** The text style screens start from (Hew7's font is set here once, for the whole app). */
val LocalTextStyle = compositionLocalOf { TextStyle.Default }

/** A surface's border; [None] for no border. */
class Border(val border: BorderStroke, val shape: Shape? = null) {
    companion object {
        val None: Border? = null
    }
}

class SurfaceShape internal constructor(val shape: Shape)
class SurfaceColors internal constructor(val container: Color, val content: Color, val focusedContainer: Color, val focusedContent: Color)
class SurfaceScale internal constructor(val focused: Float)
class SurfaceBorder internal constructor(val border: Border?)

/** Settings for [Surface], under the names the screens already use. */
object ClickableSurfaceDefaults {
    fun shape(shape: Shape) = SurfaceShape(shape)
    fun colors(containerColor: Color, contentColor: Color, focusedContainerColor: Color, focusedContentColor: Color) =
        SurfaceColors(containerColor, contentColor, focusedContainerColor, focusedContentColor)
    fun scale(focusedScale: Float) = SurfaceScale(focusedScale)
    /** A border while not focused (focus is shown by colour and lift, never an outline). */
    fun border(border: Border?) = SurfaceBorder(border)
}

/**
 * A focusable, clickable surface: [modifier] comes first (focus requesters, key handling, lift), then
 * the grow on focus, the shape, colours and border, then focus and click. OK, Enter and a mouse click
 * all press it.
 */
@Composable
fun Surface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: SurfaceShape,
    colors: SurfaceColors,
    scale: SurfaceScale,
    border: SurfaceBorder = SurfaceBorder(null),
    /** A second action: OK held, the remote's Menu key, a finger held, or a right-click. */
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hasFocus by interaction.collectIsFocusedAsState()
    // With a mouse or touch, the item under the pointer lights up as keyboard focus would, and a
    // click or tap moves focus to it, so screens follow it just as they follow the remote.
    val hovered by interaction.collectIsHoveredAsState()
    val focused = hasFocus || (hovered && Pointer.active)
    val self = remember { FocusRequester() }
    val click by rememberUpdatedState(onClick)
    fun currentClick() = click()
    val longClick by rememberUpdatedState(onLongClick)
    // When OK went down, to tell a press from a hold.
    var okDownAt = remember { longArrayOf(0L) }
    val grow by animateFloatAsState(if (focused) scale.focused else 1f, Motion.spec(150), label = "surface")
    val b = if (focused) null else border.border
    Box(
        modifier
            .graphicsLayer { scaleX = grow; scaleY = grow }
            .clip(shape.shape)
            .background(if (focused) colors.focusedContainer else colors.container, shape.shape)
            .then(if (b != null) Modifier.border(b.border, b.shape ?: shape.shape) else Modifier)
            .focusRequester(self)
            .hoverable(interaction)
            // Focusable for touch too (clickable alone isn't on Android, where taps never move focus),
            // so a tap selects what's tapped and screens follow it, as they follow the remote.
            .focusable(interactionSource = interaction)
            // OK, Enter (as clickable did) and a tap or click press it.
            .onKeyEvent { e ->
                val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                val long = longClick
                when {
                    long != null && e.key == Key.Menu && e.type == KeyEventType.KeyUp -> { long(); true }
                    ok && e.type == KeyEventType.KeyDown -> { if (okDownAt[0] == 0L) okDownAt[0] = System.currentTimeMillis(); true }
                    ok && e.type == KeyEventType.KeyUp -> {
                        val held = okDownAt[0] != 0L && System.currentTimeMillis() - okDownAt[0] >= HOLD_MS
                        okDownAt[0] = 0L
                        if (held && long != null) long() else currentClick()
                        true
                    }
                    else -> ok
                }
            }
            .semantics { role = Role.Button; onClick { currentClick(); true } }
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = { longClick?.let { runCatching { self.requestFocus() }; it() } },
                    onTap = {
                        runCatching { self.requestFocus() }
                        currentClick()
                    },
                )
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) longClick?.invoke()
                    }
                }
            },
        propagateMinConstraints = true,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (focused) colors.focusedContent else colors.content) { content() }
    }
}

/** How long OK must be held to count as a hold rather than a press. */
private const val HOLD_MS = 600L

/** Text in the current content colour and text style, unless given its own. */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current,
) {
    val merged = style.merge(
        TextStyle(
            color = color.takeIf { it != Color.Unspecified } ?: style.color.takeIf { it != Color.Unspecified } ?: LocalContentColor.current,
            fontSize = fontSize,
            fontWeight = fontWeight,
            letterSpacing = letterSpacing,
            textAlign = textAlign ?: TextAlign.Unspecified,
            lineHeight = lineHeight,
        ),
    )
    BasicText(text, modifier, style = merged, overflow = overflow, softWrap = softWrap, maxLines = maxLines)
}
