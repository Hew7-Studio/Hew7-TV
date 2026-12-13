package dev.hew7.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * A text field that behaves like a TV's: moving onto it only highlights it, so the remote passes
 * over it like any button and the keyboard never opens by itself. OK starts typing (the keyboard
 * opens); Done on the keyboard, OK, or Back ends it, leaving the field highlighted. Moving up or
 * down while typing ends it too and moves on.
 */
@Composable
fun TvTextField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    type: KeyboardType,
    maxLength: Int,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    height: Dp = 38.dp,
    fontSize: TextUnit = 13.sp,
    focusRequester: FocusRequester? = null,
) {
    var editing by remember { mutableStateOf(false) }
    var highlighted by remember { mutableStateOf(false) }
    val outer = focusRequester ?: remember { FocusRequester() }
    val inner = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // Kept with its cursor, which starts at the end of what's already there.
    var edit by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val current = if (edit.text == value) edit else TextFieldValue(value, TextRange(value.length))

    // Set when typing ends: focus returns to the field once it can take it again (next frame).
    var refocus by remember { mutableStateOf(false) }

    fun finish() {
        if (!editing) return
        editing = false
        keyboard?.hide()
        refocus = true
    }

    // The field isn't focusable while typing, so asking for focus in finish() itself would fail and the
    // TV would hand focus to whatever it finds first (often the screen behind a panel).
    LaunchedEffect(refocus) {
        if (!refocus) return@LaunchedEffect
        withFrameNanos { }
        runCatching { outer.requestFocus() }
        refocus = false
    }

    BackHandler(enabled = editing) { finish() }
    SideEffect { typingNow = editing }
    DisposableEffect(Unit) { onDispose { if (editing) typingNow = false } }
    LaunchedEffect(editing) {
        if (!editing) return@LaunchedEffect
        delay(30)
        runCatching { inner.requestFocus() }
        keyboard?.show()
    }

    val shape = RoundedCornerShape(11.dp)
    val style = TextStyle(color = Tokens.Text, fontSize = fontSize, fontWeight = FontWeight.SemiBold)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .focusRequester(outer)
            .onFocusChanged { highlighted = it.hasFocus }
            // OK (on release, so the press can't reach the keyboard) starts typing.
            .onKeyEvent { e ->
                val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (!editing && ok && e.type == KeyEventType.KeyUp) { editing = true; true } else false
            }
            // A click or tap does the same as OK. While typing, the field itself takes clicks (to move the cursor).
            .pointerInput(editing) {
                if (!editing) detectTapGestures {
                    runCatching { outer.requestFocus() }
                    editing = true
                }
            }
            .focusable(enabled = !editing)
            // Focus is shown by lift, not an outline: the field turns white and rises; while typing
            // its shadow glows in the accent colour.
            .lift(highlighted || editing, shape, scale = 1.02f, elevation = 10.dp, glow = if (editing) Tokens.Accent else null)
            // Solid while lifted: on see-through glass its own shadow would show through as a box.
            .background(if (highlighted || editing) Tokens.SurfaceSolid else Tokens.Surface2, shape)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (editing) {
            var hadFocus by remember { mutableStateOf(false) }
            BasicTextField(
                value = current,
                onValueChange = { if (it.text.length <= maxLength) { edit = it; onChange(it.text) } },
                singleLine = true,
                textStyle = style,
                cursorBrush = SolidColor(Tokens.Accent),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(inner)
                    .onPreviewKeyEvent { e ->
                        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                        val dir = when (e.key) { Key.DirectionDown -> FocusDirection.Down; Key.DirectionUp -> FocusDirection.Up; else -> null }
                        when {
                            ok && e.type == KeyEventType.KeyUp -> { finish(); true }
                            // ▲ ▼ leave the field even when the keyboard was closed with its own Back (which the
                            // field never hears): a one-line field would otherwise keep them to move its cursor.
                            dir != null && e.type == KeyEventType.KeyDown -> { if (!focusManager.moveFocus(dir)) finish(); true }
                            else -> false
                        }
                    }
                    // Leaving the field (up or down) ends typing.
                    .onFocusChanged {
                        if (it.isFocused) hadFocus = true
                        else if (hadFocus) { editing = false; keyboard?.hide() }
                    },
            )
        } else {
            val shown = when {
                value.isEmpty() -> null
                secret -> "•".repeat(value.length.coerceAtMost(24))
                else -> value
            }
            Text(shown ?: hint, style = style.copy(color = if (shown == null) Tokens.Muted else Tokens.Text), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
