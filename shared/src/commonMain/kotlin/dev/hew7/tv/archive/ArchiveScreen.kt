package dev.hew7.tv.archive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import dev.hew7.tv.core.provider.CategoryNode
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.stalker.ArchiveProgramme
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.home.Nav
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.player.PlayItem
import dev.hew7.tv.settings.Choice
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.LandOnTab
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Tab
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.ui.TopBar
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.screenBackground
import dev.hew7.tv.ui.sectionContent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date

/** Where TV Archive was left (channel, day, programme), so coming back from a programme lands there. */
private var lastGroup: String? = null
private var lastChannel: String? = null
private var lastDay = 0
private var lastProgramme: String? = null

/**
 * A portal's TV Archive, as on a MAG box: the categories with channels that keep an archive (as Live TV
 * arranges them), their channels, the days it goes back, and a day's programmes; one in the archive plays like a film (pause, seek). Programmes come from
 * the portal when a day is chosen; nothing is stored.
 */
@Composable
fun ArchiveScreen(repo: ProviderRepository, images: ImageLoader, nav: Nav, onPlay: (PlayItem) -> Unit) {
    val tabFocus = remember { FocusRequester() }
    val firstChannel = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val restoring = remember { if (nav.landOnTab) { lastProgramme = null; lastDay = 0; null } else lastProgramme }
    var all by remember { mutableStateOf<List<LiveChannel>?>(null) }
    var groups by remember { mutableStateOf<List<CategoryNode>>(emptyList()) }
    var group by remember { mutableStateOf<CategoryNode?>(null) }
    var channel by remember { mutableStateOf<LiveChannel?>(null) }
    var day by remember { mutableIntStateOf(lastDay) }
    var programmes by remember { mutableStateOf<List<ArchiveProgramme>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val programmeList = rememberLazyListState()

    LaunchedEffect(Unit) {
        val list = repo.archiveChannels()
        // Live TV's own top-level categories, only those holding a channel with an archive.
        val held = list.mapNotNullTo(HashSet()) { it.groupId }
        groups = repo.categoryTree(ContentKind.LIVE).filter { node -> node.ids.any { it in held } }
        all = list
        group = groups.firstOrNull { it.key == lastGroup } ?: groups.firstOrNull()
        channel = list.firstOrNull { it.id == lastChannel }
    }
    // A category's channels (all of them when the channels have no categories).
    val channels = all?.let { list -> group?.let { g -> list.filter { it.groupId in g.ids } } ?: list }
    LaunchedEffect(channels) {
        if (channels != null && channel !in channels) channel = channels.firstOrNull()
    }
    LaunchedEffect(channel, day) {
        val ch = channel ?: return@LaunchedEffect
        programmes = null
        val got = repo.archiveDay(ch, LocalDate.now().minusDays(day.toLong()).toString())
        failed = got == null
        // Only what the archive holds: a programme still on, or not kept, can't play.
        val playable = got.orEmpty().filter { it.playable }
        programmes = playable
        val at = restoring?.let { id -> playable.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
        if (at != null) {
            programmeList.scrollToItem(at)
            // The row can take a few frames to appear (just back from the player): keep trying for a second.
            for (attempt in 0 until 60) {
                if (runCatching { back.requestFocus() }.isSuccess) break
                delay(16)
            }
        } else if (playable.isNotEmpty() && day == 0) programmeList.scrollToItem(playable.lastIndex) // today: the latest first in view
    }

    Column(Modifier.fillMaxSize().screenBackground()) {
        TopBar(Tab.ARCHIVE, nav, tabFocus)
        Row(Modifier.sectionContent(tabFocus) { firstChannel }.padding(horizontal = 42.dp).fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val list = channels
            if (groups.size > 1) Column(Modifier.width(200.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Kicker(tr("Categories"))
                val state = rememberLazyListState()
                LazyColumn(Modifier.dragScroll(state), state = state, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(groups, key = { _, g -> g.key }) { i, g ->
                        Choice(g.name, selected = g.key == group?.key, Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(firstChannel) else Modifier)) {
                            group = g; lastGroup = g.key; day = 0; lastDay = 0
                        }
                    }
                }
            }
            Column(Modifier.width(230.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Kicker(tr("Channels"))
                if (list != null && list.isEmpty()) Text(tr("No channel here keeps an archive."), color = Tokens.Muted, fontSize = 12.sp)
                val state = rememberLazyListState()
                LazyColumn(Modifier.dragScroll(state), state = state, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(list.orEmpty(), key = { _, c -> c.id }) { i, ch ->
                        Choice(ch.name, selected = ch.id == channel?.id, Modifier.fillMaxWidth().then(if (i == 0 && groups.size <= 1) Modifier.focusRequester(firstChannel) else Modifier)) {
                            channel = ch; day = 0; lastChannel = ch.id; lastDay = 0
                        }
                    }
                }
            }
            val ch = channel
            if (ch != null) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Kicker(ch.name + " · " + dayName(day))
                // The days the archive goes back, newest first, in a row above the programmes.
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(List(ch.archiveDays.coerceAtLeast(1)) { it }) { _, d ->
                        Choice(dayName(d), selected = d == day, Modifier) { day = d; lastDay = d }
                    }
                }
                val shown = programmes
                when {
                    shown == null -> dev.hew7.tv.ui.LoadingGear(size = 44.dp)
                    failed -> Text(tr("The portal didn't send this day's programmes. Try again in a moment."), color = Tokens.Muted, fontSize = 12.sp)
                    shown.isEmpty() -> Text(tr("Nothing in the archive for this day."), color = Tokens.Muted, fontSize = 12.sp)
                }
                LazyColumn(Modifier.dragScroll(programmeList), state = programmeList, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(shown.orEmpty(), key = { _, p -> p.id }) { _, p ->
                        ProgrammeRow(p, if (p.id == restoring) Modifier.focusRequester(back) else Modifier) {
                            scope.launch {
                                val locator = repo.archiveLocator(p) ?: return@launch
                                lastProgramme = p.id
                                onPlay(PlayItem("a:${ch.id}:${p.id}", ContentKind.LIVE, ch.id, null, p.title, ch.name + " · " + timeRange(p), ch.image, locator))
                            }
                        }
                    }
                }
            }
        }
    }
    LandOnTab(nav, tabFocus)
}

/** One programme: its times and title (and a line of what it's about), OK plays it. */
@Composable
private fun ProgrammeRow(p: ArchiveProgramme, focus: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = focus.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface, contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(timeRange(p), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(110.dp))
            Column(Modifier.weight(1f)) {
                Text(p.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                p.description?.let { Text(it, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

private fun timeRange(p: ArchiveProgramme): String {
    val f = DateFormat.getTimeInstance(DateFormat.SHORT)
    return f.format(Date(p.start * 1000)) + " – " + f.format(Date(p.stop * 1000))
}

private fun dayName(daysAgo: Int): String = when (daysAgo) {
    0 -> tr("Today")
    1 -> tr("Yesterday")
    else -> LocalDate.now().minusDays(daysAgo.toLong()).format(DateTimeFormatter.ofPattern("EEE d MMM"))
}
