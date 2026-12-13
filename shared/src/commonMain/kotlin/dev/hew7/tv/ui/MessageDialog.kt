package dev.hew7.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import dev.hew7.tv.i18n.tr

/**
 * A message to read, with one OK: a title, the text left-aligned at a readable size (long text
 * scrolls), as a MAG box shows a provider's message. Back or a tap outside closes it too.
 */
@Composable
fun MessageDialog(title: String, body: String, onClose: () -> Unit) {
    val ok = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.width(460.dp).glass(RoundedCornerShape(22.dp), Tokens.GlassStrong).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, color = Tokens.Text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            val scroll = rememberScrollState()
            Text(body, color = Tokens.Text, fontSize = 14.sp, lineHeight = 20.sp,
                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(scroll).dragScroll(scroll))
            PillButton(tr("OK"), onClose, Modifier.align(Alignment.End).focusRequester(ok), rest = Tokens.Accent, restText = Tokens.OnAccent)
        }
    }
    LaunchedEffect(Unit) { runCatching { ok.requestFocus() } }
}
