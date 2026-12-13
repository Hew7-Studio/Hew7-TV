package dev.hew7.tv.guide

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.glass
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.data.Reminder
import dev.hew7.tv.ui.GuideFormat
import dev.hew7.tv.ui.Tokens

/** A programme the viewer asked to be reminded of is about to start. Its own window, so focus returns afterwards. */
@Composable
fun ReminderDialog(reminder: Reminder, onWatch: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(560.dp).glass(RoundedCornerShape(24.dp), Tokens.GlassStrong).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val started = reminder.start <= System.currentTimeMillis() / 1000
            Text(if (started) tr("STARTING NOW") else tr("STARTS AT ") + GuideFormat.time(reminder.start), color = Tokens.Accent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
            Text(reminder.title, color = Tokens.Text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(reminder.channelName, color = Tokens.Muted, fontSize = 15.sp, maxLines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                DialogButton(tr("Watch"), Modifier.focusRequester(first), onWatch)
                DialogButton(tr("Dismiss"), Modifier, onDismiss)
            }
        }
    }
    LaunchedEffect(reminder) { runCatching { first.requestFocus() } }
}

@Composable
private fun DialogButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface2,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
    ) {
        Box(Modifier.padding(horizontal = 22.dp).height(44.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}
