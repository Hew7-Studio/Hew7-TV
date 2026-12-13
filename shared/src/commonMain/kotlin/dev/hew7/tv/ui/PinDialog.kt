package dev.hew7.tv.ui

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.glass
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.hew7.tv.data.PinCheck
import dev.hew7.tv.data.PinStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PinMode { VERIFY, CREATE }

/**
 * What a [PinDialog] asks for: its length, how an entry is checked (VERIFY) and how a new one is
 * saved (CREATE: null when saved, else why not).
 */
class PinTarget(
    val length: Int,
    val check: (String) -> PinCheck,
    val save: (String) -> String?,
    val lockoutLeft: () -> Long?,
    val word: String = "PIN",
    /** Shorter entries are allowed down to this, finished with OK; [length] digits finish by themselves. */
    val minLength: Int = length,
)

/** The dialog for this PIN. */
fun PinStore.target() = PinTarget(PinStore.PIN_LENGTH, ::check, { set(it); null }, { lockoutLeft() })

/**
 * Asks for the parental PIN (VERIFY) or for a new one, typed twice (CREATE). Digits come from the
 * on-screen keypad or the remote's number buttons. The PIN is only ever held in this dialog's
 * memory and is checked against the stored hash off the main thread.
 */
@Composable
fun PinDialog(target: PinTarget, mode: PinMode, reason: String, onDone: () -> Unit, onCancel: () -> Unit) {
    var entry by remember { mutableStateOf("") }
    var first by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lockedFor by remember { mutableLongStateOf(target.lockoutLeft() ?: 0) }
    val scope = rememberCoroutineScope()
    val firstKey = remember { FocusRequester() }

    val title = when {
        target.word == "code" -> when {
            mode == PinMode.VERIFY -> tr("Enter your code")
            first == null -> tr("Choose a 6-digit code")
            else -> tr("Enter the new code again")
        }
        mode == PinMode.VERIFY -> tr("Enter your PIN")
        first == null -> tr("Choose a 4-digit PIN")
        else -> tr("Enter the new PIN again")
    }

    fun submit(pin: String) {
        when (mode) {
            PinMode.VERIFY -> {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.Default) { target.check(pin) }
                    busy = false
                    entry = ""
                    when (result) {
                        PinCheck.Ok -> onDone()
                        is PinCheck.Wrong -> error = if (result.triesLeft == 1) tr("Wrong PIN. 1 more try before a pause.")
                            else tr("Wrong PIN. {} more tries before a pause.", result.triesLeft)
                        is PinCheck.LockedOut -> { lockedFor = result.secondsLeft; error = null }
                    }
                }
            }
            PinMode.CREATE -> {
                val previous = first
                entry = ""
                when {
                    previous == null -> { first = pin; error = null }
                    previous == pin -> {
                        busy = true
                        scope.launch {
                            val problem = withContext(Dispatchers.Default) { target.save(pin) }
                            busy = false
                            if (problem == null) onDone() else { first = null; error = problem }
                        }
                    }
                    else -> { first = null; error = if (target.word == "code") tr("The two codes didn't match. Start again.") else tr("The two PINs didn't match. Start again.") }
                }
            }
        }
    }

    fun type(d: Char) {
        if (busy || lockedFor > 0 || entry.length >= target.length) return
        entry += d
        if (entry.length == target.length) submit(entry)
    }

    LaunchedEffect(lockedFor) {
        if (lockedFor <= 0) return@LaunchedEffect
        delay(1000)
        lockedFor = target.lockoutLeft() ?: 0
    }

    Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier
                .width(420.dp)
                .glass(RoundedCornerShape(24.dp), Tokens.GlassStrong)
                .padding(28.dp)
                .onPreviewKeyEvent { e ->
                    val c = e.utf16CodePoint.toChar()
                    if (e.type == KeyEventType.KeyDown && c in '0'..'9') { type(c); true } else false
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, color = Tokens.Text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            Text(reason, color = Tokens.Muted, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(if (target.length > 4) 9.dp else 14.dp)) {
                repeat(target.length) { i ->
                    Box(
                        Modifier.size(16.dp).border(2.dp, Tokens.Text, CircleShape)
                            .background(if (i < entry.length) Tokens.Text else Tokens.Surface2, CircleShape),
                    )
                }
            }
            val message = when {
                lockedFor > 0 -> tr("Too many wrong tries. Try again in {}s.", lockedFor)
                busy -> tr("Checking…")
                else -> error
            }
            Text(message ?: " ", color = if (lockedFor > 0 || error != null) Tokens.Warn else Tokens.Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            val rows = listOf("123", "456", "789")
            for (r in rows) {
                Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
                    for (c in r) Key(c.toString(), if (c == '1') Modifier.focusRequester(firstKey) else Modifier) { type(c) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
                Key(tr("Cancel"), Modifier) { onCancel() }
                Key("0", Modifier) { type('0') }
                // A word, not the ⌫ symbol: the app's font has no ⌫, and a fallback font sits differently.
                Key(tr("Delete"), Modifier) { entry = entry.dropLast(1) }
            }
            // A code shorter than the longest allowed needs OK to finish it.
            if (target.minLength < target.length) Key(tr("OK"), Modifier, width = KEY_W * 3 + KEY_GAP * 2) {
                if (!busy && lockedFor <= 0 && entry.length >= target.minLength) submit(entry)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { firstKey.requestFocus() } }
}

@Composable
private fun Key(label: String, modifier: Modifier, width: Dp = KEY_W, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(width = width, height = 48.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface2,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
    ) {
        Box(Modifier.size(width = width, height = 48.dp), contentAlignment = Alignment.Center) {
            // Equal-width digits, centred on one line, so every key lines up the same.
            Text(
                label, fontSize = if (label.length > 1) 14.sp else 20.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, maxLines = 1,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum", lineHeight = if (label.length > 1) 14.sp else 20.sp),
            )
        }
    }
}

private val KEY_W = 96.dp
private val KEY_GAP = 10.dp
