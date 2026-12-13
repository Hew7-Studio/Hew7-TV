package dev.hew7.tv.record

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.GuideFormat
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.PillButton
import dev.hew7.tv.ui.SidePanel
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** Recordings start this long before a programme and run this long after it, as guide times are rarely exact. */
const val RECORD_EARLY_S = 60L
const val RECORD_LATE_S = 120L

/** The longest one recording can be, how far ahead one can be set, and the step of ‹ and ›. */
private const val MAX_LENGTH_S = 8 * 3600L
private const val MAX_AHEAD_S = 7 * 24 * 3600L
private const val STEP_S = 5 * 60L

/** A quick choice for when the recording ends ("End of the programme", "1 hour"…), as a time. */
class QuickEnd(val label: String, val at: Long)

/**
 * The one place a recording is set up: what's recorded, when it starts and ends (each moved with
 * ‹ › in 5-minute steps, or an end picked from [quick]), how long that is, and where it's saved.
 * A start already past records from now. With [existing], it changes or ends that recording.
 */
@Composable
fun RecordPanel(
    channel: LiveChannel,
    title: String,
    start: Long,
    stop: Long,
    existing: Recording?,
    quick: List<QuickEnd> = emptyList(),
    /** The provider's plan allows one stream at a time: recording and watching something else can't both run. */
    oneStream: Boolean = false,
    onDone: (String?) -> Unit,
) {
    val recorder = Recordings.offered ?: return
    val opened = remember { System.currentTimeMillis() / 1000 }
    var from by remember { mutableLongStateOf(existing?.start ?: (start - RECORD_EARLY_S).coerceAtLeast(opened)) }
    var until by remember { mutableLongStateOf(existing?.stop ?: (stop + RECORD_LATE_S)) }
    var problem by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
    BackHandler { onDone(null) }

    val running = existing?.state == Recording.State.RECORDING
    val startsNow = running || from <= opened
    fun now() = System.currentTimeMillis() / 1000
    fun setStart(t: Long) {
        from = t.coerceIn(now(), now() + MAX_AHEAD_S)
        until = until.coerceIn(from + STEP_S, from + MAX_LENGTH_S)
    }
    fun setEnd(t: Long) {
        until = t.coerceIn(maxOf(from, now()) + 60, from + MAX_LENGTH_S)
    }

    SidePanel(tr("Record"), onDismiss = { onDone(null) }) {
        // What's recorded.
        Text(title, color = Tokens.Text, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(channel.name, color = Tokens.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Spacer(Modifier.height(14.dp))

        // When.
        Column(
            Modifier.fillMaxWidth().background(Tokens.Surface2, RoundedCornerShape(14.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (startsNow) {
                TimeLine(tr("Start"), if (running) tr("Recording now") else tr("Now"), null, null, live = running)
                TimeLine(tr("End"), dayAndTime(until), { setEnd(until - STEP_S) }, { setEnd(until + STEP_S) }, focus = first)
            } else {
                TimeLine(tr("Start"), dayAndTime(from), { setStart(from - STEP_S) }, { setStart(from + STEP_S) }, focus = first)
                TimeLine(tr("End"), dayAndTime(until), { setEnd(until - STEP_S) }, { setEnd(until + STEP_S) })
            }
            Text(tr("Length: {}", length(until - maxOf(from, opened))), color = Tokens.Muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        }
        if (quick.isNotEmpty() && startsNow) {
            Spacer(Modifier.height(10.dp))
            Kicker(tr("Stop at"))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                quick.forEach { q -> PillButton(q.label, { setEnd(q.at) }) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(tr("Saved in {}", recorder.folderName), color = Tokens.Muted, fontSize = 11.sp, maxLines = 2)
        if (oneStream) {
            Spacer(Modifier.height(6.dp))
            Text(tr("Your plan allows one stream at a time, so watching another channel will stop the recording."),
                color = Tokens.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(14.dp))

        // Do it.
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            PillButton(if (existing == null) "● " + tr("Record") else tr("Save"), {
                val ok = when {
                    existing == null -> recorder.schedule(channel, title, from, until)
                    running -> recorder.extend(existing.id, until)
                    else -> { recorder.delete(existing.id); recorder.schedule(channel, title, from, until) }
                }
                if (ok) onDone(if (from <= now()) tr("Recording now") else tr("Recording set for {}", GuideFormat.time(from)))
                else problem = tr("Can't record now: two recordings are already under way, or the disk is nearly full.")
            }, rest = Tokens.Accent, restText = Tokens.OnFocus)
            if (existing != null) PillButton(if (running) tr("Stop Recording") else tr("Cancel Recording"), {
                if (running) recorder.stop(existing.id) else recorder.delete(existing.id)
                onDone(if (running) tr("Recording stopped") else tr("Recording cancelled"))
            })
            PillButton(tr("Close"), { onDone(null) })
        }
        problem?.let { Spacer(Modifier.height(8.dp)); Text(it, color = Tokens.Accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) }
    }
}

/** "Start   ‹  Today 21:00  ›": the time, with ‹ › to move it 5 minutes (none when it can't move). */
@Composable
private fun TimeLine(label: String, value: String, earlier: (() -> Unit)?, later: (() -> Unit)?, focus: FocusRequester? = null, live: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Tokens.Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp))
        if (earlier != null) PillButton("‹", earlier, if (focus != null) Modifier.focusRequester(focus) else Modifier)
        Text(
            (if (live) "● " else "") + value,
            color = if (live) Color(0xFFFF4D4D) else Tokens.Text, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 10.dp).width(150.dp), maxLines = 1,
        )
        if (later != null) PillButton("›", later)
    }
}

/** "Today 21:00", "Tomorrow 06:30" or "21/11/26 21:00". */
private fun dayAndTime(at: Long): String {
    fun dayOf(s: Long) = Calendar.getInstance().apply { timeInMillis = s * 1000 }.let { it.get(Calendar.YEAR) * 400 + it.get(Calendar.DAY_OF_YEAR) }
    val now = System.currentTimeMillis() / 1000
    val day = when (dayOf(at) - dayOf(now)) {
        0 -> tr("Today")
        1 -> tr("Tomorrow")
        else -> DateFormat.getDateInstance(DateFormat.SHORT).format(Date(at * 1000))
    }
    return day + " " + GuideFormat.time(at)
}

/** "1 h 32 min", "45 min". */
private fun length(seconds: Long): String {
    val m = (seconds.coerceAtLeast(0) + 59) / 60
    return if (m >= 60) tr("{} h {} min", m / 60, m % 60) else tr("{} min", m)
}
