package dev.hew7.tv.guide

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.core.provider.CatchUp
import dev.hew7.tv.ui.Device
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.screenBackground
import dev.hew7.tv.ui.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.Text
import coil3.ImageLoader
import dev.hew7.tv.data.GuideEntry
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.Reminder
import dev.hew7.tv.live.Logo
import dev.hew7.tv.ui.GuideFormat
import dev.hew7.tv.ui.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.hew7.tv.record.Recordings
import java.text.DateFormat
import java.util.Date

private const val SLOT = 30 * 60L // seconds per column
private const val WINDOW = 4 * SLOT // two hours on screen
private const val FUTURE_LIMIT = 7 * 86_400L
/** How far back the guide goes for catch-up (as far as programmes are kept). */
private const val PAST_LIMIT = 3 * 86_400L

/** True when [p] is over and in [channel]'s archive, in a form Hew7 TV can play. */
private fun canCatchUp(channel: LiveChannel, p: GuideEntry, now: Long) =
    CatchUp.available(channel.archiveDays, p.start, p.stop, now) &&
        (channel.locator is StreamLocator.Xtream || channel.catchUp != null)
private val ROW_HEIGHT = 54.dp
private val CHANNEL_WIDTH = 230.dp

/**
 * The TV guide grid: channels down, time across. The remote moves a single cursor (no per-cell
 * focus), which keeps it fast with thousands of channels: ◀ ▶ step through programmes, ▲ ▼ change
 * channel, OK watches what's on now or sets a reminder for something later.
 */
@Composable
fun GuideScreen(
    repo: ProviderRepository,
    channels: List<LiveChannel>,
    startIndex: Int,
    images: ImageLoader,
    onWatch: (Int) -> Unit,
    onBack: (Int) -> Unit,
    /** A past programme to play from the channel's archive (catch-up). */
    onCatchUp: (LiveChannel, GuideEntry, StreamLocator.CatchUp) -> Unit = { _, _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var nowSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    // With catch-up channels in the list, the guide goes back as far as it keeps programmes.
    val earliest = remember { floorSlot(if (channels.any { it.archiveDays > 0 }) nowSec - PAST_LIMIT else nowSec) }
    var row by remember { mutableIntStateOf(startIndex.coerceIn(0, (channels.size - 1).coerceAtLeast(0))) }
    var windowStart by remember { mutableLongStateOf(earliest) }
    var cursor by remember { mutableLongStateOf(nowSec) }
    var data by remember { mutableStateOf<Map<String, List<GuideEntry>>>(emptyMap()) }
    var reminders by remember { mutableStateOf<Set<Pair<String, Long>>>(emptySet()) }
    var note by remember { mutableStateOf<String?>(null) }
    // The programme whose Record panel is open.
    var recording by remember { mutableStateOf<Pair<LiveChannel, GuideEntry>?>(null) }
    // The programme to come whose choices (reminder or record) are open.
    var choosing by remember { mutableStateOf<Pair<LiveChannel, GuideEntry>?>(null) }

    // Load the rows around the cursor, a little wider than the screen in both directions.
    val block = row / BLOCK
    LaunchedEffect(block, windowStart, channels) {
        val from = ((block - 1) * BLOCK).coerceAtLeast(0)
        val until = ((block + 2) * BLOCK).coerceAtMost(channels.size)
        if (from >= until) return@LaunchedEffect
        val loaded = repo.programmes(channels.subList(from, until), windowStart - WINDOW, windowStart + 2 * WINDOW)
        // Rows in this block with nothing loaded get an empty list, so stale data never shows.
        data = data + channels.subList(from, until).associate { it.id to loaded[it.id].orEmpty() }
    }
    LaunchedEffect(Unit) {
        reminders = repo.reminders().map { it.itemId to it.start }.toSet()
        while (true) {
            delay(30_000)
            nowSec = System.currentTimeMillis() / 1000
        }
    }
    LaunchedEffect(note) {
        if (note != null) { delay(3000); note = null }
    }
    LaunchedEffect(row) {
        val visible = listState.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull()?.index ?: 0
        val last = visible.lastOrNull()?.index ?: 0
        if (row <= first || row >= last) listState.scrollToItem((row - 3).coerceAtLeast(0))
    }
    LaunchedEffect(Unit) {
        listState.scrollToItem((row - 3).coerceAtLeast(0))
        runCatching { focus.requestFocus() }
    }

    val channel = channels.getOrNull(row)
    val selected = channel?.let { c -> data[c.id]?.firstOrNull { cursor >= it.start && cursor < it.stop } }

    fun moveTo(time: Long) {
        cursor = time.coerceIn(earliest, nowSec + FUTURE_LIMIT)
        while (cursor >= windowStart + WINDOW) windowStart += SLOT
        while (cursor < windowStart && windowStart > earliest) windowStart -= SLOT
    }

    fun toggleReminder(c: LiveChannel, p: GuideEntry) {
        val key = c.id to p.start
        scope.launch {
            val r = Reminder(c.id, p.start, p.stop, p.title, c.name)
            if (key in reminders) {
                repo.removeReminder(r)
                reminders = reminders - key
                note = tr("Reminder removed")
            } else {
                repo.addReminder(r)
                reminders = reminders + key
                note = tr("Reminder set for ") + GuideFormat.time(p.start)
            }
        }
    }

    fun press() {
        val c = channel ?: return
        val p = selected
        // Over: from the archive when the channel has one (else the channel as it is now).
        if (p != null && p.stop <= nowSec) {
            scope.launch {
                val past = repo.catchUpFor(c, p.start, p.stop)
                if (past != null) onCatchUp(c, p, past) else onWatch(row)
            }
            return
        }
        if (p == null || p.start <= nowSec) { onWatch(row); return }
        // Where this device can record, OK on a programme to come offers a reminder or a recording.
        if (Recordings.offered != null) { choosing = c to p; return }
        toggleReminder(c, p)
    }


    /** R (where this device can record): the Record panel for the programme, its times ready to adjust. */
    fun record() {
        if (Recordings.offered == null) return
        val c = channel ?: return
        val p = selected ?: return
        if (p.stop <= nowSec) return
        recording = c to p
    }

    BackHandler(enabled = recording == null && choosing == null) { onBack(row) }

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .screenBackground()
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionRight -> { moveTo(selected?.stop ?: (floorSlot(cursor) + SLOT)); true }
                    Key.DirectionLeft -> { moveTo((selected?.start ?: cursor) - 1); true }
                    Key.DirectionDown -> { if (row < channels.size - 1) row++; true }
                    Key.DirectionUp -> { if (row > 0) row--; true }
                    Key.ChannelDown, Key.PageDown -> { row = (row + PAGE).coerceAtMost(channels.size - 1); true }
                    Key.ChannelUp, Key.PageUp -> { row = (row - PAGE).coerceAtLeast(0); true }
                    Key.DirectionCenter, Key.Enter -> { press(); true }
                    Key.Guide -> { onBack(row); true }
                    Key.R, Key.MediaRecord -> { record(); Recordings.offered != null }
                    else -> false
                }
            }
            // On a PC the guide starts a little lower, clear of the ← in the top-left corner.
            .padding(start = 36.dp, end = 36.dp, top = if (Device.hasSystemBack) 24.dp else 56.dp, bottom = 16.dp),
    ) {
        Header(channel, selected, nowSec, channel?.let { c -> selected?.let { (c.id to it.start) in reminders } } == true, note,
            recording = channel?.let { c -> selected?.let { Recordings.scheduledFor(c.id, it.start) } } != null)
        Spacer(Modifier.height(12.dp))
        if (channels.isEmpty()) {
            Text(tr("No live channels to show. Groups you've hidden or locked are left out."), color = Tokens.Muted, fontSize = 16.sp)
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val timeline = maxWidth - CHANNEL_WIDTH
            val perSecond = timeline / WINDOW.toFloat()
            Column {
                Ruler(windowStart, nowSec, timeline, perSecond)
                Spacer(Modifier.height(6.dp))
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().dragScroll(listState), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(channels, key = { _, c -> c.id }) { i, c ->
                        GuideRow(
                            channel = c,
                            entries = data[c.id],
                            isCursorRow = i == row,
                            selected = if (i == row) selected else null,
                            reminders = reminders,
                            windowStart = windowStart,
                            nowSec = nowSec,
                            perSecond = perSecond,
                            images = images,
                        )
                    }
                }
            }
        }
    }
    // Beside the guide, not inside it: the guide's own keys don't reach the panels.
    choosing?.let { (c, p) ->
        ProgrammeChoices(p, (c.id to p.start) in reminders, Recordings.scheduledFor(c.id, p.start) != null,
            onReminder = { choosing = null; toggleReminder(c, p); runCatching { focus.requestFocus() } },
            onRecord = { choosing = null; recording = c to p },
            onClose = { choosing = null; runCatching { focus.requestFocus() } })
    }
    recording?.let { (c, p) ->
        dev.hew7.tv.record.RecordPanel(c, p.title, p.start, p.stop, Recordings.scheduledFor(c.id, p.start), oneStream = repo.streamLimit == 1) { message ->
            recording = null
            if (message != null) note = message
            runCatching { focus.requestFocus() }
        }
    }
    }
}

private const val BLOCK = 20
private const val PAGE = 8

private fun floorSlot(t: Long) = t - Math.floorMod(t, SLOT)

@Composable
private fun Header(channel: LiveChannel?, p: GuideEntry?, nowSec: Long, hasReminder: Boolean, note: String?, recording: Boolean) {
    Row(Modifier.fillMaxWidth().height(118.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("TV GUIDE"), color = Tokens.Muted, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
            if (p != null) {
                val airing = p.start <= nowSec && nowSec < p.stop
                Text(p.title, color = Tokens.Text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val whenText = dayLabel(p.start, nowSec) + GuideFormat.range(p)
                val extra = when {
                    airing -> tr("  ·  On now  ·  OK to watch")
                    channel != null && canCatchUp(channel, p, nowSec) -> tr("  ·  ↺ OK to watch from the start")
                    p.start > nowSec && Recordings.offered != null -> tr("  ·  OK to remind or record") + if (hasReminder) "  ·  🔔" else ""
                    p.start > nowSec && hasReminder -> tr("  ·  Reminder set  ·  OK to remove it")
                    p.start > nowSec -> tr("  ·  OK to set a reminder")
                    else -> ""
                }
                // Where this device can record: R records (or cancels) a programme on now or still to come.
                val rec = when {
                    Recordings.offered == null || p.stop <= nowSec -> ""
                    recording -> tr("  ·  ● Recording")
                    // A keyboard's R records a programme on now (the remote uses the player's Options).
                    p.start <= nowSec && !Device.hasSystemBack -> tr("  ·  R to record")
                    else -> ""
                }
                Text(listOfNotNull(channel?.name, whenText + extra + rec).joinToString("  ·  "), color = if (airing) Tokens.Accent else Tokens.Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                p.description?.let { Text(it, color = Tokens.Muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            } else if (channel != null) {
                Text(channel.name, color = Tokens.Text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text(tr("No guide information for this time.  OK to watch the channel."), color = Tokens.Muted, fontSize = 14.sp)
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(GuideFormat.time(nowSec), color = Tokens.Text, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(nowSec * 1000)), color = Tokens.Muted, fontSize = 13.sp)
            if (note != null) {
                Text(note, color = Tokens.OnFocus, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(Tokens.Focus, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp))
            }
        }
    }
}

/** "Today", "Tomorrow" or the weekday, for programmes not airing today. */
private fun dayLabel(start: Long, nowSec: Long): String {
    val fmt = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT)
    val day = fmt.format(Date(start * 1000))
    if (day == fmt.format(Date(nowSec * 1000))) return ""
    if (day == fmt.format(Date((nowSec + 86_400) * 1000))) return tr("Tomorrow ")
    return java.text.SimpleDateFormat("EEE ", java.util.Locale.getDefault()).format(Date(start * 1000))
}

@Composable
private fun Ruler(windowStart: Long, nowSec: Long, timeline: Dp, perSecond: Dp) {
    Row(Modifier.fillMaxWidth().height(24.dp)) {
        Box(Modifier.width(CHANNEL_WIDTH)) {
            val day = dayLabel(windowStart, nowSec).trim()
            Text(day.ifEmpty { tr("Today") }, color = Tokens.Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.width(timeline).fillMaxHeight()) {
            for (i in 0 until (WINDOW / SLOT).toInt()) {
                Text(
                    GuideFormat.time(windowStart + i * SLOT),
                    color = Tokens.Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.offset(x = perSecond * (i * SLOT).toFloat() + 6.dp),
                )
            }
            if (nowSec in windowStart until windowStart + WINDOW) {
                Box(Modifier.offset(x = perSecond * (nowSec - windowStart).toFloat()).width(2.dp).fillMaxHeight().background(Tokens.Live))
            }
        }
    }
}

@Composable
private fun GuideRow(
    channel: LiveChannel,
    entries: List<GuideEntry>?,
    isCursorRow: Boolean,
    selected: GuideEntry?,
    reminders: Set<Pair<String, Long>>,
    windowStart: Long,
    nowSec: Long,
    perSecond: Dp,
    images: ImageLoader,
) {
    val windowEnd = windowStart + WINDOW
    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT)) {
        Row(
            Modifier.width(CHANNEL_WIDTH).fillMaxHeight().padding(end = 8.dp)
                .background(if (isCursorRow) Tokens.Surface else Tokens.Bg, RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(channel.number?.toString() ?: "", color = Tokens.Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(30.dp))
            Logo(channel, images, 32.dp)
            Text(channel.name, color = Tokens.Text, fontSize = 14.sp, fontWeight = if (isCursorRow) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.fillMaxSize()) {
            val visible = entries?.filter { it.stop > windowStart && it.start < windowEnd }.orEmpty()
            if (entries != null && visible.isEmpty()) {
                Cell(tr("No information"), Modifier.fillMaxSize(), focused = isCursorRow && selected == null, airing = false, dim = true)
            }
            for (e in visible) {
                val from = maxOf(e.start, windowStart)
                val to = minOf(e.stop, windowEnd)
                val label = (if ((channel.id to e.start) in reminders) "● " else "") + e.title
                Cell(
                    label,
                    Modifier.offset(x = perSecond * (from - windowStart).toFloat()).width((perSecond * (to - from).toFloat() - 3.dp).coerceAtLeast(1.dp)).fillMaxHeight(),
                    focused = e == selected,
                    airing = e.start <= nowSec && nowSec < e.stop,
                    dim = e.stop <= nowSec,
                )
            }
            if (nowSec in windowStart until windowEnd) {
                Box(Modifier.offset(x = perSecond * (nowSec - windowStart).toFloat()).width(2.dp).fillMaxHeight().background(Tokens.Live))
            }
        }
    }
}

@Composable
private fun Cell(text: String, modifier: Modifier, focused: Boolean, airing: Boolean, dim: Boolean) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    focused -> Tokens.Focus
                    airing -> Tokens.Surface
                    else -> Tokens.Surface2
                },
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text,
            color = when {
                focused -> Tokens.OnFocus
                dim -> Tokens.Muted
                else -> Tokens.Text
            },
            fontSize = 14.sp,
            fontWeight = if (focused || airing) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A programme to come: set or remove its reminder, or record it. */
@Composable
private fun ProgrammeChoices(p: GuideEntry, reminded: Boolean, recorded: Boolean, onReminder: () -> Unit, onRecord: () -> Unit, onClose: () -> Unit) {
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { first.requestFocus() } }
    BackHandler { onClose() }
    dev.hew7.tv.ui.SidePanel(p.title, onDismiss = onClose) {
        Text(GuideFormat.range(p), color = Tokens.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            dev.hew7.tv.ui.PillButton(if (reminded) tr("Remove Reminder") else "🔔  " + tr("Remind Me"), onReminder, Modifier.focusRequester(first))
            dev.hew7.tv.ui.PillButton(if (recorded) "● " + tr("Change Recording") else "● " + tr("Record"), onRecord)
            dev.hew7.tv.ui.PillButton(tr("Close"), onClose)
        }
    }
}
