package dev.hew7.tv.ui

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.glass
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

/**
 * Back on the home screen: "Press Back again to exit", with Stay in focus. A second Back leaves Hew7 TV;
 * OK on Stay, or waiting a few seconds, keeps it open, so an old press never exits by surprise. Its own
 * window, so focus returns to where it was on the screen behind.
 */
@Composable
fun ExitDialog(onExit: () -> Unit, onStay: () -> Unit) {
    val stay = remember { FocusRequester() }
    Dialog(onDismissRequest = onExit, properties = DialogProperties(dismissOnClickOutside = false)) {
        Column(
            Modifier.width(380.dp).glass(RoundedCornerShape(22.dp), Tokens.GlassStrong).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tr("Leave Hew7 TV?"), color = Tokens.Text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            KeyHints("Back" to "again to exit")
            PillButton(tr("Stay"), onStay, Modifier.focusRequester(stay), rest = Tokens.Accent, restText = Tokens.OnAccent)
        }
    }
    LaunchedEffect(Unit) {
        runCatching { stay.requestFocus() }
        delay(STAY_AFTER_MS)
        onStay()
    }
}

private const val STAY_AFTER_MS = 5_000L
